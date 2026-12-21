package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.AutoPilotApp
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class AutoPilotVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val running = AtomicBoolean(false)
    val droppedDot853 = AtomicLong(0L)
    val droppedIpv6 = AtomicLong(0L)
    val droppedUdpQuic = AtomicLong(0L)

    @Volatile private var activePhysicalNetwork: Network? = null

    private val guard: ZeroLeakGuard
        get() = AutoPilotApp.instance.zeroLeakGuard

    private val dohResolver: DohResolver
        get() = AutoPilotApp.instance.dohResolver

    private val localBridge: LocalProxyBridge
        get() = AutoPilotApp.instance.localProxyBridge

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureNotificationChannel()
        acquireKeepAliveLocks()
        registerPhysicalNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val notification = buildNotification("AutoPilot VPN Guard Active", "Establishing app-scoped zero-leak tunnel...")
                startForegroundCompat(notification)
                val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
                val port = intent.getIntExtra(EXTRA_PORT, 0)
                val protocolName = intent.getStringExtra(EXTRA_PROTOCOL) ?: ProxyProtocol.SOCKS5.name
                val user = intent.getStringExtra(EXTRA_USER).orEmpty()
                val pass = intent.getStringExtra(EXTRA_PASS).orEmpty()
                val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
                val udpFlag = intent.getBooleanExtra(EXTRA_UDP_SOCKS5, false)
                if (host.isNotEmpty() && port in 1..65535) {
                    val protocol = runCatching { ProxyProtocol.valueOf(protocolName) }.getOrDefault(ProxyProtocol.SOCKS5)
                    val config = UpstreamProxyConfig(
                        label = label,
                        protocol = protocol,
                        host = host,
                        port = port,
                        username = user,
                        password = pass,
                        udpOverSocks5 = udpFlag,
                    )
                    serviceScope.launch { startTunnelPipeline(config) }
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep VPN service alive when user leaves app or clears Recents.
        super.onTaskRemoved(rootIntent)
    }

    override fun onRevoke() {
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        unregisterPhysicalNetworkCallback()
        releaseKeepAliveLocks()
        serviceScope.cancel()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    fun protectSocketSafe(socket: Socket): Boolean {
        return runCatching { protect(socket) }.getOrDefault(false)
    }

    fun getPhysicalNetwork(): Network? = activePhysicalNetwork

    private suspend fun startTunnelPipeline(config: UpstreamProxyConfig) {
        guard.setConnecting(config.label.ifEmpty { "${config.host}:${config.port}" }, config.protocol.name)
        val localPort = runCatching { localBridge.start(config) }.getOrDefault(0)
        if (localPort <= 0) {
            guard.tripBlock("Failed to bind 127.0.0.1 LocalProxyBridge")
            return
        }
        guard.markBridgeBound(localPort)

        val handshakeOk = localBridge.verifyUpstreamHandshake()
        if (!handshakeOk) {
            guard.tripBlock("Upstream proxy handshake failed: ${localBridge.lastError.get()}")
            return
        }

        // Strict Main.immediate dispatch for WebView ProxyController (Bug Fix #7).
        val overrideOk = applyProxyOverrideOnMain(localPort)
        guard.markProxyOverrideApplied(overrideOk)
        if (!overrideOk) {
            guard.tripBlock("WebView PROXY_OVERRIDE unavailable — fail-closed")
            return
        }

        val established = establishScopedVpnTun()
        guard.markVpnEstablished(established)
        if (!established) {
            guard.tripBlock("VpnService TUN failed to establish")
            return
        }

        val exitInfo = runCatching { AutoPilotApp.instance.proxyHealthChecker.probeExitIpViaLocalBridge(localPort) }.getOrNull()
        if (exitInfo != null && exitInfo.ip.isNotEmpty()) {
            val verified = guard.verifyAndCommitExitIp(
                exitIp = exitInfo.ip,
                countryCode = exitInfo.countryCode,
                timezone = exitInfo.timezone,
                isp = exitInfo.isp,
            )
            if (verified) {
                updateNotification("Protected • ${exitInfo.ip}", "DoH Active • DoT/QUIC/IPv6 Dropped")
                AutoPilotApp.instance.addActivityLog(
                    title = "VPN Verified (${exitInfo.countryCode})",
                    detail = "Exit IP ${exitInfo.ip} • Bridge 127.0.0.1:$localPort",
                    level = "SUCCESS",
                )
            }
        } else {
            guard.tripBlock("Exit IP verification failed through tunnel")
            AutoPilotApp.instance.addActivityLog(
                title = "Exit IP Check Failed",
                detail = "Kill switch locked WebView traffic (fail-closed)",
                level = "ERROR",
            )
        }
        syncCounters()
    }

    private suspend fun applyProxyOverrideOnMain(localPort: Int): Boolean {
        return withContext(Dispatchers.Main.immediate) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                return@withContext false
            }
            val proxyConfig = ProxyConfig.Builder()
                .addProxyRule("http://127.0.0.1:$localPort")
                .removeImplicitRules()
                .build()
            val applied = CompletableDeferred<Boolean>()
            val initiated = runCatching {
                ProxyController.getInstance().setProxyOverride(
                    proxyConfig,
                    { runnable -> runnable.run() },
                    {
                        if (!applied.isCompleted) applied.complete(true)
                    },
                )
                true
            }.getOrDefault(false)
            if (!initiated) return@withContext false
            withTimeoutOrNull(5_000L) { applied.await() } ?: false
        }
    }

    private fun establishScopedVpnTun(): Boolean {
        return runCatching {
            vpnInterface?.close()
            val builder = Builder()
                .setSession("AutoPilot v7 Zero-Leak Guard")
                .setMtu(1500)
                .addAddress("10.8.0.2", 32)
                .addAddress("fd00:8::2", 128)
                .addDnsServer("10.8.0.1")
                // Route all IPv4 & IPv6 strictly for THIS APP only (Bug Fix #1).
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .addAllowedApplication(packageName)

            val pfd = builder.establish() ?: return false
            vpnInterface = pfd
            running.set(true)
            startTunPacketLoop(pfd)
            true
        }.getOrDefault(false)
    }

    private fun startTunPacketLoop(pfd: ParcelFileDescriptor) {
        serviceScope.launch {
            val input = FileInputStream(pfd.fileDescriptor)
            val output = FileOutputStream(pfd.fileDescriptor)
            val packet = ByteArray(32767)
            var counterTick = 0
            while (running.get()) {
                val len = runCatching { input.read(packet) }.getOrDefault(-1)
                if (len <= 0) break
                val version = (packet[0].toInt() ushr 4) and 0x0F
                when (version) {
                    6 -> {
                        // Layer 5: hard-drop 100% of IPv6 packets.
                        droppedIpv6.incrementAndGet()
                    }
                    4 -> handleIpv4Packet(packet, len, output)
                }
                counterTick++
                if (counterTick % 8 == 0) syncCounters()
            }
        }
    }

    private fun handleIpv4Packet(packet: ByteArray, len: Int, output: FileOutputStream) {
        if (len < 20) return
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (len < ihl) return
        val protocol = packet[9].toInt() and 0xFF
        when (protocol) {
            17 -> { // UDP
                if (len < ihl + 8) return
                val destPort = readUInt16(packet, ihl + 2)
                when {
                    destPort == 53 -> {
                        // Real TUN UDP:53 DoH packet reply writer with valid IPv4/UDP checksums!
                        val srcPort = readUInt16(packet, ihl)
                        val dnsOffset = ihl + 8
                        val dnsLen = len - dnsOffset
                        if (dnsLen <= 0) return
                        val dnsQuery = packet.copyOfRange(dnsOffset, dnsOffset + dnsLen)
                        val srcIp = packet.copyOfRange(12, 16)
                        val dstIp = packet.copyOfRange(16, 20)
                        serviceScope.launch {
                            val dnsAnswer = dohResolver.resolveRawDnsQuery(dnsQuery)
                            if (dnsAnswer != null) {
                                val replyPacket = buildIpv4UdpReply(
                                    srcIp = dstIp,
                                    dstIp = srcIp,
                                    srcPort = 53,
                                    dstPort = srcPort,
                                    payload = dnsAnswer,
                                )
                                runCatching {
                                    synchronized(output) {
                                        output.write(replyPacket)
                                        output.flush()
                                    }
                                }
                                syncCounters()
                            }
                        }
                    }
                    destPort == 853 -> droppedDot853.incrementAndGet() // DoQ block
                    else -> droppedUdpQuic.incrementAndGet() // Drop STUN/TURN/mDNS/SSDP/QUIC UDP 443
                }
            }
            6 -> { // TCP
                if (len < ihl + 4) return
                val destPort = readUInt16(packet, ihl + 2)
                if (destPort == 853) {
                    droppedDot853.incrementAndGet() // Drop Android Private DNS DoT
                }
                // All stray direct TCP outside LocalProxyBridge is dropped (fail-closed).
            }
        }
    }

    private fun buildIpv4UdpReply(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray {
        val udpLen = 8 + payload.size
        val totalLen = 20 + udpLen
        val out = ByteArray(totalLen)
        out[0] = 0x45.toByte()
        out[1] = 0x00
        writeUInt16(out, 2, totalLen)
        writeUInt16(out, 4, 0)
        writeUInt16(out, 6, 0)
        out[8] = 64
        out[9] = 17 // UDP
        writeUInt16(out, 10, 0)
        System.arraycopy(srcIp, 0, out, 12, 4)
        System.arraycopy(dstIp, 0, out, 16, 4)
        val ipChecksum = computeIpv4Checksum(out, 0, 20)
        writeUInt16(out, 10, ipChecksum)

        writeUInt16(out, 20, srcPort)
        writeUInt16(out, 22, dstPort)
        writeUInt16(out, 24, udpLen)
        writeUInt16(out, 26, 0)
        System.arraycopy(payload, 0, out, 28, payload.size)
        val udpChecksum = computeUdpChecksum(srcIp, dstIp, out, 20, udpLen)
        writeUInt16(out, 26, udpChecksum)
        return out
    }

    private fun computeIpv4Checksum(buf: ByteArray, offset: Int, length: Int): Int {
        var sum = 0
        var i = offset
        while (i < offset + length) {
            val high = buf[i].toInt() and 0xFF
            val low = if (i + 1 < offset + length) buf[i + 1].toInt() and 0xFF else 0
            sum += (high shl 8) or low
            i += 2
        }
        while ((sum ushr 16) != 0) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return sum.inv() and 0xFFFF
    }

    private fun computeUdpChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        buf: ByteArray,
        udpOffset: Int,
        udpLen: Int,
    ): Int {
        var sum = 0
        sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
        sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
        sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
        sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
        sum += 17
        sum += udpLen
        var i = udpOffset
        while (i < udpOffset + udpLen) {
            val high = buf[i].toInt() and 0xFF
            val low = if (i + 1 < udpOffset + udpLen) buf[i + 1].toInt() and 0xFF else 0
            sum += (high shl 8) or low
            i += 2
        }
        while ((sum ushr 16) != 0) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        val result = sum.inv() and 0xFFFF
        return if (result == 0) 0xFFFF else result
    }

    private fun readUInt16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }

    private fun writeUInt16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    private fun stopTunnel() {
        running.set(false)
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        localBridge.stop()
        guard.setDisconnected("Disconnected — Local tunnel closed")
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    }

    private fun syncCounters() {
        guard.syncTunnelCounters(
            dot853 = droppedDot853.get(),
            ipv6 = droppedIpv6.get(),
            udpQuic = droppedUdpQuic.get(),
            dohCount = dohResolver.dohQueries.get(),
        )
    }

    private fun registerPhysicalNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder().build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (activePhysicalNetwork != null && activePhysicalNetwork != network && running.get()) {
                    // Layer 8: Physical network handoff lock!
                    guard.setReconnecting("Network handoff detected — rebuilding tunnel...")
                    localBridge.resetCachedProxyDns()
                    dohResolver.clearCache()
                }
                activePhysicalNetwork = network
            }

            override fun onLost(network: Network) {
                if (activePhysicalNetwork == network) {
                    activePhysicalNetwork = null
                    if (running.get()) {
                        guard.tripBlock("Physical network lost — traffic gated")
                    }
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun unregisterPhysicalNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun acquireKeepAliveLocks() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoPilot:VpnGuard")?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "AutoPilot:WifiGuard")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseKeepAliveLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                getString(R.string.vpn_notification_channel),
                "AutoPilot VPN Guard",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "App-scoped VPN & zero-leak status notification"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            },
        )
        return NotificationCompat.Builder(this, getString(R.string.vpn_notification_channel))
            .setSmallIcon(R.drawable.ic_launcher_legacy)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.vpn.START"
        const val ACTION_STOP = "com.example.vpn.STOP"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_PROTOCOL = "protocol"
        const val EXTRA_USER = "user"
        const val EXTRA_PASS = "pass"
        const val EXTRA_LABEL = "label"
        const val EXTRA_UDP_SOCKS5 = "udp_socks5"
        private const val NOTIFICATION_ID = 7001

        @Volatile
        var activeInstance: AutoPilotVpnService? = null
            private set
    }
}
