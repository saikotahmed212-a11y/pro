package com.example.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AutoPilotApp
import com.example.automation.AgentScriptBuilder
import com.example.automation.AutomationForegroundService
import com.example.automation.WebViewHardeningManager
import com.example.data.ActivityLogEntity
import com.example.data.AutomationConfig
import com.example.data.AutomationMode
import com.example.data.AutomationPreset
import com.example.data.AutomationStepItem
import com.example.data.AutomationTabState
import com.example.data.CtaBucketType
import com.example.data.HistoryEntity
import com.example.data.ProxyNodeEntity
import com.example.data.ScheduleEntity
import com.example.data.TabStatus
import com.example.data.defaultAutomationPresets
import com.example.privilege.PrivilegeCheckResult
import com.example.security.LeakAuditItem
import com.example.security.LogSanitizer
import com.example.stealth.DevicePoolFilter
import com.example.ui.theme.AppThemeMode
import com.example.vpn.AutoPilotVpnService
import com.example.vpn.LeakGuardSnapshot
import com.example.vpn.ProxyProtocol
import com.example.vpn.TunnelState
import com.example.vpn.UpstreamProxyConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AppScreen {
    HOME,
    AUTOMATIONS,
    VPN,
    PROFILE,
    MONITOR,
    TAB_DETAIL,
    HISTORY,
}

enum class MonitorFilter(val label: String) {
    ALL("All"),
    LIVE("Live"),
    QUEUED("Queued"),
    CHALLENGE("Challenge"),
    STOPPED("Stopped"),
}

enum class ProxyStrategy(val label: String) {
    ROUND_ROBIN("Round Robin"),
    FASTEST("Fastest"),
    RANDOM("Random"),
}

data class RotationLinkConfig(
    val url: String = "",
    val method: String = "POST",
    val intervalSec: Int = 185, // 3m+ Safe default
    val reconnectWaitSec: Int = 10,
    val autoRotateEnabled: Boolean = false,
    val directTrigger: Boolean = true,
    val lastStatus: String = "Not configured",
    val lastIpDiff: String = "",
)

data class ProfilePreferences(
    val ownerName: String = "Rajuyan Ahmed Saikot",
    val email: String = "saikot@example.com",
    val telegramUrl: String = "https://t.me/saikot",
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val flagSecureEnabled: Boolean = false,
    val defaultTabs: Int = 4,
    val defaultConcurrentPool: Int = 4,
    val keepAliveEnabled: Boolean = true,
    val autoResumeEnabled: Boolean = true,
)

data class AutomationSessionUiState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isClearingBarrier: Boolean = false,
    val roundNumber: Int = 1,
    val totalCtaClicks: Int = 0,
    val sessionElapsedSec: Long = 0L,
    val lastCacheClearedMb: Double = 0.0,
    val activeConfig: AutomationConfig = AutomationConfig(),
    val tabs: List<AutomationTabState> = emptyList(),
    val monitorFilter: MonitorFilter = MonitorFilter.ALL,
    val selectedTabIndex: Int = 1,
    val reloadSignal: Long = 0L,
)

class AutoPilotViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AutoPilotApp
    private val repo = app.repository
    private val vault = app.credentialVault
    private val guard = app.zeroLeakGuard
    private val generator = app.deviceGenerator

    val vpnState: StateFlow<LeakGuardSnapshot> = guard.state

    val proxies: StateFlow<List<ProxyNodeEntity>> = repo.proxies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val schedules: StateFlow<List<ScheduleEntity>> = repo.schedules
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val history: StateFlow<List<HistoryEntity>> = repo.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activityLogs: StateFlow<List<ActivityLogEntity>> = repo.activityLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _currentScreen = MutableStateFlow(AppScreen.HOME)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _showPermissionGate = MutableStateFlow(true)
    val showPermissionGate: StateFlow<Boolean> = _showPermissionGate.asStateFlow()

    private val _profilePrefs = MutableStateFlow(loadProfilePrefs())
    val profilePrefs: StateFlow<ProfilePreferences> = _profilePrefs.asStateFlow()

    private val _draftConfig = MutableStateFlow(AutomationConfig())
    val draftConfig: StateFlow<AutomationConfig> = _draftConfig.asStateFlow()

    private val _session = MutableStateFlow(AutomationSessionUiState())
    val session: StateFlow<AutomationSessionUiState> = _session.asStateFlow()

    private val _rotationConfig = MutableStateFlow(loadRotationConfig())
    val rotationConfig: StateFlow<RotationLinkConfig> = _rotationConfig.asStateFlow()

    private val _proxyStrategy = MutableStateFlow(ProxyStrategy.ROUND_ROBIN)
    val proxyStrategy: StateFlow<ProxyStrategy> = _proxyStrategy.asStateFlow()

    private val _failoverEnabled = MutableStateFlow(true)
    val failoverEnabled: StateFlow<Boolean> = _failoverEnabled.asStateFlow()

    private val _auditResults = MutableStateFlow<List<LeakAuditItem>>(emptyList())
    val auditResults: StateFlow<List<LeakAuditItem>> = _auditResults.asStateFlow()

    private val _isRunningAudit = MutableStateFlow(false)
    val isRunningAudit: StateFlow<Boolean> = _isRunningAudit.asStateFlow()

    private val _rootResult = MutableStateFlow<PrivilegeCheckResult?>(null)
    val rootResult: StateFlow<PrivilegeCheckResult?> = _rootResult.asStateFlow()

    private val _shizukuResult = MutableStateFlow<PrivilegeCheckResult?>(null)
    val shizukuResult: StateFlow<PrivilegeCheckResult?> = _shizukuResult.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _activeProxyId = MutableStateFlow<Long?>(null)
    val activeProxyId: StateFlow<Long?> = _activeProxyId.asStateFlow()

    private val _uniqueDeviceCounter = MutableStateFlow(0L)
    val uniqueDeviceCounter: StateFlow<Long> = _uniqueDeviceCounter.asStateFlow()

    val presets: List<AutomationPreset> = defaultAutomationPresets()

    private var automationTickerJob: Job? = null
    private var rotationTimerJob: Job? = null
    private var sessionStartMs: Long = 0L

    init {
        refreshPrivilegeBadge()
        startRotationCountdownLoop()
        viewModelScope.launch {
            val base = app.proxyHealthChecker.probeBaselineDirectIp()
            if (base != null) {
                LogSanitizer.registerSensitiveValue(base.ip)
                guard.updateBaseline(base.ip, base.countryCode.ifEmpty { "BD" })
            }
        }
    }

    fun navigateTo(screen: AppScreen) {
        _currentScreen.value = screen
    }

    fun openTabDetail(tabIndex: Int) {
        _session.update { it.copy(selectedTabIndex = tabIndex.coerceIn(1, maxOf(1, it.tabs.size))) }
        _currentScreen.value = AppScreen.TAB_DETAIL
    }

    fun dismissPermissionGate() {
        _showPermissionGate.value = false
    }

    fun showPermissionGateDialog() {
        _showPermissionGate.value = true
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(msg: String) {
        _toastMessage.value = LogSanitizer.sanitize(msg)
    }

    // --- Draft Automation Config ---
    fun updateDraftConfig(transform: (AutomationConfig) -> AutomationConfig) {
        _draftConfig.update(transform)
    }

    fun applyPreset(preset: AutomationPreset) {
        _draftConfig.update {
            it.copy(mode = preset.mode, steps = preset.steps)
        }
        showToast("Loaded preset: ${preset.name}")
    }

    fun addCustomStep(action: String, label: String, param: String, optional: Boolean) {
        val cleanLabel = label.trim().ifEmpty { action }
        val newStep = AutomationStepItem(
            id = UUID.randomUUID().toString(),
            action = action,
            label = cleanLabel,
            param = param.trim(),
            optional = optional,
        )
        _draftConfig.update { cfg ->
            val extra = if (action == "Click CTA" && param.isNotBlank()) {
                cfg.extraStepKeywords + param.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                cfg.extraStepKeywords
            }
            cfg.copy(steps = cfg.steps + newStep, extraStepKeywords = extra.distinct())
        }
    }

    fun moveStep(index: Int, delta: Int) {
        _draftConfig.update { cfg ->
            val target = index + delta
            if (index !in cfg.steps.indices || target !in cfg.steps.indices) return@update cfg
            val mutable = cfg.steps.toMutableList()
            val item = mutable.removeAt(index)
            mutable.add(target, item)
            cfg.copy(steps = mutable)
        }
    }

    fun deleteStep(id: String) {
        _draftConfig.update { cfg ->
            cfg.copy(steps = cfg.steps.filterNot { it.id == id })
        }
    }

    fun toggleCtaBucket(type: CtaBucketType, enabled: Boolean) {
        _draftConfig.update { cfg ->
            cfg.copy(
                ctaBuckets = cfg.ctaBuckets.map {
                    if (it.type == type) it.copy(enabled = enabled) else it
                },
            )
        }
    }

    fun addKeywordToBucket(type: CtaBucketType, keyword: String) {
        val clean = keyword.trim()
        if (clean.isEmpty()) return
        _draftConfig.update { cfg ->
            cfg.copy(
                ctaBuckets = cfg.ctaBuckets.map {
                    if (it.type == type) {
                        it.copy(
                            enabled = true,
                            customKeywords = (it.customKeywords + clean).distinct(),
                        )
                    } else {
                        it
                    }
                },
            )
        }
        showToast("Added \"$clean\" to ${type.title}")
    }

    fun removeKeywordFromBucket(type: CtaBucketType, keyword: String) {
        _draftConfig.update { cfg ->
            cfg.copy(
                ctaBuckets = cfg.ctaBuckets.map {
                    if (it.type == type) it.copy(customKeywords = it.customKeywords - keyword) else it
                },
            )
        }
    }

    // --- Automation Session Engine (1..100 Tabs, Pool 1..12, Strict Barrier Wipe) ---
    fun startAutomationSession() {
        val cfg = _draftConfig.value
        val urls = parseUrls(cfg.targetUrlsRaw)
        if (urls.isEmpty()) {
            showToast("Enter at least one valid URL (comma or newline separated).")
            return
        }
        val count = cfg.tabCount.coerceIn(1, 100)
        val snap = guard.state.value
        val tabs = (1..count).map { idx ->
            val profile = generator.nextProfile(cfg.devicePoolFilter)
            AutomationTabState(
                tabIndex = idx,
                url = urls[(idx - 1) % urls.size],
                status = if (idx <= cfg.concurrentPool.coerceIn(1, 12)) TabStatus.LIVE else TabStatus.QUEUED,
                profile = profile,
                exitIp = snap.exitIp,
                countryCode = snap.exitCountryCode,
                timezone = snap.exitTimezone.ifEmpty { "America/New_York" },
                locale = "en-US",
            )
        }
        _uniqueDeviceCounter.value = generator.totalGenerated
        sessionStartMs = System.currentTimeMillis()
        _session.value = AutomationSessionUiState(
            isRunning = true,
            isPaused = false,
            roundNumber = 1,
            activeConfig = cfg,
            tabs = tabs,
            selectedTabIndex = 1,
        )
        guard.setKillSwitch(cfg.strictKillSwitch)
        guard.setBlockHomeCountry(cfg.blockHomeCountry)
        startAutomationForegroundService("Running $count tabs", "Round 1 • Pool ${cfg.concurrentPool}")
        app.addActivityLog(
            title = "Automation Started",
            detail = "$count tabs • Pool ${cfg.concurrentPool} • Mode ${cfg.mode.label}",
            level = "INFO",
        )
        _currentScreen.value = AppScreen.MONITOR
        startAutomationTicker()
    }

    fun togglePauseSession() {
        val current = _session.value
        if (!current.isRunning) return
        val nextPaused = !current.isPaused
        _session.update { s ->
            s.copy(
                isPaused = nextPaused,
                tabs = s.tabs.map { tab ->
                    if (tab.status == TabStatus.STOPPED) tab
                    else if (nextPaused && tab.status == TabStatus.LIVE) tab.copy(status = TabStatus.PAUSED)
                    else if (!nextPaused && tab.status == TabStatus.PAUSED) tab.copy(status = TabStatus.LIVE)
                    else tab
                },
            )
        }
        app.addActivityLog(
            title = if (nextPaused) "Automation Paused" else "Automation Resumed",
            detail = "Round ${current.roundNumber}",
            level = "WARN",
        )
    }

    fun stopAutomationSession() {
        automationTickerJob?.cancel()
        automationTickerJob = null
        val current = _session.value
        val durationSec = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(1L)
        // Atomic Stop sync: flip session AND all 1..100 tabs to Stopped instantly!
        _session.update { s ->
            s.copy(
                isRunning = false,
                isPaused = false,
                isClearingBarrier = false,
                tabs = s.tabs.map { it.copy(status = TabStatus.STOPPED, lastAgentNote = "Stopped by user") },
            )
        }
        stopAutomationForegroundService()
        viewModelScope.launch {
            if (current.tabs.isNotEmpty()) {
                repo.insertHistory(
                    HistoryEntity(
                        title = "${current.activeConfig.mode.label} Run",
                        targetUrls = current.activeConfig.targetUrlsRaw.take(120),
                        mode = current.activeConfig.mode.label,
                        totalTabs = current.tabs.size,
                        roundsCompleted = current.roundNumber,
                        ctaClicksCount = current.totalCtaClicks,
                        durationSec = durationSec,
                        status = "Stopped",
                    ),
                )
            }
            if (current.activeConfig.rootFirewallKillSwitch) {
                app.rootExecutor.cleanupFirewallRules()
            }
        }
        app.addActivityLog("Automation Stopped", "All ${current.tabs.size} tabs flipped to Stopped", "WARN")
    }

    fun restartAutomationSession() {
        startAutomationSession()
    }

    fun addExtraTab() {
        _session.update { s ->
            if (s.tabs.size >= 100) {
                showToast("Maximum 100 tabs reached.")
                return@update s
            }
            val urls = parseUrls(s.activeConfig.targetUrlsRaw).ifEmpty { listOf("https://example.com") }
            val nextIdx = s.tabs.size + 1
            val snap = guard.state.value
            val newTab = AutomationTabState(
                tabIndex = nextIdx,
                url = urls[(nextIdx - 1) % urls.size],
                status = if (s.isRunning && !s.isPaused) TabStatus.LIVE else TabStatus.QUEUED,
                profile = generator.nextProfile(s.activeConfig.devicePoolFilter),
                exitIp = snap.exitIp,
                countryCode = snap.exitCountryCode,
                timezone = snap.exitTimezone.ifEmpty { "America/New_York" },
            )
            _uniqueDeviceCounter.value = generator.totalGenerated
            s.copy(tabs = s.tabs + newTab)
        }
    }

    fun setMonitorFilter(filter: MonitorFilter) {
        _session.update { it.copy(monitorFilter = filter) }
    }

    fun triggerReloadSelectedTab() {
        _session.update { it.copy(reloadSignal = it.reloadSignal + 1L) }
    }

    fun switchDeviceProfileForTab(tabIndex: Int, filter: DevicePoolFilter = _draftConfig.value.devicePoolFilter) {
        val next = generator.nextProfile(filter)
        _uniqueDeviceCounter.value = generator.totalGenerated
        _session.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.tabIndex == tabIndex) tab.copy(profile = next, lastAgentNote = "Switched to ${next.displayName}") else tab
                },
            )
        }
        showToast("Tab $tabIndex -> ${next.displayName}")
    }

    fun clearCacheForCurrentApp(onDone: (Double) -> Unit = {}) {
        viewModelScope.launch {
            val mb = WebViewHardeningManager.performDeepBarrierWipe(app)
            if (_rootResult.value?.available == true) {
                app.rootExecutor.deepCleanAppCache(app.packageName)
            }
            _session.update { it.copy(lastCacheClearedMb = mb) }
            val fmt = String.format(java.util.Locale.US, "%.2f MB", mb)
            app.addActivityLog("Deep Cache Wipe", "Cleared $fmt across WebView stores", "SUCCESS")
            showToast("Cleared $fmt")
            onDone(mb)
        }
    }

    fun reportWebViewScanResult(tabIndex: Int, rawJson: String?) {
        val res = AgentScriptBuilder.parseEvaluateJsonResult(rawJson)
        if (res.challengeDetected) {
            _session.update { s ->
                s.copy(
                    tabs = s.tabs.map {
                        if (it.tabIndex == tabIndex) {
                            it.copy(
                                status = TabStatus.CHALLENGE,
                                lastAgentNote = "Challenge — Tap to Solve (${res.challengeType})",
                            )
                        } else it
                    },
                )
            }
            app.addActivityLog("Challenge Detected (Tab $tabIndex)", "${res.challengeType} — paused safely", "WARN")
        } else if (res.clicked) {
            _session.update { s ->
                s.copy(
                    totalCtaClicks = s.totalCtaClicks + 1,
                    tabs = s.tabs.map {
                        if (it.tabIndex == tabIndex) {
                            it.copy(
                                status = TabStatus.LIVE,
                                ctaClicks = it.ctaClicks + 1,
                                lastClickedLabel = "${res.matchedBucket}: ${res.elementText}",
                                lastAgentNote = "Clicked [${res.matchedBucket}] \"${res.matchedKeyword}\"",
                            )
                        } else it
                    },
                )
            }
            app.addActivityLog(
                title = "CTA Auto-Click (Tab $tabIndex)",
                detail = "[${res.matchedBucket}] ${res.elementText.take(64)}",
                level = "CLICK",
            )
        }
    }

    fun markTabChallengeCleared(tabIndex: Int) {
        _session.update { s ->
            s.copy(
                tabs = s.tabs.map {
                    if (it.tabIndex == tabIndex) it.copy(status = TabStatus.LIVE, lastAgentNote = "Challenge cleared — resumed") else it
                },
            )
        }
    }

    private fun startAutomationTicker() {
        automationTickerJob?.cancel()
        automationTickerJob = viewModelScope.launch {
            var tick = 0
            while (isActive && _session.value.isRunning) {
                delay(1000L)
                val cur = _session.value
                if (!cur.isRunning || cur.isPaused) continue
                tick++
                val refreshAt = cur.activeConfig.refreshSeconds.coerceAtLeast(10)
                _session.update { s ->
                    s.copy(
                        sessionElapsedSec = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(0L),
                        tabs = s.tabs.map { tab ->
                            if (tab.status == TabStatus.LIVE || tab.status == TabStatus.CLICKING) {
                                tab.copy(uptimeSec = tab.uptimeSec + 1L)
                            } else tab
                        },
                    )
                }
                if (tick % refreshAt == 0 && cur.activeConfig.strictFullRoundBarrierWipe) {
                    runStrictRoundBarrierWipe()
                }
            }
        }
    }

    private suspend fun runStrictRoundBarrierWipe() {
        _session.update { s ->
            s.copy(
                isClearingBarrier = true,
                tabs = s.tabs.map {
                    if (it.status != TabStatus.STOPPED && it.status != TabStatus.CHALLENGE) {
                        it.copy(status = TabStatus.CLEARING_CACHE, lastAgentNote = "Clearing Cache (Barrier Wipe)")
                    } else it
                },
            )
        }
        val clearedMb = WebViewHardeningManager.performDeepBarrierWipe(app)
        if (_rootResult.value?.available == true) {
            app.rootExecutor.deepCleanAppCache(app.packageName)
        }
        val nextRound = _session.value.roundNumber + 1
        val poolLimit = _session.value.activeConfig.concurrentPool.coerceIn(1, 12)
        val snap = guard.state.value
        _session.update { s ->
            s.copy(
                isClearingBarrier = false,
                roundNumber = nextRound,
                lastCacheClearedMb = clearedMb,
                tabs = s.tabs.mapIndexed { idx, tab ->
                    if (tab.status == TabStatus.STOPPED || tab.status == TabStatus.CHALLENGE) tab
                    else {
                        val freshProfile = generator.nextProfile(s.activeConfig.devicePoolFilter)
                        tab.copy(
                            status = if (idx < poolLimit) TabStatus.LIVE else TabStatus.QUEUED,
                            refreshes = tab.refreshes + 1,
                            profile = freshProfile,
                            exitIp = snap.exitIp,
                            countryCode = snap.exitCountryCode,
                            lastCacheClearedMb = clearedMb,
                            lastAgentNote = "Round $nextRound • Fresh device & seed",
                        )
                    }
                },
            )
        }
        _uniqueDeviceCounter.value = generator.totalGenerated
        app.addActivityLog(
            title = "Barrier Wipe -> Round $nextRound",
            detail = String.format(java.util.Locale.US, "Cleared %.2f MB • Fresh 2026 device seeds", clearedMb),
            level = "SUCCESS",
        )
    }

    // --- Proxies (Residential/Mobile ONLY, starts empty) ---
    fun addBulkProxies(rawLines: String, defaultProtocol: ProxyProtocol, udpFlag: Boolean, rotationUrl: String) {
        val lines = rawLines.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            showToast("Paste at least one Residential/Mobile proxy.")
            return
        }
        val parsedNodes = mutableListOf<ProxyNodeEntity>()
        val encRot = if (rotationUrl.isNotBlank()) vault.encrypt(rotationUrl.trim()) else ""
        for (line in lines) {
            parseProxyLine(line, defaultProtocol, udpFlag, encRot)?.let { parsedNodes.add(it) }
        }
        if (parsedNodes.isEmpty()) {
            showToast("No valid proxy format detected (host:port or host:port:user:pass).")
            return
        }
        viewModelScope.launch {
            repo.insertProxies(parsedNodes)
            if (rotationUrl.isNotBlank()) saveRotationConfig(_rotationConfig.value.copy(url = rotationUrl.trim()))
            app.addActivityLog("Proxies Imported", "Added ${parsedNodes.size} node(s) encrypted with AES-256-GCM", "SUCCESS")
            showToast("Added ${parsedNodes.size} residential/mobile proxy node(s).")
        }
    }

    fun deleteProxy(id: Long) {
        viewModelScope.launch { repo.deleteProxy(id) }
    }

    fun clearAllProxies() {
        viewModelScope.launch {
            repo.clearAllProxies()
            disconnectVpn()
            showToast("All saved proxy nodes removed.")
        }
    }

    fun testAllProxies() {
        val list = proxies.value
        if (list.isEmpty()) {
            showToast("Add a proxy first — database starts empty.")
            return
        }
        viewModelScope.launch {
            for (node in list) {
                val cfg = nodeToUpstream(node)
                val res = app.proxyHealthChecker.testUpstreamProxy(cfg)
                if (res != null) {
                    repo.updateProxy(
                        node.copy(
                            lastExitIp = res.ip,
                            lastCountryCode = res.countryCode,
                            lastTimezone = res.timezone,
                            lastLatencyMs = res.latencyMs,
                            lastStatus = "OK ${res.latencyMs}ms",
                        ),
                    )
                } else {
                    repo.updateProxy(node.copy(lastStatus = "Failed"))
                }
            }
            showToast("Finished testing ${list.size} node(s).")
        }
    }

    fun buildVpnStartIntent(node: ProxyNodeEntity): Intent {
        _activeProxyId.value = node.id
        val decPass = vault.decrypt(node.encryptedPassword)
        return Intent(app, AutoPilotVpnService::class.java).apply {
            action = AutoPilotVpnService.ACTION_START
            putExtra(AutoPilotVpnService.EXTRA_HOST, node.host)
            putExtra(AutoPilotVpnService.EXTRA_PORT, node.port)
            putExtra(AutoPilotVpnService.EXTRA_PROTOCOL, node.protocol)
            putExtra(AutoPilotVpnService.EXTRA_USER, node.username)
            putExtra(AutoPilotVpnService.EXTRA_PASS, decPass)
            putExtra(AutoPilotVpnService.EXTRA_LABEL, node.label)
            putExtra(AutoPilotVpnService.EXTRA_UDP_SOCKS5, node.udpOverSocks5)
        }
    }

    fun launchVpnService(intent: Intent) {
        ContextCompat.startForegroundService(app, intent)
    }

    fun disconnectVpn() {
        val intent = Intent(app, AutoPilotVpnService::class.java).apply {
            action = AutoPilotVpnService.ACTION_STOP
        }
        runCatching { app.startService(intent) }
        guard.setDisconnected()
        _activeProxyId.value = null
        app.addActivityLog("VPN Disconnected", "Tunnel stopped & traffic gated", "INFO")
    }

    fun setProxyStrategy(strategy: ProxyStrategy) {
        _proxyStrategy.value = strategy
    }

    fun setFailoverEnabled(enabled: Boolean) {
        _failoverEnabled.value = enabled
    }

    fun saveRotationConfig(cfg: RotationLinkConfig) {
        _rotationConfig.value = cfg
        vault.putSecret(KEY_ROTATION_URL, cfg.url)
        val sp = app.getSharedPreferences(PREFS_APP, 0)
        sp.edit()
            .putString(KEY_ROTATION_METHOD, cfg.method)
            .putInt(KEY_ROTATION_INTERVAL, cfg.intervalSec)
            .putInt(KEY_ROTATION_WAIT, cfg.reconnectWaitSec)
            .putBoolean(KEY_ROTATION_AUTO, cfg.autoRotateEnabled)
            .putBoolean(KEY_ROTATION_DIRECT, cfg.directTrigger)
            .apply()
    }

    fun rotateIpNow() {
        val cfg = _rotationConfig.value
        if (cfg.url.isBlank()) {
            showToast("Configure a Rotation Link URL first.")
            return
        }
        viewModelScope.launch {
            val prevIp = guard.state.value.exitIp
            guard.setReconnecting("Rotating mobile proxy IP — fail-closed hold...")
            val res = app.proxyHealthChecker.triggerRotationLink(
                url = cfg.url,
                method = cfg.method,
                directTrigger = cfg.directTrigger,
                localBridgePort = app.localProxyBridge.localPort,
            )
            if (res.success) {
                delay(cfg.reconnectWaitSec.coerceIn(3, 60) * 1000L)
                val newInfo = if (app.localProxyBridge.isRunning) {
                    app.proxyHealthChecker.probeExitIpViaLocalBridge(app.localProxyBridge.localPort)
                } else null
                if (newInfo != null) {
                    guard.verifyAndCommitExitIp(newInfo.ip, newInfo.countryCode, newInfo.timezone, newInfo.isp)
                    val diff = if (prevIp.isNotEmpty()) "$prevIp -> ${newInfo.ip}" else "Exit ${newInfo.ip}"
                    _rotationConfig.update { it.copy(lastStatus = res.message, lastIpDiff = diff) }
                    app.addActivityLog("IP Rotated", diff, "SUCCESS")
                } else {
                    _rotationConfig.update { it.copy(lastStatus = "${res.message} (awaiting bridge)") }
                    if (guard.state.value.tunnelState == TunnelState.RECONNECTING) {
                        guard.tripBlock("IP rotated — reconnect proxy to verify")
                    }
                }
            } else {
                _rotationConfig.update { it.copy(lastStatus = res.message) }
                guard.tripBlock(res.message)
                app.addActivityLog("Rotation Warning", res.message, "WARN")
            }
        }
    }

    // --- 12-Point Leak Self-Test ---
    fun runLeakAudit() {
        viewModelScope.launch {
            _isRunningAudit.value = true
            val results = app.leakSelfTestRunner.runFull12PointAudit()
            _auditResults.value = results
            _isRunningAudit.value = false
            val passes = results.count { it.status == com.example.security.AuditStatus.PASS }
            app.addActivityLog("12-Point Leak Audit", "$passes/12 checks PASSED", "INFO")
        }
    }

    // --- Dual Privilege Engine ---
    fun runRootProbe() {
        viewModelScope.launch {
            val res = app.rootExecutor.verifyRoot()
            _rootResult.value = res
            refreshPrivilegeBadge()
            showToast(if (res.available) "Root UID 0 verified!" else "Root not detected on this device.")
        }
    }

    fun runShizukuProbe() {
        viewModelScope.launch {
            val res = app.shizukuManager.runVerificationProbe()
            _shizukuResult.value = res
            refreshPrivilegeBadge()
            showToast(if (res.available) "Shizuku UID 2000 verified!" else res.uid)
        }
    }

    fun requestShizukuPermission() {
        app.shizukuManager.requestPermission()
    }

    fun restoreOriginalSystemSettings() {
        viewModelScope.launch {
            val report = app.rootExecutor.restoreOriginalSystemSettings()
            showToast("Restored: $report")
            app.addActivityLog("System Settings Restored", report, "SUCCESS")
        }
    }

    private fun refreshPrivilegeBadge() {
        val label = when {
            _rootResult.value?.available == true && _shizukuResult.value?.available == true -> "Root + Shizuku"
            _rootResult.value?.available == true -> "Root (UID 0)"
            _shizukuResult.value?.available == true -> "Shizuku (UID 2000)"
            else -> "Standard"
        }
        guard.setPrivilegeModeLabel(label)
    }

    // --- Schedules & History ---
    fun addSchedule(name: String, urls: String, mode: AutomationMode, tabs: Int, pool: Int, time: String, repeat: String) {
        viewModelScope.launch {
            repo.insertSchedule(
                ScheduleEntity(
                    name = name.trim().ifEmpty { "Scheduled Task" },
                    targetUrls = urls.trim().ifEmpty { "https://example.com" },
                    mode = mode.label,
                    tabCount = tabs.coerceIn(1, 100),
                    concurrentPool = pool.coerceIn(1, 12),
                    timeLabel = time.trim().ifEmpty { "09:00" },
                    repeatRule = repeat.trim().ifEmpty { "Daily" },
                    enabled = true,
                ),
            )
            showToast("Schedule added")
        }
    }

    fun toggleSchedule(entity: ScheduleEntity, enabled: Boolean) {
        viewModelScope.launch { repo.updateSchedule(entity.copy(enabled = enabled)) }
    }

    fun deleteSchedule(id: Long) {
        viewModelScope.launch { repo.deleteSchedule(id) }
    }

    fun clearHistory() {
        viewModelScope.launch { repo.clearHistory() }
    }

    // --- Profile & Vault ---
    fun updateProfilePrefs(transform: (ProfilePreferences) -> ProfilePreferences) {
        val updated = transform(_profilePrefs.value)
        _profilePrefs.value = updated
        val sp = app.getSharedPreferences(PREFS_APP, 0)
        sp.edit()
            .putString(KEY_EMAIL, updated.email)
            .putString(KEY_TELEGRAM, updated.telegramUrl)
            .putString(KEY_THEME, updated.themeMode.name)
            .putBoolean(KEY_FLAG_SECURE, updated.flagSecureEnabled)
            .putInt(KEY_DEF_TABS, updated.defaultTabs)
            .putInt(KEY_DEF_POOL, updated.defaultConcurrentPool)
            .putBoolean(KEY_KEEP_ALIVE, updated.keepAliveEnabled)
            .putBoolean(KEY_AUTO_RESUME, updated.autoResumeEnabled)
            .apply()
    }

    fun exportVaultJson(includeSecrets: Boolean): String {
        val root = JSONObject()
        root.put("app", "AutoPilot v7.0.0")
        root.put("owner", _profilePrefs.value.ownerName)
        root.put("email", if (includeSecrets) _profilePrefs.value.email else "[REDACTED]")
        root.put("telegram", _profilePrefs.value.telegramUrl)
        val pArr = JSONArray()
        for (p in proxies.value) {
            pArr.put(
                JSONObject().apply {
                    put("label", p.label)
                    put("protocol", p.protocol)
                    put("host", p.host)
                    put("port", p.port)
                    put("username", if (includeSecrets) p.username else "")
                    put("udpOverSocks5", p.udpOverSocks5)
                },
            )
        }
        root.put("proxies", pArr)
        return root.toString(2)
    }

    fun resetLocalVault() {
        viewModelScope.launch {
            stopAutomationSession()
            disconnectVpn()
            repo.resetVault()
            vault.clearAll()
            app.clearCrashLog()
            showToast("Local Vault wiped clean (0 proxies, 0 logs).")
        }
    }

    fun getLastCrashLog(): String = app.readLastCrashLog()

    private fun startRotationCountdownLoop() {
        rotationTimerJob?.cancel()
        rotationTimerJob = viewModelScope.launch {
            var remaining = _rotationConfig.value.intervalSec.coerceAtLeast(60)
            while (isActive) {
                delay(1000L)
                val cfg = _rotationConfig.value
                if (!cfg.autoRotateEnabled || cfg.url.isBlank()) {
                    guard.setRotationCountdown(0)
                    remaining = cfg.intervalSec.coerceAtLeast(60)
                    continue
                }
                remaining--
                guard.setRotationCountdown(remaining.coerceAtLeast(0))
                if (remaining <= 0) {
                    remaining = cfg.intervalSec.coerceAtLeast(60)
                    rotateIpNow()
                }
            }
        }
    }

    private fun startAutomationForegroundService(title: String, text: String) {
        val intent = Intent(app, AutomationForegroundService::class.java).apply {
            action = AutomationForegroundService.ACTION_START
            putExtra(AutomationForegroundService.EXTRA_TITLE, title)
            putExtra(AutomationForegroundService.EXTRA_TEXT, text)
        }
        runCatching { ContextCompat.startForegroundService(app, intent) }
    }

    private fun stopAutomationForegroundService() {
        val intent = Intent(app, AutomationForegroundService::class.java).apply {
            action = AutomationForegroundService.ACTION_STOP
        }
        runCatching { app.startService(intent) }
    }

    private fun nodeToUpstream(node: ProxyNodeEntity): UpstreamProxyConfig {
        val proto = runCatching { ProxyProtocol.valueOf(node.protocol) }.getOrDefault(ProxyProtocol.SOCKS5)
        return UpstreamProxyConfig(
            id = node.id,
            label = node.label,
            protocol = proto,
            host = node.host,
            port = node.port,
            username = node.username,
            password = vault.decrypt(node.encryptedPassword),
            udpOverSocks5 = node.udpOverSocks5,
        )
    }

    private fun parseUrls(raw: String): List<String> {
        return raw.split(',', '\n', '\r')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
            .distinct()
    }

    private fun parseProxyLine(
        rawLine: String,
        defaultProtocol: ProxyProtocol,
        udpFlag: Boolean,
        encryptedRotationUrl: String,
    ): ProxyNodeEntity? {
        return runCatching {
            var line = rawLine.trim()
            var protocol = defaultProtocol
            val schemeIdx = line.indexOf("://")
            if (schemeIdx > 0) {
                val scheme = line.substring(0, schemeIdx).uppercase()
                protocol = when (scheme) {
                    "SOCKS5", "SOCKS" -> ProxyProtocol.SOCKS5
                    "HTTPS" -> ProxyProtocol.HTTPS
                    else -> ProxyProtocol.HTTP
                }
                line = line.substring(schemeIdx + 3)
            }
            var user = ""
            var pass = ""
            val hostPortPart: String
            if (line.contains('@')) {
                val creds = line.substringBefore('@')
                hostPortPart = line.substringAfter('@').substringBefore('/')
                user = creds.substringBefore(':')
                pass = creds.substringAfter(':', "")
            } else {
                val parts = line.split(':')
                if (parts.size >= 4) {
                    hostPortPart = "${parts[0]}:${parts[1]}"
                    user = parts[2]
                    pass = parts.subList(3, parts.size).joinToString(":")
                } else {
                    hostPortPart = line.substringBefore('/')
                }
            }
            val host = hostPortPart.substringBefore(':').trim()
            val port = hostPortPart.substringAfter(':', "").toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            if (pass.isNotEmpty()) LogSanitizer.registerSensitiveValue(pass)
            ProxyNodeEntity(
                label = "${protocol.name} $host:$port",
                protocol = protocol.name,
                host = host,
                port = port,
                username = user,
                encryptedPassword = if (pass.isNotEmpty()) vault.encrypt(pass) else "",
                udpOverSocks5 = udpFlag && protocol == ProxyProtocol.SOCKS5,
                encryptedRotationUrl = encryptedRotationUrl,
            )
        }.getOrNull()
    }

    private fun loadProfilePrefs(): ProfilePreferences {
        val sp = app.getSharedPreferences(PREFS_APP, 0)
        val themeName = sp.getString(KEY_THEME, AppThemeMode.DARK.name) ?: AppThemeMode.DARK.name
        return ProfilePreferences(
            email = sp.getString(KEY_EMAIL, "saikot@example.com") ?: "saikot@example.com",
            telegramUrl = sp.getString(KEY_TELEGRAM, "https://t.me/saikot") ?: "https://t.me/saikot",
            themeMode = runCatching { AppThemeMode.valueOf(themeName) }.getOrDefault(AppThemeMode.DARK),
            flagSecureEnabled = sp.getBoolean(KEY_FLAG_SECURE, false),
            defaultTabs = sp.getInt(KEY_DEF_TABS, 4).coerceIn(1, 100),
            defaultConcurrentPool = sp.getInt(KEY_DEF_POOL, 4).coerceIn(1, 12),
            keepAliveEnabled = sp.getBoolean(KEY_KEEP_ALIVE, true),
            autoResumeEnabled = sp.getBoolean(KEY_AUTO_RESUME, true),
        )
    }

    private fun loadRotationConfig(): RotationLinkConfig {
        val sp = app.getSharedPreferences(PREFS_APP, 0)
        return RotationLinkConfig(
            url = vault.getSecret(KEY_ROTATION_URL),
            method = sp.getString(KEY_ROTATION_METHOD, "POST") ?: "POST",
            intervalSec = sp.getInt(KEY_ROTATION_INTERVAL, 185),
            reconnectWaitSec = sp.getInt(KEY_ROTATION_WAIT, 10),
            autoRotateEnabled = sp.getBoolean(KEY_ROTATION_AUTO, false),
            directTrigger = sp.getBoolean(KEY_ROTATION_DIRECT, true),
        )
    }

    companion object {
        private const val PREFS_APP = "autopilot_ui_prefs"
        private const val KEY_EMAIL = "owner_email"
        private const val KEY_TELEGRAM = "owner_telegram"
        private const val KEY_THEME = "app_theme"
        private const val KEY_FLAG_SECURE = "flag_secure_opt_in"
        private const val KEY_DEF_TABS = "default_tabs"
        private const val KEY_DEF_POOL = "default_pool"
        private const val KEY_KEEP_ALIVE = "keep_alive"
        private const val KEY_AUTO_RESUME = "auto_resume"
        private const val KEY_ROTATION_URL = "rotation_url_secret"
        private const val KEY_ROTATION_METHOD = "rotation_method"
        private const val KEY_ROTATION_INTERVAL = "rotation_interval"
        private const val KEY_ROTATION_WAIT = "rotation_wait"
        private const val KEY_ROTATION_AUTO = "rotation_auto"
        private const val KEY_ROTATION_DIRECT = "rotation_direct"
    }
}
