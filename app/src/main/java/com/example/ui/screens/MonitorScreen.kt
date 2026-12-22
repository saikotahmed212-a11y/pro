package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ActivityLogEntity
import com.example.data.TabStatus
import com.example.ui.AutomationSessionUiState
import com.example.ui.MonitorFilter
import com.example.ui.components.AutoPilotCard
import com.example.ui.components.MiniStatTile
import com.example.ui.components.StatusBadge
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.Emerald
import com.example.ui.theme.VioletAccent
import com.example.vpn.LeakGuardSnapshot
import java.util.Locale

@Composable
fun MonitorScreen(
    session: AutomationSessionUiState,
    vpnState: LeakGuardSnapshot,
    logs: List<ActivityLogEntity>,
    onBack: () -> Unit,
    onSelectFilter: (MonitorFilter) -> Unit,
    onOpenTab: (Int) -> Unit,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onAddTab: () -> Unit,
    onRestart: () -> Unit,
    onRotateNow: () -> Unit,
) {
    val liveCount = session.tabs.count { it.status == TabStatus.LIVE || it.status == TabStatus.CLICKING }
    val pausedCount = session.tabs.count { it.status == TabStatus.PAUSED }
    val challengeCount = session.tabs.count { it.status == TabStatus.CHALLENGE }
    val stoppedCount = session.tabs.count { it.status == TabStatus.STOPPED }

    val filteredTabs = remember(session.tabs, session.monitorFilter) {
        when (session.monitorFilter) {
            MonitorFilter.ALL -> session.tabs
            MonitorFilter.LIVE -> session.tabs.filter { it.status == TabStatus.LIVE || it.status == TabStatus.CLICKING || it.status == TabStatus.CLEARING_CACHE }
            MonitorFilter.QUEUED -> session.tabs.filter { it.status == TabStatus.QUEUED }
            MonitorFilter.CHALLENGE -> session.tabs.filter { it.status == TabStatus.CHALLENGE }
            MonitorFilter.STOPPED -> session.tabs.filter { it.status == TabStatus.STOPPED }
        }
    }
    val tabRows = remember(filteredTabs) { filteredTabs.chunked(2) }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("monitor_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Monitor", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                Text(
                    "Round ${session.roundNumber} • ${session.activeConfig.mode.label} • Pool ${session.activeConfig.concurrentPool}",
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanAccent,
                )
            }
            StatusBadge(
                text = if (session.isClearingBarrier) "Clearing Cache" else if (session.isRunning) if (session.isPaused) "Paused" else "Live" else "Stopped",
                color = if (session.isClearingBarrier) VioletAccent else if (session.isRunning) if (session.isPaused) Amber else Emerald else Crimson,
            )
            IconButton(onClick = onRestart) {
                Icon(Icons.Filled.Refresh, contentDescription = "Restart session")
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 6 Metrics (2 rows of 3)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniStatTile("$liveCount", "Running", Emerald, Modifier.weight(1f))
                        MiniStatTile("$pausedCount", "Paused", Amber, Modifier.weight(1f))
                        MiniStatTile("$stoppedCount", "Stopped", Crimson, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniStatTile("${session.tabs.size}", "Total Tabs", ElectricBlue, Modifier.weight(1f))
                        MiniStatTile("${session.totalCtaClicks}", "CTA Clicks", CyanAccent, Modifier.weight(1f))
                        MiniStatTile("$challengeCount", "Challenge", Amber, Modifier.weight(1f))
                    }
                }
            }

            // Filter Chips
            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MonitorFilter.entries.forEach { f ->
                        FilterChip(
                            selected = session.monitorFilter == f,
                            onClick = { onSelectFilter(f) },
                            label = {
                                Text(if (f == MonitorFilter.ALL) "All (${session.tabs.size})" else f.label)
                            },
                        )
                    }
                }
            }

            // Virtualized 2-col tab grid
            items(tabRows, key = { row -> row.first().tabIndex }) { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (tab in row) {
                        val statusColor = when (tab.status) {
                            TabStatus.LIVE, TabStatus.CLICKING -> Emerald
                            TabStatus.QUEUED -> ElectricBlue
                            TabStatus.PAUSED, TabStatus.CHALLENGE -> Amber
                            TabStatus.CLEARING_CACHE -> VioletAccent
                            TabStatus.STOPPED -> Crimson
                            TabStatus.LOADING -> CyanAccent
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("monitor_tab_${tab.tabIndex}")
                                .clickable { onOpenTab(tab.tabIndex) },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("Tab ${tab.tabIndex}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                                    StatusBadge(tab.status.label, statusColor)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    tab.url,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    tab.profile.displayName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = CyanAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                val phaseLabel = if (tab.dwellRemainingSec > 0) {
                                    "${tab.cyclePhase.label} ${tab.dwellRemainingSec}s"
                                } else tab.cyclePhase.label
                                Text(
                                    "$phaseLabel • Clicks: ${tab.ctaClicks} • R${tab.refreshes} • ${tab.uptimeSec}s",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            // Environment & Network Card
            item {
                AutoPilotCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Environment & Network", style = MaterialTheme.typography.titleMedium)
                        StatusBadge(vpnState.privilegeModeLabel, CyanAccent)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Exit IP: ${vpnState.exitIp.ifEmpty { "None (gated)" }}  •  Country: ${vpnState.exitCountryCode.ifEmpty { "--" }}", style = MaterialTheme.typography.labelSmall)
                    Text("TZ: ${vpnState.exitTimezone.ifEmpty { "America/New_York" }}  •  Kill Switch: ${if (vpnState.killSwitchEnabled) "ON" else "OFF"}", style = MaterialTheme.typography.labelSmall)
                    Text(
                        "Rotation: ${if (vpnState.nextRotationCountdownSec > 0) "${vpnState.nextRotationCountdownSec}s" else "Manual"}  •  Last wipe: ${String.format(Locale.US, "%.2f MB", session.lastCacheClearedMb)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onRotateNow,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Rotate IP Now")
                    }
                }
            }

            // Sanitized Live Activity
            item {
                AutoPilotCard {
                    Text("Live Activity (Sanitized)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    logs.take(8).forEach { log ->
                        val color = when (log.level) {
                            "CLICK", "SUCCESS" -> Emerald
                            "WARN" -> Amber
                            "ERROR" -> Crimson
                            else -> CyanAccent
                        }
                        Text(
                            "• ${log.title}: ${log.detail}",
                            style = MaterialTheme.typography.labelSmall,
                            color = color,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }

        // Fixed Bottom Control Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onTogglePause,
                    modifier = Modifier.weight(1f).testTag("monitor_pause_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                ) {
                    Icon(if (session.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (session.isPaused) "Resume" else "Pause", maxLines = 1)
                }
                Button(
                    onClick = onStop,
                    modifier = Modifier.weight(1f).testTag("monitor_stop_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stop", maxLines = 1)
                }
                Button(
                    onClick = onAddTab,
                    modifier = Modifier.weight(1f).testTag("monitor_add_tab_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF283248)),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Tab", maxLines = 1)
                }
            }
        }
    }
}
