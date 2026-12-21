package com.example.vpn

import android.net.Network
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocketFactory

enum class ProxyProtocol {
    SOCKS5,
    HTTP,
    HTTPS,
}

data class UpstreamProxyConfig(
    val id: Long = 0L,
    val label: String = "",
    val protocol: ProxyProtocol = ProxyProtocol.SOCKS5,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
    val udpOverSocks5: Boolean = false,
)

class LocalProxyBridge(
    private val protectSocket: (Socket) -> Boolean = { true },
    private val physicalNetworkProvider: () -> Network? = { null },
    private val dohResolver: DohResolver,
) {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private val portRef = AtomicInteger(0)

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var activeProxy: UpstreamProxyConfig? = null
    @Volatile private var cachedProxyIp: InetAddress? = null
    @Volatile private var cachedProxyHost: String = ""

    val strippedXrwCount = AtomicLong(0L)
    val strippedAltSvcCount = AtomicLong(0L)
    val activeConnections = AtomicInteger(0)
    val totalTunneledRequests = AtomicLong(0L)
    val lastError = java.util.concurrent.atomic.AtomicReference("")

    val localPort: Int get() = portRef.get()
    val isRunning: Boolean get() = running.get() && localPort > 0
    val localProxyUrl: String get() = if (localPort > 0) "http://127.0.0.1:$localPort" else ""

    fun start(proxy: UpstreamProxyConfig): Int {
        activeProxy = proxy
        resetCachedProxyDns()
        if (running.get() && serverSocket?.isClosed == false && portRef.get() > 0) {
            return portRef.get()
        }
        val bound = ServerSocket()
        bound.reuseAddress = true
        bound.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 64)
        serverSocket = bound
        val assignedPort = bound.localPort
        portRef.set(assignedPort)
        running.set(true)
        lastError.set("")

        executor.execute {
            while (running.get()) {
                val client = runCatching { bound.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client) }
            }
        }
        return assignedPort
    }

    fun updateUpstream(proxy: UpstreamProxyConfig) {
        activeProxy = proxy
        resetCachedProxyDns()
    }

    fun resetCachedProxyDns() {
        cachedProxyIp = null
        cachedProxyHost = ""
    }

    fun stop() {
        running.set(false)
        portRef.set(0)
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeProxy = null
        resetCachedProxyDns()
    }

    suspend fun verifyUpstreamHandshake(timeoutMs: Int = 10_000): Boolean = withContext(Dispatchers.IO) {
        val proxy = activeProxy ?: return@withContext false
        return@withContext runCatching {
            val socket = openUpstreamSocket(proxy, timeoutMs)
            socket.use { sock ->
                when (proxy.protocol) {
                    ProxyProtocol.SOCKS5 -> performSocks5AuthOnly(sock, proxy)
                    ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> sock.isConnected
                }
            }
        }.onFailure { err ->
            lastError.set(err.message ?: err.javaClass.simpleName)
        }.getOrDefault(false)
    }

    private fun handleClient(client: Socket) {
        activeConnections.incrementAndGet()
        totalTunneledRequests.incrementAndGet()
        var upstream: Socket? = null
        try {
            client.soTimeout = 30_000
            val proxy = activeProxy ?: run {
                sendHttpError(client.getOutputStream(), 503, "No active upstream proxy")
                return
            }

            val clientIn = BufferedInputStream(client.getInputStream())
            val clientOut = BufferedOutputStream(client.getOutputStream())
            val requestLine = readAsciiLine(clientIn) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 3) {
                sendHttpError(clientOut, 400, "Malformed proxy request")
                return
            }
            val method = parts[0].uppercase()
            val target = parts[1]
            val version = parts[2]

            val headers = mutableListOf<Pair<String, String>>()
            while (true) {
                val line = readAsciiLine(clientIn) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    if (name.equals("x-requested-with", ignoreCase = true)) {
                        strippedXrwCount.incrementAndGet()
                        continue
                    }
                    if (name.equals("proxy-authorization", ignoreCase = true) ||
                        name.equals("proxy-connection", ignoreCase = true)
                    ) {
                        continue
                    }
                    headers.add(name to value)
                }
            }

            if (method == "CONNECT") {
                val hostPort = parseHostPort(target, 443)
                upstream = connectThroughUpstream(proxy, hostPort.first, hostPort.second)
                clientOut.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: AutoPilot/7\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                clientOut.flush()
                relayBidirectional(clientIn, clientOut, upstream.getInputStream(), upstream.getOutputStream(), false)
            } else {
                val parsedUri = parseHttpTarget(target, headers)
                upstream = connectThroughUpstream(proxy, parsedUri.host, parsedUri.port)
                val upOut = BufferedOutputStream(upstream.getOutputStream())
                val reqBuilder = StringBuilder()
                val upstreamTarget = if (proxy.protocol == ProxyProtocol.HTTP || proxy.protocol == ProxyProtocol.HTTPS) {
                    target
                } else {
                    parsedUri.pathAndQuery
                }
                reqBuilder.append(method).append(' ').append(upstreamTarget).append(' ').append(version).append("\r\n")
                for ((hName, hVal) in headers) {
                    reqBuilder.append(hName).append(": ").append(hVal).append("\r\n")
                }
                if ((proxy.protocol == ProxyProtocol.HTTP || proxy.protocol == ProxyProtocol.HTTPS) &&
                    proxy.username.isNotEmpty()
                ) {
                    val creds = "${proxy.username}:${proxy.password}".toByteArray(StandardCharsets.UTF_8)
                    val encoded = Base64.encodeToString(creds, Base64.NO_WRAP)
                    reqBuilder.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
                }
                reqBuilder.append("Connection: close\r\n\r\n")
                upOut.write(reqBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1))
                upOut.flush()
                relayBidirectional(clientIn, clientOut, upstream.getInputStream(), upOut, true)
            }
        } catch (err: Exception) {
            lastError.set(err.message ?: err.javaClass.simpleName)
            runCatching {
                sendHttpError(client.getOutputStream(), 502, "Upstream tunnel failed")
            }
        } finally {
            activeConnections.decrementAndGet()
            runCatching { upstream?.close() }
            runCatching { client.close() }
        }
    }

    private fun openUpstreamSocket(proxy: UpstreamProxyConfig, timeoutMs: Int = 15_000): Socket {
        val resolvedAddr = resolveProxyHost(proxy.host)
        val rawSocket = Socket()
        protectSocket(rawSocket)
        rawSocket.soTimeout = timeoutMs
        val network = physicalNetworkProvider()
        if (network != null) {
            runCatching { network.bindSocket(rawSocket) }
        }
        rawSocket.connect(InetSocketAddress(resolvedAddr, proxy.port), timeoutMs)
        return if (proxy.protocol == ProxyProtocol.HTTPS) {
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = sslFactory.createSocket(rawSocket, proxy.host, proxy.port, true)
            sslSocket.soTimeout = timeoutMs
            sslSocket
        } else {
            rawSocket
        }
    }

    private fun resolveProxyHost(host: String): InetAddress {
        val clean = host.trim()
        val parts = clean.split('.')
        if (parts.size == 4) {
            val bytes = ByteArray(4)
            var allValid = true
            for (i in 0 until 4) {
                val v = parts[i].toIntOrNull()
                if (v == null || v < 0 || v > 255) {
                    allValid = false
                    break
                }
                bytes[i] = v.toByte()
            }
            if (allValid) return InetAddress.getByAddress(clean, bytes)
        }
        if (cachedProxyHost.equals(clean, ignoreCase = true)) {
            cachedProxyIp?.let { return it }
        }
        val net = physicalNetworkProvider()
        if (net != null) {
            val fromNet = runCatching { net.getAllByName(clean) }.getOrNull()
                ?.firstOrNull { it.isIpv4() }
            if (fromNet != null) {
                cachedProxyHost = clean
                cachedProxyIp = fromNet
                return fromNet
            }
        }
        val dohResolved = dohResolver.resolveIpv4(clean).firstOrNull()
        if (dohResolved != null) {
            cachedProxyHost = clean
            cachedProxyIp = dohResolved
            return dohResolved
        }
        throw IllegalStateException("Cannot resolve upstream proxy host safely: $clean")
    }

    private fun connectThroughUpstream(
        proxy: UpstreamProxyConfig,
        destHost: String,
        destPort: Int,
    ): Socket {
        val sock = openUpstreamSocket(proxy)
        return when (proxy.protocol) {
            ProxyProtocol.SOCKS5 -> {
                if (!performSocks5Connect(sock, proxy, destHost, destPort)) {
                    runCatching { sock.close() }
                    throw IllegalStateException("SOCKS5 CONNECT rejected for $destHost:$destPort")
                }
                sock
            }
            ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> {
                val out = BufferedOutputStream(sock.getOutputStream())
                val inp = BufferedInputStream(sock.getInputStream())
                val sb = StringBuilder()
                sb.append("CONNECT ").append(destHost).append(':').append(destPort).append(" HTTP/1.1\r\n")
                sb.append("Host: ").append(destHost).append(':').append(destPort).append("\r\n")
                if (proxy.username.isNotEmpty()) {
                    val creds = "${proxy.username}:${proxy.password}".toByteArray(StandardCharsets.UTF_8)
                    val encoded = Base64.encodeToString(creds, Base64.NO_WRAP)
                    sb.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
                }
                sb.append("\r\n")
                out.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
                out.flush()
                val status = readAsciiLine(inp) ?: ""
                while (true) {
                    val line = readAsciiLine(inp) ?: break
                    if (line.isEmpty()) break
                }
                if (!status.contains(" 200")) {
                    runCatching { sock.close() }
                    throw IllegalStateException("HTTP CONNECT proxy rejected: $status")
                }
                sock
            }
        }
    }

    private fun performSocks5AuthOnly(sock: Socket, proxy: UpstreamProxyConfig): Boolean {
        val out = sock.getOutputStream()
        val inp = sock.getInputStream()
        val hasCreds = proxy.username.isNotEmpty() || proxy.password.isNotEmpty()
        if (hasCreds) {
            out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
        } else {
            out.write(byteArrayOf(0x05, 0x01, 0x00))
        }
        out.flush()
        val ver = inp.read()
        val method = inp.read()
        if (ver != 0x05) return false
        return when (method) {
            0x00 -> true
            0x02 -> {
                if (!hasCreds) return false
                val uBytes = proxy.username.toByteArray(StandardCharsets.UTF_8)
                val pBytes = proxy.password.toByteArray(StandardCharsets.UTF_8)
                val auth = ByteArrayOutputStream()
                auth.write(0x01)
                auth.write(uBytes.size and 0xFF)
                auth.write(uBytes)
                auth.write(pBytes.size and 0xFF)
                auth.write(pBytes)
                out.write(auth.toByteArray())
                out.flush()
                val authVer = inp.read()
                val authStatus = inp.read()
                authVer == 0x01 && authStatus == 0x00
            }
            else -> false
        }
    }

    private fun performSocks5Connect(
        sock: Socket,
        proxy: UpstreamProxyConfig,
        destHost: String,
        destPort: Int,
    ): Boolean {
        if (!performSocks5AuthOnly(sock, proxy)) return false
        val out = sock.getOutputStream()
        val inp = sock.getInputStream()
        // ATYP = 0x03 enforces REMOTE DNS resolution on the SOCKS5 proxy exit node.
        val hostBytes = destHost.toByteArray(StandardCharsets.UTF_8)
        if (hostBytes.isEmpty() || hostBytes.size > 255) return false
        val req = ByteArrayOutputStream()
        req.write(0x05)
        req.write(0x01) // CONNECT
        req.write(0x00) // RSV
        req.write(0x03) // ATYP = DOMAINNAME (remote DNS)
        req.write(hostBytes.size)
        req.write(hostBytes)
        req.write((destPort ushr 8) and 0xFF)
        req.write(destPort and 0xFF)
        out.write(req.toByteArray())
        out.flush()

        val respHead = ByteArray(4)
        readFully(inp, respHead)
        if (respHead[0].toInt() != 0x05 || respHead[1].toInt() != 0x00) return false
        when (respHead[3].toInt() and 0xFF) {
            0x01 -> readFully(inp, ByteArray(4))
            0x03 -> {
                val len = inp.read()
                if (len < 0) return false
                readFully(inp, ByteArray(len))
            }
            0x04 -> readFully(inp, ByteArray(16))
            else -> return false
        }
        readFully(inp, ByteArray(2)) // bound port
        return true
    }

    private fun relayBidirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        upIn: InputStream,
        upOut: OutputStream,
        stripAltSvc: Boolean,
    ) {
        val upPump = executor.submit {
            runCatching {
                val buf = ByteArray(8192)
                while (true) {
                    val n = clientIn.read(buf)
                    if (n <= 0) break
                    upOut.write(buf, 0, n)
                    upOut.flush()
                }
            }
        }
        runCatching {
            if (stripAltSvc) {
                relayResponseStrippingAltSvc(upIn, clientOut)
            } else {
                val buf = ByteArray(8192)
                while (true) {
                    val n = upIn.read(buf)
                    if (n <= 0) break
                    clientOut.write(buf, 0, n)
                    clientOut.flush()
                }
            }
        }
        runCatching { upPump.cancel(true) }
    }

    private fun relayResponseStrippingAltSvc(upIn: InputStream, clientOut: OutputStream) {
        val buffered = BufferedInputStream(upIn)
        while (true) {
            val line = readAsciiLine(buffered) ?: break
            if (line.isEmpty()) {
                clientOut.write("\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                break
            }
            if (line.startsWith("Alt-Svc:", ignoreCase = true)) {
                strippedAltSvcCount.incrementAndGet()
                continue
            }
            clientOut.write((line + "\r\n").toByteArray(StandardCharsets.ISO_8859_1))
        }
        clientOut.flush()
        val buf = ByteArray(8192)
        while (true) {
            val n = buffered.read(buf)
            if (n <= 0) break
            clientOut.write(buf, 0, n)
            clientOut.flush()
        }
    }

    private fun sendHttpError(out: OutputStream, code: Int, message: String) {
        val body = "$code $message"
        val response = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
        out.write(response.toByteArray(StandardCharsets.ISO_8859_1))
        out.flush()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString("ISO-8859-1")
            }
            if (b == '\n'.code) {
                val str = out.toString("ISO-8859-1")
                return if (prev == '\r'.code && str.endsWith("\r")) str.dropLast(1) else str
            }
            out.write(b)
            prev = b
            if (out.size() > 16_384) break
        }
        return out.toString("ISO-8859-1")
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var read = 0
        while (read < buffer.size) {
            val n = input.read(buffer, read, buffer.size - read)
            if (n < 0) throw IllegalStateException("Unexpected EOF in SOCKS5 handshake")
            read += n
        }
    }

    private fun parseHostPort(target: String, defaultPort: Int): Pair<String, Int> {
        val lastColon = target.lastIndexOf(':')
        return if (lastColon > 0 && lastColon < target.length - 1 && !target.endsWith("]")) {
            val port = target.substring(lastColon + 1).toIntOrNull() ?: defaultPort
            target.substring(0, lastColon).trim('[', ']') to port
        } else {
            target.trim('[', ']') to defaultPort
        }
    }

    private data class HttpTarget(val host: String, val port: Int, val pathAndQuery: String)

    private fun parseHttpTarget(target: String, headers: List<Pair<String, String>>): HttpTarget {
        return if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
            val schemeEnd = target.indexOf("://")
            val defaultPort = if (target.startsWith("https://", ignoreCase = true)) 443 else 80
            val rest = target.substring(schemeEnd + 3)
            val pathIdx = rest.indexOf('/')
            val authority = if (pathIdx >= 0) rest.substring(0, pathIdx) else rest
            val path = if (pathIdx >= 0) rest.substring(pathIdx) else "/"
            val (h, p) = parseHostPort(authority, defaultPort)
            HttpTarget(h, p, path)
        } else {
            val hostHeader = headers.firstOrNull { it.first.equals("host", ignoreCase = true) }?.second.orEmpty()
            val (h, p) = parseHostPort(hostHeader, 80)
            HttpTarget(h, p, target)
        }
    }
}
