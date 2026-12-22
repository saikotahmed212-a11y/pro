package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ActivityLogEntity
import com.example.data.AutomationMode
import com.example.data.ScheduleEntity
import com.example.ui.AutomationSessionUiState
import com.example.ui.ProfilePreferences
import com.example.ui.components.AutoPilotCard
import com.example.ui.components.EmptyStateBox
import com.example.ui.components.GradientBannerButton
import com.example.ui.components.MiniStatTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.Emerald
import com.example.vpn.LeakGuardSnapshot
import com.example.vpn.TunnelState

@Composable
fun HomeScreen(
    vpnState: LeakGuardSnapshot,
    session: AutomationSessionUiState,
    schedules: List<ScheduleEntity>,
    logs: List<ActivityLogEntity>,
    prefs: ProfilePreferences,
    onNewAutomation: () -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenVpn: () -> Unit,
    onOpenHistory: () -> Unit,
    onAddSchedule: (String, String, AutomationMode, Int, Int, String, String) -> Unit,
    onToggleSchedule: (ScheduleEntity, Boolean) -> Unit,
    onDeleteSchedule: (Long) -> Unit,
) {
    val context = LocalContext.current
    var showAddSchedule by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero Ready / Active Status Card
        item {
            val isProtected = vpnState.tunnelState == TunnelState.CONNECTED_VERIFIED
            val heroColor = when {
                vpnState.tunnelState == TunnelState.BLOCKED_LEAK_GUARD -> Crimson
                isProtected -> Emerald
                session.isRunning -> ElectricBlue
                else -> Emerald
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                heroColor.copy(alpha = 0.25f),
                                MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        ),
                    )
                    .clickable { if (session.isRunning) onOpenMonitor() else onNewAutomation() }
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(heroColor.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = "Protection Status",
                            tint = heroColor,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (session.isRunning) "Automation Active • R${session.roundNumber}" else "Ready to Automate!",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (isProtected) {
                                "Exit ${vpnState.exitIp} (${vpnState.exitCountryCode}) • 20 layers ON"
                            } else {
                                "Start a zero-leak session or connect a proxy first."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusBadge(text = vpnState.privilegeModeLabel, color = CyanAccent)
                            StatusBadge(
                                text = if (isProtected) "Verified" else "Unconnected",
                                color = if (isProtected) Emerald else Amber,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Open",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 4 Quick Metrics Grid
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MiniStatTile(
                    value = if (session.isRunning && !session.isPaused) "1" else "0",
                    label = "Active",
                    accent = CyanAccent,
                    modifier = Modifier.weight(1f),
                )
                MiniStatTile(
                    value = session.tabs.size.toString(),
                    label = "Tabs",
                    accent = ElectricBlue,
                    modifier = Modifier.weight(1f),
                )
                MiniStatTile(
                    value = "${session.activeConfig.refreshSeconds}s",
                    label = "Refresh",
                    accent = Amber,
                    modifier = Modifier.weight(1f),
                )
                MiniStatTile(
                    value = if (vpnState.tunnelState == TunnelState.CONNECTED_VERIFIED) "Safe" else "Gate",
                    label = "Status",
                    accent = if (vpnState.tunnelState == TunnelState.CONNECTED_VERIFIED) Emerald else Amber,
                    modifier = Modifier.weight(1f).clickable { onOpenVpn() },
                )
            }
        }

        // Primary CTA
        item {
            GradientBannerButton(
                text = "+ New Automation",
                colors = listOf(ElectricBlue, Color(0xFF1D62E8)),
                onClick = onNewAutomation,
                modifier = Modifier.testTag("home_new_automation_btn"),
            )
        }

        // Telegram Channel Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF145DA0), ElectricBlue)))
                    .clickable {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(prefs.telegramUrl))
                            context.startActivity(intent)
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Telegram",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Join our Telegram Channel",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                        )
                        Text(
                            "Get latest updates & support • ${prefs.ownerName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = Color.White,
                    )
                }
            }
        }

        // Active Task Section
        item {
            SectionHeader(
                title = "Active Tasks",
                actionLabel = if (session.tabs.isNotEmpty()) "Monitor ->" else null,
                onAction = onOpenMonitor,
            )
            if (session.isRunning) {
                AutoPilotCard(onClick = onOpenMonitor, borderColor = ElectricBlue.copy(alpha = 0.55f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (session.isPaused) Icons.Filled.PauseCircle else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = if (session.isPaused) Amber else Emerald,
                            modifier = Modifier.size(26.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${session.activeConfig.mode.label} • Round ${session.roundNumber}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "${session.tabs.size} tabs • ${session.totalCtaClicks} CTA auto-clicks • Pool ${session.activeConfig.concurrentPool}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusBadge(
                            text = if (session.isPaused) "Paused" else "Live",
                            color = if (session.isPaused) Amber else Emerald,
                        )
                    }
                }
            } else {
                EmptyStateBox(
                    title = "No active tasks",
                    subtitle = "Tap + New Automation to launch 1–100 isolated tabs.",
                )
            }
        }

        // Schedules Section
        item {
            SectionHeader(
                title = "Schedules",
                actionLabel = "+ Add",
                onAction = { showAddSchedule = true },
            )
        }
        if (schedules.isEmpty()) {
            item {
                EmptyStateBox(
                    title = "No schedules yet",
                    subtitle = "Schedule daily or interval runs with custom tab pools.",
                )
            }
        } else {
            items(schedules, key = { it.id }) { sched ->
                AutoPilotCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Schedule, contentDescription = null, tint = CyanAccent)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sched.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(
                                "${sched.mode} • ${sched.tabCount} tabs • ${sched.timeLabel} (${sched.repeatRule})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = sched.enabled,
                            onCheckedChange = { onToggleSchedule(sched, it) },
                        )
                        IconButton(onClick = { onDeleteSchedule(sched.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete schedule", tint = Crimson)
                        }
                    }
                }
            }
        }

        // Recent Activity Section
        item {
            SectionHeader(
                title = "Recent Activity",
                actionLabel = "View All ->",
                onAction = onOpenHistory,
            )
        }
        if (logs.isEmpty()) {
            item {
                EmptyStateBox(
                    title = "System started cleanly",
                    subtitle = "All events are sanitized locally (zero credentials logged).",
                )
            }
        } else {
            items(logs.take(5), key = { it.id }) { log ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val tint = when (log.level) {
                            "SUCCESS", "CLICK" -> Emerald
                            "WARN" -> Amber
                            "ERROR" -> Crimson
                            else -> ElectricBlue
                        }
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(log.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                            Text(log.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (showAddSchedule) {
        AddScheduleDialog(
            onDismiss = { showAddSchedule = false },
            onSave = { name, urls, mode, tabs, pool, time, repeat ->
                onAddSchedule(name, urls, mode, tabs, pool, time, repeat)
                showAddSchedule = false
            },
        )
    }
}

@Composable
private fun AddScheduleDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, AutomationMode, Int, Int, String, String) -> Unit,
) {
    var name by remember { mutableStateOf("Morning CTA Run") }
    var urls by remember { mutableStateOf("https://example.com") }
    var tabs by remember { mutableStateOf("4") }
    var pool by remember { mutableStateOf("4") }
    var time by remember { mutableStateOf("09:00") }
    var repeat by remember { mutableStateOf("Daily") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Schedule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Schedule Name") }, singleLine = true)
                OutlinedTextField(value = urls, onValueChange = { urls = it }, label = { Text("Target URLs") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = tabs, onValueChange = { tabs = it }, label = { Text("Tabs") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = pool, onValueChange = { pool = it }, label = { Text("Pool") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = time, onValueChange = { time = it }, label = { Text("Time") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = repeat, onValueChange = { repeat = it }, label = { Text("Repeat") }, modifier = Modifier.weight(1f), singleLine = true)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedTabs = tabs.toIntOrNull()?.coerceIn(1, 100) ?: 4
                    val parsedPool = (pool.toIntOrNull()?.coerceIn(1, 100) ?: 4).coerceAtMost(parsedTabs)
                    onSave(
                        name,
                        urls,
                        AutomationMode.AUTO_AGENT,
                        parsedTabs,
                        parsedPool,
                        time,
                        repeat,
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
