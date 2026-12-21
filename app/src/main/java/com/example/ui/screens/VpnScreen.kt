package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ProxyNodeEntity
import com.example.security.AuditStatus
import com.example.security.LeakAuditItem
import com.example.security.LogSanitizer
import com.example.ui.ProxyStrategy
import com.example.ui.RotationLinkConfig
import com.example.ui.components.AutoPilotCard
import com.example.ui.components.EmptyStateBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.Emerald
import com.example.vpn.LeakGuardSnapshot
import com.example.vpn.ProxyProtocol
import com.example.vpn.TunnelState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VpnScreen(
    vpnState: LeakGuardSnapshot,
    proxies: List<ProxyNodeEntity>,
    activeProxyId: Long?,
    rotationConfig: RotationLinkConfig,
    proxyStrategy: ProxyStrategy,
    failoverEnabled: Boolean,
    auditResults: List<LeakAuditItem>,
    isRunningAudit: Boolean,
    onConnectProxy: (ProxyNodeEntity) -> Unit,
    onDisconnect: () -> Unit,
    onSwitchNextProxy: () -> Unit,
    onAddBulkProxies: (String, ProxyProtocol, Boolean, String) -> Unit,
    onDeleteProxy: (Long) -> Unit,
    onTestAllProxies: () -> Unit,
    onClearAllProxies: () -> Unit,
    onSetStrategy: (ProxyStrategy) -> Unit,
    onSetFailover: (Boolean) -> Unit,
    onSetKillSwitch: (Boolean) -> Unit,
    onSaveRotation: (RotationLinkConfig) -> Unit,
    onRotateNow: () -> Unit,
    onRunLeakAudit: () -> Unit,
) {
    var showAddModal by remember { mutableStateOf(false) }
    var rotUrlDraft by remember(rotationConfig.url) { mutableStateOf(rotationConfig.url) }
    var rotIntervalDraft by remember(rotationConfig.intervalSec) { mutableStateOf(rotationConfig.intervalSec.toString()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("vpn_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 3-State Hero Protection Card
        item {
            val (heroTitle, heroSubtitle, heroColor) = when (vpnState.tunnelState) {
                TunnelState.CONNECTED_VERIFIED -> Triple(
                    "Your Connection is Protected",
                    "Exit ${vpnState.exitIp} (${vpnState.exitCountryCode}) • ${vpnState.activeProxyProtocol} via 127.0.0.1:${vpnState.activeLocalBridgePort}",
                    Emerald,
                )
                TunnelState.CONNECTING, TunnelState.RECONNECTING -> Triple(
                    "Tunnel Syncing (Traffic Gated)",
                    vpnState.lastReason,
                    Amber,
                )
                TunnelState.BLOCKED_LEAK_GUARD -> Triple(
                    "Kill Switch Locked — Leak Prevented",
                    vpnState.lastReason,
                    Crimson,
                )
                TunnelState.DISCONNECTED -> Triple(
                    "Disconnected — Residential/Mobile Only",
                    "Database starts with 0 proxies. Add your own Residential or Mobile proxy below.",
                    ElectricBlue,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Brush.linearGradient(listOf(heroColor.copy(alpha = 0.25f), MaterialTheme.colorScheme.surfaceVariant)))
                    .padding(18.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = heroColor, modifier = Modifier.size(34.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(heroTitle, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                            Text(heroSubtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // Leak Protection Chips
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge("DNS: DoH", if (vpnState.vpnEstablished) Emerald else Amber)
                        StatusBadge("DoT 853: Drop", if (vpnState.vpnEstablished) Emerald else CyanAccent)
                        StatusBadge("WebRTC: Off", Emerald)
                        StatusBadge("IPv6: Guard", if (vpnState.vpnEstablished) Emerald else CyanAccent)
                        StatusBadge("QUIC: Drop", if (vpnState.vpnEstablished) Emerald else CyanAccent)
                        StatusBadge("X-RW: Off", Emerald)
                        StatusBadge("WebGPU: Guard", Emerald)
                        StatusBadge("DRM/Cam: Off", Emerald)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { if (vpnState.tunnelState == TunnelState.DISCONNECTED) proxies.firstOrNull()?.let(onConnectProxy) else onDisconnect() },
                            colors = ButtonDefaults.buttonColors(containerColor = if (vpnState.tunnelState == TunnelState.DISCONNECTED) ElectricBlue else Crimson),
                            modifier = Modifier.weight(1f).testTag("vpn_primary_toggle_btn"),
                        ) {
                            Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (vpnState.tunnelState == TunnelState.DISCONNECTED) "Connect" else "Disconnect", maxLines = 1)
                        }
                        OutlinedButton(onClick = onSwitchNextProxy, modifier = Modifier.weight(1f)) {
                            Text("Switch", maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onRotateNow, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Rotate Now", maxLines = 1)
                        }
                        Button(
                            onClick = onRunLeakAudit,
                            colors = ButtonDefaults.buttonColors(containerColor = Emerald),
                            modifier = Modifier.weight(1f).testTag("run_leak_audit_btn"),
                        ) {
                            if (isRunningAudit) {
                                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            } else {
                                Text("Run 12-Pt Audit", maxLines = 1, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // Live 12-Point Leak Audit Results Panel
        item {
            AnimatedVisibility(visible = auditResults.isNotEmpty()) {
                AutoPilotCard(borderColor = CyanAccent.copy(alpha = 0.5f)) {
                    val passes = auditResults.count { it.status == AuditStatus.PASS }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("12-Point Honest Leak Audit", style = MaterialTheme.typography.titleMedium)
                        StatusBadge("$passes / 12 PASS", if (passes >= 10) Emerald else Amber)
                    }
                    Spacer(Modifier.height(8.dp))
                    auditResults.forEach { item ->
                        val (icon, tint) = when (item.status) {
                            AuditStatus.PASS -> Icons.Filled.CheckCircle to Emerald
                            AuditStatus.WARN -> Icons.Filled.Warning to Amber
                            AuditStatus.FAIL -> Icons.Filled.Error to Crimson
                        }
                        Row(
                            modifier = Modifier.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(icon, contentDescription = item.status.name, tint = tint, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${item.index}. ${item.title}", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                Text(item.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Bulk Add Button + Strategy
        item {
            SectionHeader(title = "Saved Nodes (${proxies.size})", actionLabel = "+ Add Bulk Paste", onAction = { showAddModal = true })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                ProxyStrategy.entries.forEach { st ->
                    FilterChip(selected = proxyStrategy == st, onClick = { onSetStrategy(st) }, label = { Text(st.label) })
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onTestAllProxies, modifier = Modifier.weight(1f)) { Text("Test All") }
                OutlinedButton(onClick = onClearAllProxies, modifier = Modifier.weight(1f)) { Text("Clear All", color = Crimson) }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Strict Kill Switch (block traffic on drop)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = vpnState.killSwitchEnabled, onCheckedChange = onSetKillSwitch)
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-Failover to next verified node", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = failoverEnabled, onCheckedChange = onSetFailover)
            }
        }

        if (proxies.isEmpty()) {
            item {
                EmptyStateBox(
                    title = "0 Proxies Configured",
                    subtitle = "No fake or free proxies are bundled. Tap + Add Bulk Paste to add your own Residential/Mobile SOCKS5, HTTP, or HTTPS proxy.",
                )
            }
        } else {
            items(proxies, key = { it.id }) { node ->
                val isActive = activeProxyId == node.id && vpnState.tunnelState == TunnelState.CONNECTED_VERIFIED
                AutoPilotCard(
                    borderColor = if (isActive) Emerald else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                    onClick = { onConnectProxy(node) },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusBadge(node.protocol, if (node.protocol == "SOCKS5") CyanAccent else ElectricBlue)
                                if (isActive) StatusBadge("ACTIVE", Emerald)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(node.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${node.lastStatus}${if (node.lastExitIp.isNotEmpty()) " • Exit ${node.lastExitIp} (${node.lastCountryCode})" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onDeleteProxy(node.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete proxy", tint = Crimson)
                        }
                    }
                }
            }
        }

        // Standalone Mobile Proxy Rotation Link Card (ProxyStream Logic)
        item {
            AutoPilotCard {
                Text("Mobile Proxy IP Rotation Link", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Stored encrypted (AES-256-GCM). ${if (rotationConfig.url.isNotEmpty()) "Saved: ${LogSanitizer.maskUrl(rotationConfig.url)}" else "No rotation link saved yet."}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = rotUrlDraft,
                    onValueChange = { rotUrlDraft = it },
                    label = { Text("Rotation URL (POST/GET)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (rotUrlDraft.startsWith("http://", ignoreCase = true)) {
                    Text(
                        "Warning: http:// rotation link is cleartext. Prefer https:// when possible.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Amber,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = rotationConfig.method == "POST",
                        onClick = { onSaveRotation(rotationConfig.copy(method = "POST")) },
                        label = { Text("POST") },
                    )
                    FilterChip(
                        selected = rotationConfig.method == "GET",
                        onClick = { onSaveRotation(rotationConfig.copy(method = "GET")) },
                        label = { Text("GET") },
                    )
                    FilterChip(
                        selected = rotationConfig.intervalSec == 60,
                        onClick = { rotIntervalDraft = "60"; onSaveRotation(rotationConfig.copy(intervalSec = 60)) },
                        label = { Text("1m (60s)") },
                    )
                    FilterChip(
                        selected = rotationConfig.intervalSec == 185,
                        onClick = { rotIntervalDraft = "185"; onSaveRotation(rotationConfig.copy(intervalSec = 185)) },
                        label = { Text("3m+ Safe") },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-Rotate (${if (vpnState.nextRotationCountdownSec > 0) "${vpnState.nextRotationCountdownSec}s" else "${rotationConfig.intervalSec}s"})", modifier = Modifier.weight(1f))
                    Switch(
                        checked = rotationConfig.autoRotateEnabled,
                        onCheckedChange = { onSaveRotation(rotationConfig.copy(url = rotUrlDraft, autoRotateEnabled = it)) },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Trigger Directly (bypass proxy)", modifier = Modifier.weight(1f))
                    Switch(
                        checked = rotationConfig.directTrigger,
                        onCheckedChange = { onSaveRotation(rotationConfig.copy(url = rotUrlDraft, directTrigger = it)) },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            onSaveRotation(
                                rotationConfig.copy(
                                    url = rotUrlDraft.trim(),
                                    intervalSec = rotIntervalDraft.toIntOrNull()?.coerceAtLeast(60) ?: 185,
                                ),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Save Link") }
                    Button(
                        onClick = onRotateNow,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        modifier = Modifier.weight(1f),
                    ) { Text("Rotate IP Now") }
                }
                if (rotationConfig.lastStatus.isNotEmpty() || rotationConfig.lastIpDiff.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${rotationConfig.lastStatus}${if (rotationConfig.lastIpDiff.isNotEmpty()) " • ${rotationConfig.lastIpDiff}" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanAccent,
                    )
                }
            }
        }
    }

    if (showAddModal) {
        BulkAddProxyDialog(
            onDismiss = { showAddModal = false },
            onSave = { raw, proto, udp, rot ->
                onAddBulkProxies(raw, proto, udp, rot)
                showAddModal = false
            },
        )
    }
}

@Composable
private fun BulkAddProxyDialog(
    onDismiss: () -> Unit,
    onSave: (String, ProxyProtocol, Boolean, String) -> Unit,
) {
    var rawText by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(ProxyProtocol.SOCKS5) }
    var udpFlag by remember { mutableStateOf(false) }
    var rotUrl by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Residential / Mobile Proxies") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProxyProtocol.entries.forEach { p ->
                        FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.name) })
                    }
                }
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("Bulk Paste (one per line)") },
                    placeholder = { Text("host:port:username:secret\nsocks5://host:port") },
                    minLines = 3,
                    maxLines = 6,
                )
                if (protocol == ProxyProtocol.SOCKS5) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("UDP over SOCKS5 flag", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = udpFlag, onCheckedChange = { udpFlag = it })
                    }
                }
                OutlinedTextField(
                    value = rotUrl,
                    onValueChange = { rotUrl = it },
                    label = { Text("Optional Rotation Link (AES-256-GCM)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(rawText, protocol, udpFlag, rotUrl) },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
