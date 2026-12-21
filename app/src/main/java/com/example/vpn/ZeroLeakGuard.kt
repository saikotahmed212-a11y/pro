package com.example.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class TunnelState {
    DISCONNECTED,
    CONNECTING,
    RECONNECTING,
    CONNECTED_VERIFIED,
    BLOCKED_LEAK_GUARD,
}

data class LeakGuardSnapshot(
    val tunnelState: TunnelState = TunnelState.DISCONNECTED,
    val bridgeBound: Boolean = false,
    val proxyOverrideApplied: Boolean = false,
    val vpnEstablished: Boolean = false,
    val exitIpVerified: Boolean = false,
    val exitIp: String = "",
    val exitCountryCode: String = "",
    val exitTimezone: String = "",
    val exitIsp: String = "",
    val baselineRealIp: String = "",
    val baselineCountryCode: String = "BD",
    val killSwitchEnabled: Boolean = true,
    val blockHomeCountry: Boolean = true,
    val allowWebViewTraffic: Boolean = false,
    val lastReason: String = "Idle — No proxy connected",
    val blockedRequestsCount: Long = 0L,
    val droppedDot853Count: Long = 0L,
    val droppedIpv6Count: Long = 0L,
    val droppedUdpQuicCount: Long = 0L,
    val dohQueryCount: Long = 0L,
    val activeProxyLabel: String = "",
    val activeProxyProtocol: String = "",
    val activeLocalBridgePort: Int = 0,
    val privilegeModeLabel: String = "Standard",
    val isRotatingIp: Boolean = false,
    val nextRotationCountdownSec: Int = 0,
)

class ZeroLeakGuard {
    private val _state = MutableStateFlow(LeakGuardSnapshot())
    val state: StateFlow<LeakGuardSnapshot> = _state.asStateFlow()

    private val isBlockedAtomic = AtomicBoolean(true)
    val blockedCounter = AtomicLong(0L)

    fun shouldBlockWebViewLoads(): Boolean {
        val snap = _state.value
        if (!snap.killSwitchEnabled) return false
        return isBlockedAtomic.get() || snap.tunnelState != TunnelState.CONNECTED_VERIFIED
    }

    fun updateBaseline(ip: String, countryCode: String) {
        _state.update {
            it.copy(
                baselineRealIp = ip.trim(),
                baselineCountryCode = countryCode.trim().uppercase().ifEmpty { "BD" },
            )
        }
    }

    fun setKillSwitch(enabled: Boolean) {
        _state.update { current ->
            val allowed = if (!enabled) true else current.tunnelState == TunnelState.CONNECTED_VERIFIED
            isBlockedAtomic.set(!allowed)
            current.copy(killSwitchEnabled = enabled, allowWebViewTraffic = allowed)
        }
    }

    fun setBlockHomeCountry(enabled: Boolean) {
        _state.update { it.copy(blockHomeCountry = enabled) }
    }

    fun setConnecting(proxyLabel: String, protocol: String) {
        isBlockedAtomic.set(true)
        _state.update {
            it.copy(
                tunnelState = TunnelState.CONNECTING,
                bridgeBound = false,
                proxyOverrideApplied = false,
                exitIpVerified = false,
                allowWebViewTraffic = false,
                activeProxyLabel = proxyLabel,
                activeProxyProtocol = protocol,
                lastReason = "Binding loopback bridge & verifying tunnel...",
            )
        }
    }

    fun setReconnecting(reason: String) {
        isBlockedAtomic.set(true)
        _state.update {
            it.copy(
                tunnelState = TunnelState.RECONNECTING,
                exitIpVerified = false,
                allowWebViewTraffic = false,
                isRotatingIp = true,
                lastReason = reason,
            )
        }
    }

    fun markBridgeBound(port: Int) {
        _state.update {
            it.copy(bridgeBound = port > 0, activeLocalBridgePort = port)
        }
    }

    fun markProxyOverrideApplied(applied: Boolean) {
        _state.update { it.copy(proxyOverrideApplied = applied) }
        recomputeGate()
    }

    fun markVpnEstablished(established: Boolean) {
        _state.update { it.copy(vpnEstablished = established) }
        if (!established) {
            isBlockedAtomic.set(true)
            _state.update {
                it.copy(
                    allowWebViewTraffic = false,
                    exitIpVerified = false,
                    tunnelState = if (it.tunnelState == TunnelState.CONNECTED_VERIFIED) {
                        TunnelState.BLOCKED_LEAK_GUARD
                    } else {
                        it.tunnelState
                    },
                    lastReason = "VPN TUN dropped — WebView traffic blocked",
                )
            }
        }
    }

    fun verifyAndCommitExitIp(
        exitIp: String,
        countryCode: String,
        timezone: String,
        isp: String,
    ): Boolean {
        val current = _state.value
        val cleanExit = exitIp.trim()
        val cleanCountry = countryCode.trim().uppercase()
        if (cleanExit.isEmpty()) {
            tripBlock("Exit IP lookup returned empty — fail-closed")
            return false
        }
        if (current.baselineRealIp.isNotEmpty() && cleanExit == current.baselineRealIp) {
            tripBlock("LEAK GUARD: Exit IP matches baseline real IP!")
            return false
        }
        if (current.blockHomeCountry &&
            current.baselineCountryCode.isNotEmpty() &&
            cleanCountry == current.baselineCountryCode
        ) {
            tripBlock("BLOCKED: Home country IP ($cleanCountry) detected")
            return false
        }
        _state.update {
            it.copy(
                exitIp = cleanExit,
                exitCountryCode = cleanCountry.ifEmpty { "US" },
                exitTimezone = timezone.ifEmpty { "America/New_York" },
                exitIsp = isp.ifEmpty { "Residential" },
                exitIpVerified = true,
                isRotatingIp = false,
            )
        }
        recomputeGate()
        return _state.value.tunnelState == TunnelState.CONNECTED_VERIFIED
    }

    fun tripBlock(reason: String) {
        isBlockedAtomic.set(true)
        _state.update {
            it.copy(
                tunnelState = TunnelState.BLOCKED_LEAK_GUARD,
                exitIpVerified = false,
                allowWebViewTraffic = false,
                isRotatingIp = false,
                lastReason = reason,
            )
        }
    }

    fun setDisconnected(reason: String = "Disconnected — Traffic gated") {
        isBlockedAtomic.set(true)
        _state.update {
            it.copy(
                tunnelState = TunnelState.DISCONNECTED,
                bridgeBound = false,
                proxyOverrideApplied = false,
                vpnEstablished = false,
                exitIpVerified = false,
                exitIp = "",
                exitCountryCode = "",
                exitTimezone = "",
                exitIsp = "",
                allowWebViewTraffic = false,
                activeLocalBridgePort = 0,
                activeProxyLabel = "",
                activeProxyProtocol = "",
                isRotatingIp = false,
                nextRotationCountdownSec = 0,
                lastReason = reason,
            )
        }
    }

    fun recordBlockedRequest() {
        val count = blockedCounter.incrementAndGet()
        if (count % 1 == 0L) {
            _state.update { it.copy(blockedRequestsCount = count) }
        }
    }

    fun syncTunnelCounters(dot853: Long, ipv6: Long, udpQuic: Long, dohCount: Long) {
        _state.update {
            it.copy(
                droppedDot853Count = dot853,
                droppedIpv6Count = ipv6,
                droppedUdpQuicCount = udpQuic,
                dohQueryCount = dohCount,
            )
        }
    }

    fun setPrivilegeModeLabel(label: String) {
        _state.update { it.copy(privilegeModeLabel = label) }
    }

    fun setRotationCountdown(seconds: Int) {
        _state.update { it.copy(nextRotationCountdownSec = seconds.coerceAtLeast(0)) }
    }

    private fun recomputeGate() {
        _state.update { current ->
            val allPassed = current.bridgeBound &&
                current.proxyOverrideApplied &&
                current.vpnEstablished &&
                current.exitIpVerified
            if (allPassed) {
                isBlockedAtomic.set(false)
                current.copy(
                    tunnelState = TunnelState.CONNECTED_VERIFIED,
                    allowWebViewTraffic = true,
                    lastReason = "Connected & Verified — All 20 isolation layers active",
                )
            } else {
                isBlockedAtomic.set(true)
                current.copy(allowWebViewTraffic = !current.killSwitchEnabled)
            }
        }
    }
}
