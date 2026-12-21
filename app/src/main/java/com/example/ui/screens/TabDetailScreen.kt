package com.example.ui.screens

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.AutoPilotApp
import com.example.automation.AgentScriptBuilder
import com.example.automation.WebViewHardeningManager
import com.example.data.TabStatus
import com.example.stealth.StealthConfig
import com.example.ui.AutomationSessionUiState
import com.example.ui.components.AutoPilotCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.Emerald
import com.example.vpn.LeakGuardSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TabDetailScreen(
    session: AutomationSessionUiState,
    vpnState: LeakGuardSnapshot,
    onBack: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onReload: () -> Unit,
    onSwitchDevice: (Int) -> Unit,
    onClearCache: () -> Unit,
    onScanResult: (Int, String?) -> Unit,
    onChallengeCleared: (Int) -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    var fullscreen by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoadedSignal by remember { mutableStateOf(0) }
    val selectedTab = session.tabs.firstOrNull { it.tabIndex == session.selectedTabIndex } ?: session.tabs.firstOrNull()
    val zeroLeakGuard = remember { AutoPilotApp.instance.zeroLeakGuard }

    if (selectedTab == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No tabs active")
                Spacer(Modifier.height(8.dp))
                Button(onClick = onBack) { Text("Back") }
            }
        }
        return
    }

    // Trigger reload safely respecting ZeroLeakGuard
    LaunchedEffect(session.reloadSignal) {
        if (session.reloadSignal > 0L) {
            val wv = webViewRef ?: return@LaunchedEffect
            wv.settings.blockNetworkLoads = zeroLeakGuard.shouldBlockWebViewLoads()
            if (!zeroLeakGuard.shouldBlockWebViewLoads()) {
                wv.reload()
            } else {
                onToast("Reload blocked by Zero-Leak Kill Switch (connect proxy first).")
            }
        }
    }

    // Guaranteed CTA Bucket Auto-Click loop after page load + periodic MutationObserver rescan
    LaunchedEffect(selectedTab.tabIndex, pageLoadedSignal, session.isPaused, session.isRunning) {
        if (!session.isRunning || session.isPaused) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        val cfg = session.activeConfig
        if (pageLoadedSignal <= 0) return@LaunchedEffect
        val scrollScript = AgentScriptBuilder.buildHumanScrollScript((cfg.scrollSeconds * 400).coerceIn(1200, 6000))
        wv.evaluateJavascript(scrollScript, null)
        delay(1200L)
        val ctaScript = AgentScriptBuilder.buildGuaranteedCtaAutoClickScript(
            buckets = cfg.ctaBuckets,
            extraKeywords = cfg.extraStepKeywords,
            checkoutSafetyGuard = cfg.checkoutSafetyGuard,
            pauseOnCaptcha = cfg.pauseOnCaptcha,
        )
        // Scan up to 3 times to catch SPA / Shadow DOM hydrated buttons
        repeat(3) {
            wv.evaluateJavascript(ctaScript) { rawJson ->
                onScanResult(selectedTab.tabIndex, rawJson)
            }
            delay(2500L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
                webViewRef = null
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Top Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("tab_detail_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            IconButton(onClick = { webViewRef?.goBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "WebView Back", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = { webViewRef?.goForward() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "WebView Forward", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onReload, modifier = Modifier.testTag("tab_detail_reload_btn")) {
                Icon(Icons.Filled.Refresh, contentDescription = "Reload page")
            }
            IconButton(onClick = { onSwitchDevice(selectedTab.tabIndex) }) {
                Icon(Icons.Filled.PhoneAndroid, contentDescription = "Switch device profile", tint = CyanAccent)
            }
            IconButton(onClick = onClearCache) {
                Icon(Icons.Filled.CleaningServices, contentDescription = "Clear cache", tint = Amber)
            }
            IconButton(onClick = { fullscreen = !fullscreen }) {
                Icon(
                    if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = "Toggle fullscreen",
                )
            }
        }

        // Tab pills 1..100
        if (!fullscreen) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                session.tabs.forEach { tab ->
                    FilterChip(
                        selected = tab.tabIndex == selectedTab.tabIndex,
                        onClick = { onSelectTab(tab.tabIndex) },
                        label = { Text("T${tab.tabIndex}") },
                    )
                }
            }
        }

        // Address bar + Kill Switch status
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = "Lock",
                    tint = if (zeroLeakGuard.shouldBlockWebViewLoads()) Crimson else Emerald,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = currentUrl.ifEmpty { selectedTab.url },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                StatusBadge(
                    text = if (zeroLeakGuard.shouldBlockWebViewLoads()) "Gated 403" else "Tunneled",
                    color = if (zeroLeakGuard.shouldBlockWebViewLoads()) Amber else Emerald,
                )
            }
        }

        // Challenge Banner if Turnstile / reCAPTCHA / hCaptcha detected
        if (selectedTab.status == TabStatus.CHALLENGE) {
            Surface(
                color = Amber.copy(alpha = 0.2f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = Amber)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Challenge — Tap to Solve manually",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = Amber,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { onChallengeCleared(selectedTab.tabIndex) },
                        colors = ButtonDefaults.buttonColors(containerColor = Amber),
                    ) { Text("Resume") }
                }
            }
        }

        // Hardened WebView container
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            key(selectedTab.tabIndex, selectedTab.profile.signature) {
                DisposableEffect(selectedTab.tabIndex, selectedTab.profile.signature) {
                    currentUrl = selectedTab.url
                    pageLoadedSignal = 0
                    onDispose {
                        runCatching {
                            webViewRef?.stopLoading()
                            webViewRef?.destroy()
                            webViewRef = null
                        }
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            val stealthCfg = StealthConfig(
                                profile = selectedTab.profile,
                                timezoneId = vpnState.exitTimezone.ifEmpty { selectedTab.timezone },
                                locale = selectedTab.locale,
                                canvasAudioNoiseEnabled = session.activeConfig.canvasAudioNoiseEnabled,
                                blockWidevineDrm = session.activeConfig.blockWidevineDrm,
                                keepPageVisible = session.activeConfig.keepPageVisible,
                            )
                            WebViewHardeningManager.configureHardenedWebView(
                                webView = this,
                                stealthConfig = stealthCfg,
                                zeroLeakGuard = zeroLeakGuard,
                                mixedContentBlock = session.activeConfig.mixedContentBlock,
                                onPageFinishedDeferred = {
                                    pageLoadedSignal++
                                    CompletableDeferred<Boolean>()
                                },
                                onBlockedDownloadWarning = { onToast(it) },
                                onExternalIntentBlocked = { onToast(it) },
                                onUrlUpdated = { currentUrl = it },
                            )
                            if (!zeroLeakGuard.shouldBlockWebViewLoads()) {
                                loadUrl(selectedTab.url)
                            }
                            webViewRef = this
                        }
                    },
                    update = { wv ->
                        wv.settings.blockNetworkLoads = zeroLeakGuard.shouldBlockWebViewLoads()
                    },
                )
            }

            // Honest fail-closed overlay when Kill Switch is blocking direct loads
            if (zeroLeakGuard.shouldBlockWebViewLoads()) {
                Surface(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = Amber, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("Kill Switch Engaged (Fail-Closed)", style = MaterialTheme.typography.titleMedium, color = Amber)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "WebView loads are locked with HTTP 403 until a Residential/Mobile proxy passes Exit IP verification in the VPN tab.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Active Profile: ${selectedTab.profile.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanAccent,
                        )
                    }
                }
            }
        }

        // Bottom Tab Telemetry Card
        if (!fullscreen) {
            AutoPilotCard(modifier = Modifier.padding(12.dp)) {
                Text("Tab Telemetry • Tab ${selectedTab.tabIndex}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(6.dp))
                Text("Device: ${selectedTab.profile.displayName}", style = MaterialTheme.typography.labelSmall, color = CyanAccent)
                Text("IP: ${vpnState.exitIp.ifEmpty { "Gated" }} (${vpnState.exitCountryCode.ifEmpty { "--" }}) • TZ: ${vpnState.exitTimezone.ifEmpty { selectedTab.timezone }}", style = MaterialTheme.typography.labelSmall)
                Text("CTA Clicks: ${selectedTab.ctaClicks} • Last: ${selectedTab.lastClickedLabel.ifEmpty { "None yet" }}", style = MaterialTheme.typography.labelSmall, color = Emerald)
                Text("Note: ${selectedTab.lastAgentNote}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
