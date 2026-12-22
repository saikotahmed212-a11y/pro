package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.ElectricBolt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.AppScreen
import com.example.ui.theme.Amber
import com.example.ui.theme.CardDark
import com.example.ui.theme.CardStroke
import com.example.ui.theme.Crimson
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.Emerald
import com.example.ui.theme.MagentaAvatar
import com.example.vpn.TunnelState

@Composable
fun AutoPilotCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardMod = if (onClick != null) modifier.clickable { onClick() } else modifier
    Surface(
        modifier = cardMod.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun AutoPilotTopBar(
    tunnelState: TunnelState,
    privilegeStatus: com.example.shizuku.PrivilegeStatus,
    onPrivilegeClick: () -> Unit,
    onVpnClick: () -> Unit,
    onAvatarClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(id = R.drawable.autopilot_icon_fg_1797844490778),
            contentDescription = "AutoPilot Shield Logo",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "AutoPilot",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when (tunnelState) {
                    TunnelState.CONNECTED_VERIFIED -> "VPN TUNNEL LIVE"
                    TunnelState.CONNECTING, TunnelState.RECONNECTING -> "VPN SYNCING"
                    TunnelState.BLOCKED_LEAK_GUARD -> "VPN LOCKED"
                    TunnelState.DISCONNECTED -> "BROWSER AUTOMATION"
                },
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 1.sp),
                color = when (tunnelState) {
                    TunnelState.CONNECTED_VERIFIED -> Emerald
                    TunnelState.CONNECTING, TunnelState.RECONNECTING -> Amber
                    TunnelState.BLOCKED_LEAK_GUARD -> Crimson
                    TunnelState.DISCONNECTED -> CyanAccent
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { onVpnClick() },
            )
        }
        val (privLabel, privColor) = when (privilegeStatus) {
            com.example.shizuku.PrivilegeStatus.ROOT_READY -> privilegeStatus.badgeLabel to Emerald
            com.example.shizuku.PrivilegeStatus.SHIZUKU_READY -> privilegeStatus.badgeLabel to Emerald
            com.example.shizuku.PrivilegeStatus.WEBVIEW_ONLY -> privilegeStatus.badgeLabel to Amber
            com.example.shizuku.PrivilegeStatus.SHIZUKU_NOT_RUNNING -> privilegeStatus.badgeLabel to Amber
            com.example.shizuku.PrivilegeStatus.SHIZUKU_PERMISSION_DENIED -> privilegeStatus.badgeLabel to Crimson
            com.example.shizuku.PrivilegeStatus.SHIZUKU_ERROR -> privilegeStatus.badgeLabel to Crimson
        }
        Surface(
            modifier = Modifier
                .testTag("top_privilege_pill")
                .clip(RoundedCornerShape(50))
                .clickable { onPrivilegeClick() },
            color = privColor.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, privColor.copy(alpha = 0.55f)),
            shape = RoundedCornerShape(50),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(privColor),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = privLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    color = privColor,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .testTag("top_avatar_button")
                .size(48.dp)
                .clip(CircleShape)
                .clickable { onAvatarClick() },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(MagentaAvatar, Color(0xFF9333EA)))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "R",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
fun PrivilegeDiagnosticDialog(
    privilegeStatus: com.example.shizuku.PrivilegeStatus,
    shizukuState: com.example.shizuku.ShizukuLiveState,
    rootResult: com.example.privilege.PrivilegeCheckResult?,
    shizukuResult: com.example.privilege.PrivilegeCheckResult?,
    starterGuide: String,
    onDismiss: () -> Unit,
    onProbeRoot: () -> Unit,
    onProbeShizuku: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Privilege & Engine Diagnostics") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Text(privilegeStatus.summary, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Hierarchy: 1) Root (UID 0) -> 2) Shizuku (UID 2000) -> 3) Non-Root WebView Fallback",
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanAccent,
                )
                Text(
                    "Root: ${if (rootResult?.available == true) "Verified (${rootResult.uid})" else rootResult?.errorMessage?.ifEmpty { "Not verified / unavailable" } ?: "Not probed yet"}",
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    "Shizuku: Installed=${shizukuState.installed} • Binder=${shizukuState.binderAlive} • Perm=${shizukuState.permissionGranted} • IPC=${shizukuResult?.available == true}",
                    style = MaterialTheme.typography.labelSmall,
                )
                val diagErr = shizukuState.lastError.ifEmpty {
                    shizukuResult?.errorMessage.orEmpty()
                }.ifEmpty {
                    rootResult?.errorMessage.orEmpty()
                }
                if (diagErr.isNotBlank()) {
                    Text(
                        "Diagnostic: $diagErr",
                        style = MaterialTheme.typography.labelSmall,
                        color = Amber,
                    )
                }
                Text(
                    starterGuide,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.Button(
                onClick = {
                    if (shizukuState.binderAlive && !shizukuState.permissionGranted) {
                        onRequestShizukuPermission()
                    } else {
                        onProbeRoot()
                        onProbeShizuku()
                    }
                },
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = ElectricBlue),
            ) {
                Text(
                    if (shizukuState.binderAlive && !shizukuState.permissionGranted) "Grant Shizuku" else "Re-check Engines",
                )
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
fun AutoPilotBottomBar(
    currentScreen: AppScreen,
    onSelect: (AppScreen) -> Unit,
) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        val items = listOf(
            Triple(AppScreen.HOME, "Home", Icons.Filled.Home to Icons.Outlined.Home),
            Triple(AppScreen.AUTOMATIONS, "Automations", Icons.Filled.ElectricBolt to Icons.Outlined.ElectricBolt),
            Triple(AppScreen.VPN, "VPN", Icons.Filled.Shield to Icons.Outlined.Shield),
            Triple(AppScreen.PROFILE, "Profile", Icons.Filled.Person to Icons.Outlined.Person),
        )
        items.forEach { (screen, label, icons) ->
            val selected = currentScreen == screen
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(screen) },
                modifier = Modifier.testTag("nav_${label.lowercase()}"),
                icon = {
                    Icon(
                        imageVector = if (selected) icons.first else icons.second,
                        contentDescription = label,
                    )
                },
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = ElectricBlue,
                    selectedTextColor = ElectricBlue,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    indicatorColor = ElectricBlue.copy(alpha = 0.14f),
                ),
            )
        }
    }
}

@Composable
fun StatusBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun MiniStatTile(
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, CardStroke.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = accent,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun GradientBannerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    colors: List<Color> = listOf(Emerald, Color(0xFF00A862)),
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.horizontalGradient(colors))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
        )
    }
}

@Composable
fun SectionHeader(title: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = CyanAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAction() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
fun EmptyStateBox(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = CardDark.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, CardStroke.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
