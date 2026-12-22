package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.AutoPilotApp
import com.example.BuildConfig
import com.example.automation.WebViewHardeningManager
import com.example.privilege.PrivilegeCheckResult
import com.example.ui.ProfilePreferences
import com.example.ui.components.AutoPilotCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.Amber
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.Crimson
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.Emerald
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.MagentaAvatar
import java.util.Locale

@Composable
fun ProfileScreen(
    prefs: ProfilePreferences,
    privilegeStatus: com.example.shizuku.PrivilegeStatus,
    shizukuState: com.example.shizuku.ShizukuLiveState,
    rootResult: PrivilegeCheckResult?,
    shizukuResult: PrivilegeCheckResult?,
    onUpdatePrefs: ((ProfilePreferences) -> ProfilePreferences) -> Unit,
    onRunRootProbe: () -> Unit,
    onRunShizukuProbe: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onRestoreSystemSettings: () -> Unit,
    onOpenPermissionGate: () -> Unit,
    onClearCache: () -> Unit,
    onExportJson: (Boolean) -> String,
    onReadCrashLog: () -> String,
    onResetVault: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    var showEditProfile by remember { mutableStateOf(false) }
    var showCrashDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportStripSecrets by remember { mutableStateOf(true) }

    val cacheMb = remember {
        String.format(Locale.US, "%.2f MB", WebViewHardeningManager.computeWebViewStorageBytes(context) / (1024.0 * 1024.0))
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("profile_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Owner Identity Card (Rajuyan Ahmed Saikot, magenta R avatar)
        item {
            AutoPilotCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(MagentaAvatar, Color(0xFF9333EA)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "R",
                            style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(prefs.ownerName, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                        Text(prefs.email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(prefs.telegramUrl, style = MaterialTheme.typography.labelSmall, color = CyanAccent)
                    }
                    IconButton(onClick = { showEditProfile = true }) {
                        Icon(Icons.Filled.Edit, contentDescription = "Edit profile")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadge("Local Vault", Emerald)
                    StatusBadge("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", CyanAccent)
                    StatusBadge("Zero Trackers", ElectricBlue)
                }
            }
        }

        // Theme, Privacy FLAG_SECURE & Defaults
        item {
            AutoPilotCard {
                Text("Appearance & Privacy", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = prefs.themeMode == mode,
                            onClick = { onUpdatePrefs { it.copy(themeMode = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Privacy Mode (FLAG_SECURE)", style = MaterialTheme.typography.bodyLarge)
                        Text("Optional — blocks screenshots & Recents (may blank emulator preview)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = prefs.flagSecureEnabled,
                        onCheckedChange = { v -> onUpdatePrefs { it.copy(flagSecureEnabled = v) } },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Keep Alive Service (START_STICKY)", modifier = Modifier.weight(1f))
                    Switch(checked = prefs.keepAliveEnabled, onCheckedChange = { v -> onUpdatePrefs { it.copy(keepAliveEnabled = v) } })
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-Resume after network restore", modifier = Modifier.weight(1f))
                    Switch(checked = prefs.autoResumeEnabled, onCheckedChange = { v -> onUpdatePrefs { it.copy(autoResumeEnabled = v) } })
                }
            }
        }

        // Dual-Mode Privilege Engine (Root UID 0 + Shizuku UID 2000)
        item {
            AutoPilotCard(borderColor = CyanAccent.copy(alpha = 0.5f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, tint = CyanAccent)
                        Spacer(Modifier.width(8.dp))
                        Text("Dual Privilege Engine", style = MaterialTheme.typography.titleMedium)
                    }
                    StatusBadge(
                        text = privilegeStatus.badgeLabel,
                        color = when (privilegeStatus) {
                            com.example.shizuku.PrivilegeStatus.ROOT_READY,
                            com.example.shizuku.PrivilegeStatus.SHIZUKU_READY -> Emerald
                            com.example.shizuku.PrivilegeStatus.WEBVIEW_ONLY,
                            com.example.shizuku.PrivilegeStatus.SHIZUKU_NOT_RUNNING -> Amber
                            else -> Crimson
                        },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusBadge(
                            text = when {
                                rootResult?.available == true -> "Root UID 0 ✓"
                                rootResult != null -> "Root: Denied"
                                else -> "Root: Standby"
                            },
                            color = if (rootResult?.available == true) Emerald else Amber,
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = onRunRootProbe,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                            modifier = Modifier.fillMaxWidth().testTag("probe_root_btn"),
                        ) { Text("Verify Root") }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        val shizukuBadgeText = when {
                            shizukuResult?.available == true -> "Shizuku UID 2000 ✓"
                            !shizukuState.installed -> "Shizuku: Not Installed"
                            !shizukuState.binderAlive -> "Shizuku: Offline"
                            !shizukuState.permissionGranted -> "Shizuku: Denied"
                            else -> "Shizuku: Ready"
                        }
                        val shizukuBadgeColor = when {
                            shizukuResult?.available == true || shizukuState.permissionGranted -> Emerald
                            shizukuState.binderAlive && !shizukuState.permissionGranted -> Crimson
                            else -> Amber
                        }
                        StatusBadge(
                            text = shizukuBadgeText,
                            color = shizukuBadgeColor,
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = onRunShizukuProbe,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7490)),
                            modifier = Modifier.fillMaxWidth().testTag("probe_shizuku_btn"),
                        ) { Text("Verify Shizuku") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        "Shizuku Guide (Android 11+): Developer Options -> Wireless Debugging -> Pairing -> Start Shizuku."
                    } else {
                        "Shizuku Guide (Android 7–10): Use Root (Magisk/Sui) OR PC ADB command (Wireless Debugging is Android 11+ only)."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (rootResult != null || shizukuResult != null || shizukuState.lastError.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    val proof = buildString {
                        rootResult?.let { append("Root (${it.latencyMs}ms): ${it.proofOutput}\n") }
                        shizukuResult?.let { append("Shizuku (${it.latencyMs}ms): ${it.proofOutput}\n") }
                        if (shizukuState.lastError.isNotBlank()) {
                            append("Shizuku Status: ${shizukuState.lastError}")
                        }
                    }.trim()
                    Text(
                        proof,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = if (rootResult?.available == true || shizukuResult?.available == true) Emerald else Amber,
                    )
                    TextButton(onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cb?.setPrimaryClip(ClipData.newPlainText("AutoPilot Proof", proof))
                        onToast("Copied IPC/Root proof")
                    }) { Text("Copy Proof", color = CyanAccent) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onRequestShizukuPermission, modifier = Modifier.weight(1f)) {
                        Text("Grant Shizuku", maxLines = 1)
                    }
                    OutlinedButton(onClick = onRestoreSystemSettings, modifier = Modifier.weight(1f)) {
                        Text("Restore System", maxLines = 1)
                    }
                }
            }
        }

        // Mandatory 2026 Honesty & Platform Limits Card
        item {
            AutoPilotCard(borderColor = Amber.copy(alpha = 0.55f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = Amber)
                    Spacer(Modifier.width(8.dp))
                    Text("2026 Honesty & Limits", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "• Phone Data Leak Protection (Achievable): Real IP, DNS, DoT/DoQ 853, IPv6, WebRTC, QUIC/UDP, X-Requested-With, Safe Browsing, DownloadManager, Camera/Mic/GPS/DRM/Clipboard/Sensors/Battery/TTS/Storage & Recents screenshots are strictly isolated inside AutoPilot.\n" +
                        "• Enterprise WAF Reality: No standard Android WebView can guarantee 100% undetectability against Cloudflare Enterprise, Akamai, DataDome, or Arkose (TLS JA4/H2 frames, ARM rasterizer math, IP reputation). BoringSSL runs end-to-end without MITM.\n" +
                        "• VPN Scope: Scoped strictly to AutoPilot via .addAllowedApplication() so other apps (WhatsApp, YouTube, Chrome) never lose internet.\n" +
                        "• Captchas: Turnstile/reCAPTCHA/hCaptcha pause safely for manual solve.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Diagnostics, Cache, Export & Reset
        item {
            AutoPilotCard {
                Text("Diagnostics & Vault Management", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onOpenPermissionGate, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Permissions", maxLines = 1)
                    }
                    OutlinedButton(onClick = onClearCache, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear ($cacheMb)", maxLines = 1)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { showExportDialog = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export JSON", maxLines = 1)
                    }
                    OutlinedButton(onClick = { showCrashDialog = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Crash Logs", maxLines = 1)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { showResetConfirm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                    modifier = Modifier.fillMaxWidth().testTag("reset_local_vault_btn"),
                ) {
                    Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Reset Local Vault")
                }
            }
        }
    }

    if (showEditProfile) {
        var emailDraft by remember { mutableStateOf(prefs.email) }
        var tgDraft by remember { mutableStateOf(prefs.telegramUrl) }
        AlertDialog(
            onDismissRequest = { showEditProfile = false },
            title = { Text("Edit Local Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = emailDraft, onValueChange = { emailDraft = it }, label = { Text("Local Email") }, singleLine = true)
                    OutlinedTextField(value = tgDraft, onValueChange = { tgDraft = it }, label = { Text("Telegram URL") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onUpdatePrefs { it.copy(email = emailDraft.trim(), telegramUrl = tgDraft.trim()) }
                    showEditProfile = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditProfile = false }) { Text("Cancel") } },
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Export Local Vault JSON") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Strip secrets (recommended)", modifier = Modifier.weight(1f))
                    Switch(checked = exportStripSecrets, onCheckedChange = { exportStripSecrets = it })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val json = onExportJson(!exportStripSecrets)
                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cb?.setPrimaryClip(ClipData.newPlainText("AutoPilot Vault Export", json))
                    onToast("Exported sanitized JSON to clipboard")
                    showExportDialog = false
                }) { Text("Copy JSON") }
            },
            dismissButton = { TextButton(onClick = { showExportDialog = false }) { Text("Cancel") } },
        )
    }

    if (showCrashDialog) {
        AlertDialog(
            onDismissRequest = { showCrashDialog = false },
            title = { Text("Sanitized Crash Log") },
            text = {
                Text(
                    onReadCrashLog(),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                )
            },
            confirmButton = { TextButton(onClick = { showCrashDialog = false }) { Text("Close") } },
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset Local Vault?") },
            text = { Text("Deletes all saved proxies, schedules, history, logs, and AES-256-GCM vault secrets. Cannot be undone.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                    onClick = {
                        onResetVault()
                        showResetConfirm = false
                    },
                ) { Text("Wipe All") }
            },
            dismissButton = { TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") } },
        )
    }
}
