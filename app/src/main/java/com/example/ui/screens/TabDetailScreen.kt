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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.AutoPilotApp
import com.example.automation.AgentScriptBuilder
import com.example.automation.WebViewHardeningManager
import com.example.data.AutomationMode
import com.example.data.TabCyclePhase
import com.example.data.TabStatus
import com.example.data.parseStepDurationSeconds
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
    onTabTelemetry: (Int, Long, Boolean, String?) -> Unit,
    onTabPhase: (Int, TabCyclePhase, Int, String?) -> Unit,
    onChallengeCleared: (Int) -> Unit,
    onToast: (String) -> Unit,
) {
    var fullscreen by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadStartedMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastHandledReloadSignal by remember { mutableLongStateOf(0L) }
    var lastBridgeClickAtMs by remember { mutableLongStateOf(0L) }

    val pageLoadedCountFlow = remember { MutableStateFlow(0) }
    var pageLoadedCount by remember { mutableIntStateOf(0) }
    var renderRecoveryGen by remember { mutableIntStateOf(0) }

    val selectedTab = session.tabs.firstOrNull { it.tabIndex == session.selectedTabIndex } ?: session.tabs.firstOrNull()
    val zeroLeakGuard = remember { AutoPilotApp.instance.zeroLeakGuard }
    val latestSession by rememberUpdatedState(session)
    val latestWebViewRef by rememberUpdatedState(webViewRef)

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

    suspend fun awaitWhilePaused() {
        while (latestSession.isRunning && latestSession.isPaused) {
            delay(400L)
        }
    }

    suspend fun delayPauseAware(seconds: Int, onTick: (Int) -> Unit) {
        val safeSec = seconds.coerceAtLeast(1)
        for (rem in safeSec downTo 1) {
            if (!latestSession.isRunning) return
            awaitWhilePaused()
            onTick(rem)
            delay(1000L)
        }
    }

    suspend fun evaluateJsAwait(wv: WebView, script: String, timeoutMs: Long = 6_000L): String? {
        val def = CompletableDeferred<String?>()
        withContext(Dispatchers.Main) {
            runCatching {
                wv.evaluateJavascript(script) { value ->
                    if (!def.isCompleted) def.complete(value)
                }
            }.onFailure {
                if (!def.isCompleted) def.complete(null)
            }
        }
        return withTimeoutOrNull(timeoutMs) { def.await() }
    }

    // Trigger reload safely respecting ZeroLeakGuard
    LaunchedEffect(session.reloadSignal, webViewRef) {
        if (session.reloadSignal > 0L && session.reloadSignal != lastHandledReloadSignal) {
            val wv = webViewRef ?: return@LaunchedEffect
            lastHandledReloadSignal = session.reloadSignal
            wv.settings.blockNetworkLoads = zeroLeakGuard.shouldBlockWebViewLoads()
            if (!zeroLeakGuard.shouldBlockWebViewLoads()) {
                loadStartedMs = System.currentTimeMillis()
                wv.loadUrl(selectedTab.originalUrl)
            } else {
                onToast("Reload blocked by Zero-Leak Kill Switch (connect proxy first).")
            }
        }
    }

    // Strict Sequential Coroutine State Machine per active tab cycle:
    // LOADING -> CUSTOM_JS -> SCROLLING -> SCANNING_CTA -> DWELLING -> RETURNING -> EXTRACTING -> COOLDOWN
    // Keyed by roundNumber/reloadSignal (NOT pageLoadedCount or renderRecoveryGen) so CTA clicks & renderer recovery NEVER cancel Dwell!
    LaunchedEffect(
        selectedTab.tabIndex,
        selectedTab.profile.signature,
        session.roundNumber,
        session.reloadSignal,
        session.isRunning,
    ) {
        if (!session.isRunning) return@LaunchedEffect
        var waitWebViewMs = 0L
        while (latestWebViewRef == null && latestSession.isRunning && waitWebViewMs < 5_000L) {
            delay(50L)
            waitWebViewMs += 50L
        }
        if (latestWebViewRef == null || !latestSession.isRunning) return@LaunchedEffect
        val cfg = session.activeConfig
        val tabIdx = selectedTab.tabIndex
        val originUrl = selectedTab.originalUrl

        val baselineLoads = pageLoadedCountFlow.value
        onTabPhase(tabIdx, TabCyclePhase.LOADING, 0, "Loading target URL...")
        if (baselineLoads == 0) {
            withTimeoutOrNull(25_000L) {
                pageLoadedCountFlow.first { it > 0 }
            }
        } else {
            delay(400L)
        }
        if (!latestSession.isRunning) return@LaunchedEffect

        val activeSteps = cfg.steps.filter { it.enabled }.ifEmpty {
            listOf(
                com.example.data.AutomationStepItem("fb_open", "Open URL", "Open Target URL", ""),
                com.example.data.AutomationStepItem("fb_scroll", "Scroll", "Human Eased Scroll", "${cfg.scrollSeconds}s"),
                com.example.data.AutomationStepItem("fb_cta", "Click CTA", "Scan & Click CTA Buckets", "EN + BN"),
                com.example.data.AutomationStepItem("fb_wait", "Wait", "Dwell & Auto-Return", "${cfg.dwellSeconds}s"),
                com.example.data.AutomationStepItem("fb_ext", "Extract Data", "Extract Title & CTAs", "title,links"),
            )
        }

        var ranCustomJs = false
        var hitChallenge = false

        for (step in activeSteps) {
            if (!latestSession.isRunning || hitChallenge) break
            awaitWhilePaused()

            when (step.action) {
                "Open URL" -> {
                    onTabPhase(tabIdx, TabCyclePhase.LOADING, 0, "Verified ${step.label}")
                    val target = step.param.trim()
                    if ((target.startsWith("http://") || target.startsWith("https://")) && target != currentUrl) {
                        val before = pageLoadedCountFlow.value
                        val activeWv = latestWebViewRef
                        if (activeWv != null) {
                            withContext(Dispatchers.Main) {
                                if (!zeroLeakGuard.shouldBlockWebViewLoads()) {
                                    loadStartedMs = System.currentTimeMillis()
                                    activeWv.loadUrl(target)
                                }
                            }
                            withTimeoutOrNull(20_000L) {
                                pageLoadedCountFlow.first { it > before }
                            }
                        }
                    }
                }

                "Custom JS" -> {
                    ranCustomJs = true
                    val customCode = step.param.trim().ifEmpty { cfg.customJs }
                    val res = latestWebViewRef?.let { evaluateJsAwait(it, AgentScriptBuilder.buildCustomJsScript(customCode)) }
                    onTabTelemetry(tabIdx, 0L, false, "Custom JS: ${res?.take(48) ?: "ok"}")
                    delay(600L)
                }

                "Scroll" -> {
                    if (cfg.mode == AutomationMode.MONITOR_EXTRACT || cfg.mode == AutomationMode.AUTO_CLICK) {
                        continue
                    }
                    val scrollSec = (parseStepDurationSeconds(step.param) ?: cfg.scrollSeconds).coerceIn(3, 120)
                    onTabPhase(tabIdx, TabCyclePhase.SCROLLING, scrollSec, "Scrolling ${scrollSec}s...")
                    val scriptDurMs = (scrollSec * 1000).coerceIn(1500, 60_000)
                    latestWebViewRef?.let { evaluateJsAwait(it, AgentScriptBuilder.buildHumanScrollScript(scriptDurMs)) }
                    onTabTelemetry(tabIdx, 0L, true, "Scrolling (${scrollSec}s)")
                    delayPauseAware(scrollSec) { rem ->
                        onTabPhase(tabIdx, TabCyclePhase.SCROLLING, rem, "Scrolling (${rem}s left)")
                    }
                }

                "Click CTA" -> {
                    val stepKeywords = step.param
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.equals("EN + BN", ignoreCase = true) && !it.equals("optional", ignoreCase = true) }
                    val ctaScript = AgentScriptBuilder.buildGuaranteedCtaAutoClickScript(
                        buckets = cfg.ctaBuckets,
                        extraKeywords = (cfg.extraStepKeywords + stepKeywords).distinct(),
                        checkoutSafetyGuard = cfg.checkoutSafetyGuard,
                        pauseOnCaptcha = cfg.pauseOnCaptcha,
                    )
                    onTabPhase(tabIdx, TabCyclePhase.SCANNING_CTA, 0, "Scanning CTA Buckets (EN + বাংলা)...")
                    val bridgeBefore = lastBridgeClickAtMs
                    for (attempt in 1..6) {
                        if (!latestSession.isRunning) break
                        awaitWhilePaused()
                        if (lastBridgeClickAtMs > bridgeBefore) {
                            break
                        }
                        val rawJson = latestWebViewRef?.let { evaluateJsAwait(it, ctaScript) }
                        onScanResult(tabIdx, rawJson)
                        val parsed = AgentScriptBuilder.parseEvaluateJsonResult(rawJson)
                        if (parsed.challengeDetected) {
                            hitChallenge = true
                            onTabPhase(tabIdx, TabCyclePhase.CHALLENGE, 0, "Challenge (${parsed.challengeType})")
                            break
                        }
                        if (parsed.clicked) {
                            break
                        }
                        delay(1800L)
                    }
                }

                "Wait" -> {
                    val dwellSec = (parseStepDurationSeconds(step.param) ?: cfg.dwellSeconds).coerceIn(5, 300)
                    delayPauseAware(dwellSec) { rem ->
                        onTabPhase(tabIdx, TabCyclePhase.DWELLING, rem, "Dwelling ${rem}s (${step.label})")
                    }
                    if (!latestSession.isRunning) break
                    // Auto-Return after Dwell completes if navigated away from original URL
                    val returnWv = latestWebViewRef
                    val loadedUrl = if (returnWv != null) {
                        withContext(Dispatchers.Main) { returnWv.url ?: currentUrl }
                    } else currentUrl
                    val canGoBack = if (returnWv != null) {
                        withContext(Dispatchers.Main) { returnWv.canGoBack() }
                    } else false
                    if (returnWv != null && loadedUrl.isNotEmpty() && loadedUrl != originUrl) {
                        onTabPhase(tabIdx, TabCyclePhase.RETURNING, 0, "Returning to target URL...")
                        val beforeReturn = pageLoadedCountFlow.value
                        withContext(Dispatchers.Main) {
                            if (canGoBack) {
                                returnWv.goBack()
                            } else if (!zeroLeakGuard.shouldBlockWebViewLoads()) {
                                returnWv.loadUrl(originUrl)
                            }
                        }
                        withTimeoutOrNull(8_000L) {
                            pageLoadedCountFlow.first { it > beforeReturn }
                        }
                        delay(400L)
                    }
                }

                "Extract Data" -> {
                    onTabPhase(tabIdx, TabCyclePhase.EXTRACTING, 0, "Extracting DOM & CTAs...")
                    val summary = latestWebViewRef?.let { evaluateJsAwait(it, AgentScriptBuilder.buildExtractSummaryScript()) }
                    onTabTelemetry(tabIdx, 0L, false, "Extracted: ${summary?.take(60) ?: "ok"}")
                    delay(350L)
                }
            }
        }

        if (cfg.mode == AutomationMode.CUSTOM_JS && !ranCustomJs && !hitChallenge && latestSession.isRunning) {
            val res = latestWebViewRef?.let { evaluateJsAwait(it, AgentScriptBuilder.buildCustomJsScript(cfg.customJs)) }
            onTabTelemetry(tabIdx, 0L, false, "Custom JS: ${res?.take(48) ?: "ok"}")
        }

        if (!hitChallenge && latestSession.isRunning) {
            onTabPhase(tabIdx, TabCyclePhase.COOLDOWN, 0, "Cycle complete — awaiting refresh")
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

        // Address bar + Phase / Kill Switch status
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
                val phaseBadgeText = when {
                    zeroLeakGuard.shouldBlockWebViewLoads() -> "Gated 403"
                    selectedTab.dwellRemainingSec > 0 -> "${selectedTab.cyclePhase.label} ${selectedTab.dwellRemainingSec}s"
                    else -> selectedTab.cyclePhase.label
                }
                val phaseBadgeColor = when {
                    zeroLeakGuard.shouldBlockWebViewLoads() -> Amber
                    selectedTab.cyclePhase == TabCyclePhase.DWELLING -> ElectricBlue
                    selectedTab.cyclePhase == TabCyclePhase.COOLDOWN -> Emerald
                    selectedTab.cyclePhase == TabCyclePhase.CHALLENGE -> Amber
                    else -> CyanAccent
                }
                StatusBadge(text = phaseBadgeText, color = phaseBadgeColor)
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
                    pageLoadedCount = 0
                    pageLoadedCountFlow.value = 0
                    renderRecoveryGen = 0
                    onDispose {
                        runCatching {
                            webViewRef?.stopLoading()
                            webViewRef?.destroy()
                            webViewRef = null
                        }
                    }
                }
                key(renderRecoveryGen) {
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
                                        val elapsed = (System.currentTimeMillis() - loadStartedMs).coerceAtLeast(1L)
                                        onTabTelemetry(selectedTab.tabIndex, elapsed, false, "Loaded in ${elapsed}ms")
                                        pageLoadedCount++
                                        pageLoadedCountFlow.value = pageLoadedCount
                                        CompletableDeferred<Boolean>()
                                    },
                                    onBlockedDownloadWarning = { onToast(it) },
                                    onExternalIntentBlocked = { onToast(it) },
                                    onUrlUpdated = { currentUrl = it },
                                    onCtaBridgeEvent = { payloadJson ->
                                        post {
                                            lastBridgeClickAtMs = System.currentTimeMillis()
                                            onScanResult(selectedTab.tabIndex, payloadJson)
                                        }
                                    },
                                    onRenderProcessGone = { didCrash ->
                                        post {
                                            runCatching {
                                                (parent as? ViewGroup)?.removeView(this)
                                                stopLoading()
                                                destroy()
                                            }
                                            if (webViewRef === this) {
                                                webViewRef = null
                                            }
                                            renderRecoveryGen += 1
                                            onToast(
                                                if (didCrash) {
                                                    "Tab ${selectedTab.tabIndex} renderer crashed — recovering safely"
                                                } else {
                                                    "Tab ${selectedTab.tabIndex} renderer reclaimed — recovering safely"
                                                },
                                            )
                                        }
                                    },
                                )
                                val resumeUrl = currentUrl.ifEmpty { selectedTab.url }
                                if (!zeroLeakGuard.shouldBlockWebViewLoads()) {
                                    loadStartedMs = System.currentTimeMillis()
                                    loadUrl(resumeUrl)
                                }
                                webViewRef = this
                            }
                        },
                        update = { wv ->
                            wv.settings.blockNetworkLoads = zeroLeakGuard.shouldBlockWebViewLoads()
                        },
                    )
                }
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Tab Telemetry • Tab ${selectedTab.tabIndex}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                    StatusBadge(
                        text = if (selectedTab.dwellRemainingSec > 0) "${selectedTab.cyclePhase.label} (${selectedTab.dwellRemainingSec}s)" else selectedTab.cyclePhase.label,
                        color = CyanAccent,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("Device: ${selectedTab.profile.displayName}", style = MaterialTheme.typography.labelSmall, color = CyanAccent)
                Text("IP: ${vpnState.exitIp.ifEmpty { "Gated" }} (${vpnState.exitCountryCode.ifEmpty { "--" }}) • Load: ${selectedTab.loadTimeMs}ms • Scrolls: ${selectedTab.scrolls}", style = MaterialTheme.typography.labelSmall)
                Text("CTA Clicks: ${selectedTab.ctaClicks} • Last: ${selectedTab.lastClickedLabel.ifEmpty { "None yet" }}", style = MaterialTheme.typography.labelSmall, color = Emerald)
                Text("Note: ${selectedTab.lastAgentNote}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
