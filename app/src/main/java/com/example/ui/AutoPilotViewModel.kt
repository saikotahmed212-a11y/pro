package com.example.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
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
import com.example.data.CtaBucketConfig
import com.example.data.CtaBucketType
import com.example.data.HistoryEntity
import com.example.data.ProxyNodeEntity
import com.example.data.ScheduleEntity
import com.example.data.TabCyclePhase
import com.example.data.TabStatus
import com.example.data.defaultAutomationPresets
import com.example.data.normalizeKeywordDisplay
import com.example.data.normalizeKeywordKey
import com.example.data.parseStepDurationSeconds
import com.example.privilege.PrivilegeCheckResult
import com.example.security.LeakAuditItem
import com.example.security.LogSanitizer
import com.example.shizuku.PrivilegeStatus
import com.example.shizuku.ShizukuLiveState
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    val intervalSec: Int = 185,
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

    private val _draftConfig = MutableStateFlow(loadDraftConfig())
    val draftConfig: StateFlow<AutomationConfig> = _draftConfig.asStateFlow()

    private val _session = MutableStateFlow(AutomationSessionUiState(activeConfig = _draftConfig.value))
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

    val shizukuState: StateFlow<ShizukuLiveState> = app.shizukuManager.liveState

    val privilegeStatus: StateFlow<PrivilegeStatus> = combine(
        _rootResult,
        app.shizukuManager.liveState,
        _shizukuResult,
    ) { root, shizuku, shizukuProbe ->
        computePrivilegeStatus(root, shizuku, shizukuProbe)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        computePrivilegeStatus(_rootResult.value, app.shizukuManager.liveState.value, _shizukuResult.value),
    )

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _activeProxyId = MutableStateFlow<Long?>(null)
    val activeProxyId: StateFlow<Long?> = _activeProxyId.asStateFlow()

    private val _uniqueDeviceCounter = MutableStateFlow(0L)
    val uniqueDeviceCounter: StateFlow<Long> = _uniqueDeviceCounter.asStateFlow()

    val presets: List<AutomationPreset> = defaultAutomationPresets()

    private var automationTickerJob: Job? = null
    private var poolActivationJob: Job? = null
    private var rotationTimerJob: Job? = null
    private var sessionStartMs: Long = 0L
    private val lastClickDedupByTab = mutableMapOf<Int, Pair<String, Long>>()

    init {
        app.shizukuManager.registerListeners()
        runStartupPrivilegeProbe()
        startRotationCountdownLoop()
        viewModelScope.launch {
            val base = app.proxyHealthChecker.probeBaselineDirectIp()
            if (base != null) {
                LogSanitizer.registerSensitiveValue(base.ip)
                guard.updateBaseline(base.ip, base.countryCode.ifEmpty { "BD" })
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        app.shizukuManager.unregisterListeners()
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

    fun getShizukuStarterGuide(): String = app.shizukuManager.getStarterGuide()

    // --- Draft Automation Config with Two-Way Sync & Persistence ---
    fun updateDraftConfig(transform: (AutomationConfig) -> AutomationConfig) {
        var updatedCfg: AutomationConfig? = null
        _draftConfig.update { prev ->
            val rawNext = transform(prev)
            val synced = syncTimingTwoWay(prev, rawNext)
            updatedCfg = synced
            synced
        }
        updatedCfg?.let { saveDraftConfig(it) }
    }

    fun syncRefreshFloorNow() {
        updateDraftConfig { cfg ->
            val floor = cfg.estimateCycleSeconds().coerceIn(10, 420)
            cfg.copy(refreshSeconds = floor)
        }
        showToast("Refresh Interval synced to cycle time (${_draftConfig.value.refreshSeconds}s)")
    }

    fun applyPreset(preset: AutomationPreset) {
        updateDraftConfig { cfg ->
            val scrollFromPreset = preset.steps.firstOrNull { it.action == "Scroll" }
                ?.let { parseStepDurationSeconds(it.param) } ?: cfg.scrollSeconds
            val dwellFromPreset = preset.steps.firstOrNull { it.action == "Wait" }
                ?.let { parseStepDurationSeconds(it.param) } ?: cfg.dwellSeconds
            val next = cfg.copy(
                mode = preset.mode,
                steps = preset.steps,
                scrollSeconds = scrollFromPreset.coerceIn(3, 60),
                dwellSeconds = dwellFromPreset.coerceIn(5, 300),
            )
            if (next.autoSyncRefreshFloor) {
                next.copy(refreshSeconds = maxOf(next.refreshSeconds, next.estimateCycleSeconds()).coerceIn(10, 420))
            } else next
        }
        showToast("Loaded preset: ${preset.name}")
    }

    fun addCustomStep(action: String, label: String, param: String, optional: Boolean) {
        val cleanLabel = label.trim().ifEmpty { action }
        val cleanParam = param.trim()
        val newStep = AutomationStepItem(
            id = UUID.randomUUID().toString(),
            action = action,
            label = cleanLabel,
            param = cleanParam,
            optional = optional,
            enabled = true,
        )
        updateDraftConfig { cfg ->
            val extra = if (action == "Click CTA" && cleanParam.isNotEmpty()) {
                (cfg.extraStepKeywords + cleanParam.split(",").map { normalizeKeywordDisplay(it) })
                    .filter { it.isNotEmpty() }
                    .distinctBy { normalizeKeywordKey(it) }
            } else {
                cfg.extraStepKeywords
            }
            var updated = cfg.copy(steps = cfg.steps + newStep, extraStepKeywords = extra)
            val parsedDur = parseStepDurationSeconds(cleanParam)
            if (action == "Scroll" && parsedDur != null) {
                updated = updated.copy(scrollSeconds = parsedDur.coerceIn(3, 60))
            } else if (action == "Wait" && parsedDur != null) {
                updated = updated.copy(dwellSeconds = parsedDur.coerceIn(5, 300))
            }
            updated
        }
        showToast("Added step: $cleanLabel")
    }

    fun updateStep(updatedStep: AutomationStepItem) {
        updateDraftConfig { cfg ->
            val cleanStep = updatedStep.copy(
                label = updatedStep.label.trim().ifEmpty { updatedStep.action },
                param = updatedStep.param.trim(),
            )
            val updatedSteps = cfg.steps.map { if (it.id == cleanStep.id) cleanStep else it }
            var next = cfg.copy(steps = updatedSteps)
            val parsedDur = parseStepDurationSeconds(cleanStep.param)
            if (cleanStep.action == "Scroll" && parsedDur != null) {
                next = next.copy(scrollSeconds = parsedDur.coerceIn(3, 60))
            } else if (cleanStep.action == "Wait" && parsedDur != null) {
                next = next.copy(dwellSeconds = parsedDur.coerceIn(5, 300))
            }
            if (cleanStep.action == "Click CTA" && cleanStep.param.isNotBlank()) {
                val parsedKws = cleanStep.param.split(",")
                    .map { normalizeKeywordDisplay(it) }
                    .filter { it.isNotEmpty() && !it.equals("EN + BN", ignoreCase = true) && !it.equals("optional", ignoreCase = true) }
                if (parsedKws.isNotEmpty()) {
                    next = next.copy(
                        extraStepKeywords = (next.extraStepKeywords + parsedKws).distinctBy { normalizeKeywordKey(it) },
                    )
                }
            }
            next
        }
        showToast("Updated step: ${updatedStep.label.trim().ifEmpty { updatedStep.action }}")
    }

    fun moveStep(index: Int, delta: Int) {
        updateDraftConfig { cfg ->
            val target = index + delta
            if (index !in cfg.steps.indices || target !in cfg.steps.indices) return@updateDraftConfig cfg
            val mutable = cfg.steps.toMutableList()
            val item = mutable.removeAt(index)
            mutable.add(target, item)
            cfg.copy(steps = mutable)
        }
    }

    fun deleteStep(id: String) {
        updateDraftConfig { cfg ->
            cfg.copy(steps = cfg.steps.filterNot { it.id == id })
        }
    }

    fun toggleCtaBucket(type: CtaBucketType, enabled: Boolean) {
        updateDraftConfig { cfg ->
            cfg.copy(
                ctaBuckets = cfg.ctaBuckets.map {
                    if (it.type == type) it.copy(enabled = enabled) else it
                },
            )
        }
    }

    fun addKeywordToBucket(type: CtaBucketType, keyword: String): Boolean {
        val clean = normalizeKeywordDisplay(keyword)
        if (clean.isEmpty()) {
            showToast("Enter a button phrase first.")
            return false
        }
        val key = normalizeKeywordKey(clean)
        val bucket = _draftConfig.value.ctaBuckets.firstOrNull { it.type == type }
        val existingKeys = bucket?.let { b ->
            (b.type.defaultKeywords + b.customKeywords).map { normalizeKeywordKey(it) }.toSet()
        } ?: emptySet()
        if (key in existingKeys) {
            showToast("\"$clean\" already exists in ${type.title}")
            return false
        }
        updateDraftConfig { cfg ->
            cfg.copy(
                ctaBuckets = cfg.ctaBuckets.map { b ->
                    if (b.type == type) {
                        b.copy(
                            enabled = true,
                            customKeywords = b.customKeywords + clean,
                        )
                    } else b
                },
            )
        }
        showToast("Added \"$clean\" to ${type.title}")
        return true
    }

    fun removeKeywordFromBucket(type: CtaBucketType, keyword: String) {
        val removeKey = normalizeKeywordKey(keyword)
        updateDraftConfig { cfg ->
            cfg.copy(
                ctaBuckets = cfg.ctaBuckets.map { b ->
                    if (b.type == type) {
                        b.copy(customKeywords = b.customKeywords.filterNot { normalizeKeywordKey(it) == removeKey })
                    } else b
                },
            )
        }
    }

    private fun syncTimingTwoWay(prev: AutomationConfig, next: AutomationConfig): AutomationConfig {
        var result = next
        if (next.concurrentPool != prev.concurrentPool) {
            val pool = next.concurrentPool.coerceIn(1, 100)
            val bumpedTabs = maxOf(result.tabCount, pool).coerceIn(1, 100)
            result = result.copy(concurrentPool = pool, tabCount = bumpedTabs)
        } else if (next.tabCount != prev.tabCount) {
            val tabs = next.tabCount.coerceIn(1, 100)
            val loweredPool = minOf(result.concurrentPool, tabs).coerceIn(1, 100)
            result = result.copy(tabCount = tabs, concurrentPool = loweredPool)
        } else {
            val tabs = result.tabCount.coerceIn(1, 100)
            val pool = result.concurrentPool.coerceIn(1, tabs)
            result = result.copy(tabCount = tabs, concurrentPool = pool)
        }
        if (next.scrollSeconds != prev.scrollSeconds) {
            val s = next.scrollSeconds.coerceIn(3, 60)
            result = result.copy(
                scrollSeconds = s,
                steps = result.steps.map { step ->
                    if (step.action == "Scroll") step.copy(param = "${s}s") else step
                },
            )
        }
        if (next.dwellSeconds != prev.dwellSeconds) {
            val d = next.dwellSeconds.coerceIn(5, 300)
            result = result.copy(
                dwellSeconds = d,
                steps = result.steps.map { step ->
                    if (step.action == "Wait") step.copy(param = "${d}s") else step
                },
            )
        }
        if (result.autoSyncRefreshFloor) {
            val minFloor = result.estimateCycleSeconds().coerceIn(10, 420)
            if (result.refreshSeconds < minFloor) {
                result = result.copy(refreshSeconds = minFloor)
            }
        }
        return result
    }

    // --- Automation Session Engine (1..100 Tabs, Pool 1..100, Staggered Slots, Sequential Guard) ---
    fun startAutomationSession() {
        val cfg = _draftConfig.value
        saveDraftConfig(cfg)
        val urls = parseUrls(cfg.targetUrlsRaw)
        if (urls.isEmpty()) {
            showToast("Enter at least one valid URL (comma or newline separated).")
            return
        }
        val count = cfg.tabCount.coerceIn(1, 100)
        val poolLimit = cfg.concurrentPool.coerceIn(1, 100).coerceAtMost(count)
        val initialLiveLimit = minOf(poolLimit, 4)
        val snap = guard.state.value
        val tabs = (1..count).map { idx ->
            val profile = generator.nextProfile(cfg.devicePoolFilter)
            val targetUrl = urls[(idx - 1) % urls.size]
            val isLive = idx <= initialLiveLimit
            AutomationTabState(
                tabIndex = idx,
                url = targetUrl,
                originalUrl = targetUrl,
                status = if (isLive) TabStatus.LIVE else TabStatus.QUEUED,
                cyclePhase = if (isLive) TabCyclePhase.LOADING else TabCyclePhase.IDLE,
                profile = profile,
                exitIp = snap.exitIp,
                countryCode = snap.exitCountryCode,
                timezone = snap.exitTimezone.ifEmpty { "America/New_York" },
                locale = "en-US",
                lastAgentNote = if (!isLive && idx <= poolLimit) "Staggering pool startup..." else "",
            )
        }
        lastClickDedupByTab.clear()
        _uniqueDeviceCounter.value = generator.totalGenerated
        sessionStartMs = System.currentTimeMillis()
        _session.value = AutomationSessionUiState(
            isRunning = true,
            isPaused = false,
            roundNumber = 1,
            activeConfig = cfg.copy(tabCount = count, concurrentPool = poolLimit),
            tabs = tabs,
            selectedTabIndex = 1,
        )
        guard.setKillSwitch(cfg.strictKillSwitch)
        guard.setBlockHomeCountry(cfg.blockHomeCountry)
        startAutomationForegroundService("Running $count tabs", "Round 1 • Pool $poolLimit")
        app.addActivityLog(
            title = "Automation Started",
            detail = "$count tabs • Pool $poolLimit • Dwell ${cfg.effectiveDwellSeconds()}s • Mode ${cfg.mode.label}",
            level = "INFO",
        )
        _currentScreen.value = AppScreen.MONITOR
        viewModelScope.launch {
            if (cfg.rootSystemTzSync) {
                val rootOk = _rootResult.value?.available == true || app.rootExecutor.verifyRoot().also { _rootResult.value = it }.available
                if (rootOk) {
                    val tz = snap.exitTimezone.ifEmpty { "America/New_York" }
                    val applied = app.rootExecutor.applySystemTimezone(tz)
                    if (applied) app.addActivityLog("Root TZ Sync", "System timezone set to $tz", "INFO")
                }
            }
            if (cfg.rootFirewallKillSwitch) {
                val activeNode = proxies.value.firstOrNull { it.id == _activeProxyId.value }
                if (activeNode != null) {
                    val rootOk = _rootResult.value?.available == true || app.rootExecutor.verifyRoot().also { _rootResult.value = it }.available
                    if (rootOk) {
                        val applied = app.rootExecutor.applyFirewallKillSwitch(activeNode.host, activeNode.port)
                        if (applied) app.addActivityLog("Root Firewall Active", "UID locked to ${activeNode.host}:${activeNode.port}", "SUCCESS")
                    }
                }
            }
        }
        startAutomationTicker()
        scheduleStaggeredPoolActivation(poolLimit, "Startup")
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

    fun stopAutomationSession(completedNaturally: Boolean = false) {
        automationTickerJob?.cancel()
        automationTickerJob = null
        poolActivationJob?.cancel()
        poolActivationJob = null
        val current = _session.value
        val durationSec = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(1L)
        val endLabel = if (completedNaturally) "Completed" else "Stopped"
        _session.update { s ->
            s.copy(
                isRunning = false,
                isPaused = false,
                isClearingBarrier = false,
                tabs = s.tabs.map {
                    it.copy(
                        status = TabStatus.STOPPED,
                        cyclePhase = TabCyclePhase.STOPPED,
                        dwellRemainingSec = 0,
                        lastAgentNote = "$endLabel cleanly",
                    )
                },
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
                        status = endLabel,
                    ),
                )
            }
            if (current.activeConfig.rootSystemTzSync || current.activeConfig.rootFirewallKillSwitch) {
                app.rootExecutor.restoreOriginalSystemSettings()
            }
        }
        app.addActivityLog("Automation $endLabel", "All ${current.tabs.size} tabs flipped to Stopped", if (completedNaturally) "SUCCESS" else "WARN")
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
            val targetUrl = urls[(nextIdx - 1) % urls.size]
            val newTab = AutomationTabState(
                tabIndex = nextIdx,
                url = targetUrl,
                originalUrl = targetUrl,
                status = if (s.isRunning && !s.isPaused) TabStatus.LIVE else TabStatus.QUEUED,
                cyclePhase = if (s.isRunning && !s.isPaused) TabCyclePhase.LOADING else TabCyclePhase.IDLE,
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

    fun reportTabPhase(
        tabIndex: Int,
        phase: TabCyclePhase,
        dwellRemainingSec: Int = 0,
        note: String? = null,
    ) {
        _session.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.tabIndex == tabIndex) {
                        val nextStatus = when (phase) {
                            TabCyclePhase.CHALLENGE -> TabStatus.CHALLENGE
                            TabCyclePhase.STOPPED -> TabStatus.STOPPED
                            TabCyclePhase.LOADING -> TabStatus.LOADING
                            else -> if (tab.status == TabStatus.PAUSED || tab.status == TabStatus.STOPPED) tab.status else TabStatus.LIVE
                        }
                        tab.copy(
                            status = nextStatus,
                            cyclePhase = phase,
                            dwellRemainingSec = dwellRemainingSec.coerceAtLeast(0),
                            lastAgentNote = note ?: tab.lastAgentNote,
                        )
                    } else tab
                },
            )
        }
    }

    fun reportTabTelemetry(tabIndex: Int, loadTimeMs: Long = 0L, scrolled: Boolean = false, note: String? = null) {
        _session.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.tabIndex == tabIndex) {
                        tab.copy(
                            loadTimeMs = if (loadTimeMs > 0L) loadTimeMs else tab.loadTimeMs,
                            scrolls = if (scrolled) tab.scrolls + 1 else tab.scrolls,
                            lastAgentNote = note ?: tab.lastAgentNote,
                        )
                    } else tab
                },
            )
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
                                cyclePhase = TabCyclePhase.CHALLENGE,
                                dwellRemainingSec = 0,
                                lastAgentNote = "Challenge — Tap to Solve (${res.challengeType})",
                            )
                        } else it
                    },
                )
            }
            app.addActivityLog("Challenge Detected (Tab $tabIndex)", "${res.challengeType} — paused safely", "WARN")
        } else if (res.clicked) {
            val nowMs = System.currentTimeMillis()
            val dedupKey = "${res.matchedBucket}|${res.elementText.take(64)}"
            val prev = lastClickDedupByTab[tabIndex]
            if (prev != null && prev.first == dedupKey && nowMs - prev.second < 2500L) {
                return
            }
            lastClickDedupByTab[tabIndex] = dedupKey to nowMs
            _session.update { s ->
                s.copy(
                    totalCtaClicks = s.totalCtaClicks + 1,
                    tabs = s.tabs.map {
                        if (it.tabIndex == tabIndex) {
                            it.copy(
                                status = TabStatus.CLICKING,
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
                    if (it.tabIndex == tabIndex) {
                        it.copy(
                            status = TabStatus.LIVE,
                            cyclePhase = TabCyclePhase.IDLE,
                            lastAgentNote = "Challenge cleared — resumed",
                        )
                    } else it
                },
            )
        }
    }

    private fun startAutomationTicker() {
        automationTickerJob?.cancel()
        automationTickerJob = viewModelScope.launch {
            var roundElapsedSec = 0
            while (isActive && _session.value.isRunning) {
                delay(1000L)
                val cur = _session.value
                if (!cur.isRunning || cur.isPaused) continue
                roundElapsedSec++
                val elapsedSec = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(0L)
                val timeLimitMin = cur.activeConfig.timeLimitMinutes
                if (timeLimitMin > 0 && elapsedSec >= timeLimitMin * 60L) {
                    app.addActivityLog("Time Limit Reached", "Completed $timeLimitMin min run", "SUCCESS")
                    stopAutomationSession(completedNaturally = true)
                    break
                }

                // Low-memory protection check every 10s
                if (roundElapsedSec % 10 == 0 && cur.activeConfig.lowMemoryPause && isDeviceLowMemory()) {
                    togglePauseSession()
                    app.addActivityLog("Low-Memory Guard", "Auto-paused session to preserve WebView pool stability", "WARN")
                    showToast("Paused safely due to low system memory.")
                    continue
                }

                _session.update { s ->
                    s.copy(
                        sessionElapsedSec = elapsedSec,
                        tabs = s.tabs.map { tab ->
                            if (tab.status == TabStatus.LIVE || tab.status == TabStatus.CLICKING || tab.status == TabStatus.LOADING) {
                                val nextStatus = if (tab.status == TabStatus.CLICKING && roundElapsedSec % 3 == 0) TabStatus.LIVE else tab.status
                                tab.copy(uptimeSec = tab.uptimeSec + 1L, status = nextStatus)
                            } else tab
                        },
                    )
                }

                val refreshAt = cur.activeConfig.refreshSeconds.coerceAtLeast(10)
                val safetyCeilingSec = maxOf(refreshAt, cur.activeConfig.estimateCycleSeconds() + 30)
                val activeMidStepPhases = setOf(
                    TabCyclePhase.LOADING,
                    TabCyclePhase.SCROLLING,
                    TabCyclePhase.SCANNING_CTA,
                    TabCyclePhase.DWELLING,
                    TabCyclePhase.RETURNING,
                    TabCyclePhase.EXTRACTING,
                )
                val focusedTabBusy = cur.tabs.any {
                    it.tabIndex == cur.selectedTabIndex &&
                        it.status != TabStatus.STOPPED &&
                        it.status != TabStatus.CHALLENGE &&
                        it.cyclePhase in activeMidStepPhases
                }

                // Strictly avoid interrupting any running step pipeline until it hits COOLDOWN/IDLE or explicit safety timeout!
                if (roundElapsedSec >= refreshAt && (!focusedTabBusy || roundElapsedSec >= safetyCeilingSec)) {
                    roundElapsedSec = 0
                    if (cur.activeConfig.strictFullRoundBarrierWipe) {
                        runStrictRoundBarrierWipe()
                    } else {
                        _session.update { it.copy(reloadSignal = it.reloadSignal + 1L) }
                    }
                }
            }
        }
    }

    private fun isDeviceLowMemory(): Boolean {
        return runCatching {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.lowMemory
        }.getOrDefault(false)
    }

    private suspend fun runStrictRoundBarrierWipe() {
        val cur = _session.value
        val roundsLimit = cur.activeConfig.roundsLimit
        if (roundsLimit > 0 && cur.roundNumber >= roundsLimit) {
            app.addActivityLog("Rounds Limit Reached", "Completed $roundsLimit round(s)", "SUCCESS")
            stopAutomationSession(completedNaturally = true)
            return
        }
        _session.update { s ->
            s.copy(
                isClearingBarrier = true,
                tabs = s.tabs.map {
                    if (it.status != TabStatus.STOPPED && it.status != TabStatus.CHALLENGE) {
                        it.copy(status = TabStatus.CLEARING_CACHE, dwellRemainingSec = 0, lastAgentNote = "Clearing Cache (Barrier Wipe)")
                    } else it
                },
            )
        }
        val clearedMb = WebViewHardeningManager.performDeepBarrierWipe(app)
        if (_rootResult.value?.available == true) {
            app.rootExecutor.deepCleanAppCache(app.packageName)
        }
        if (cur.activeConfig.autoRotateOnRound && _rotationConfig.value.url.isNotBlank()) {
            rotateIpNow()
        }
        val nextRound = _session.value.roundNumber + 1
        val poolLimit = _session.value.activeConfig.concurrentPool
            .coerceIn(1, 100)
            .coerceAtMost(_session.value.tabs.size.coerceAtLeast(1))
        val initialLiveLimit = minOf(poolLimit, 4)
        val snap = guard.state.value
        _session.update { s ->
            s.copy(
                isClearingBarrier = false,
                roundNumber = nextRound,
                lastCacheClearedMb = clearedMb,
                reloadSignal = s.reloadSignal + 1L,
                tabs = s.tabs.mapIndexed { idx, tab ->
                    if (tab.status == TabStatus.STOPPED || tab.status == TabStatus.CHALLENGE) tab
                    else {
                        val freshProfile = generator.nextProfile(s.activeConfig.devicePoolFilter)
                        val isLive = idx < initialLiveLimit
                        tab.copy(
                            status = if (isLive) TabStatus.LIVE else TabStatus.QUEUED,
                            cyclePhase = if (isLive) TabCyclePhase.LOADING else TabCyclePhase.IDLE,
                            dwellRemainingSec = 0,
                            refreshes = tab.refreshes + 1,
                            profile = freshProfile,
                            exitIp = snap.exitIp,
                            countryCode = snap.exitCountryCode,
                            lastCacheClearedMb = clearedMb,
                            lastAgentNote = if (!isLive && idx < poolLimit) {
                                "Round $nextRound • Staggering pool..."
                            } else {
                                "Round $nextRound • Fresh device & seed"
                            },
                        )
                    }
                },
            )
        }
        scheduleStaggeredPoolActivation(poolLimit, "Round $nextRound")
        _uniqueDeviceCounter.value = generator.totalGenerated
        app.addActivityLog(
            title = "Barrier Wipe -> Round $nextRound",
            detail = String.format(java.util.Locale.US, "Cleared %.2f MB • Fresh 2026 device seeds", clearedMb),
            level = "SUCCESS",
        )
    }

    private fun scheduleStaggeredPoolActivation(poolLimit: Int, stageLabel: String) {
        poolActivationJob?.cancel()
        if (poolLimit <= 4) return
        poolActivationJob = viewModelScope.launch {
            while (isActive && _session.value.isRunning) {
                if (_session.value.isPaused) {
                    delay(300L)
                    continue
                }
                val cur = _session.value
                val liveOrLoadingCount = cur.tabs.count {
                    it.status == TabStatus.LIVE || it.status == TabStatus.LOADING || it.status == TabStatus.CLICKING
                }
                val slotsRemaining = (poolLimit - liveOrLoadingCount).coerceAtLeast(0)
                if (slotsRemaining == 0) break
                val batchIds = cur.tabs
                    .asSequence()
                    .filter { it.status == TabStatus.QUEUED }
                    .take(minOf(4, slotsRemaining))
                    .map { it.tabIndex }
                    .toSet()
                if (batchIds.isEmpty()) break
                delay(160L)
                if (!isActive || !_session.value.isRunning) break
                _session.update { s ->
                    s.copy(
                        tabs = s.tabs.map { tab ->
                            if (tab.tabIndex in batchIds && tab.status == TabStatus.QUEUED) {
                                tab.copy(
                                    status = TabStatus.LIVE,
                                    cyclePhase = TabCyclePhase.LOADING,
                                    lastAgentNote = "$stageLabel • Pool slot active",
                                )
                            } else tab
                        },
                    )
                }
            }
        }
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
    private fun runStartupPrivilegeProbe() {
        viewModelScope.launch(Dispatchers.IO) {
            app.shizukuManager.refreshState()
            val rootRes = app.rootExecutor.verifyRoot()
            _rootResult.value = rootRes
            if (!rootRes.available && app.shizukuManager.hasPermission()) {
                _shizukuResult.value = app.shizukuManager.runVerificationProbe()
            }
            refreshPrivilegeBadge()
        }
    }

    fun runRootProbe() {
        viewModelScope.launch {
            val res = app.rootExecutor.verifyRoot()
            _rootResult.value = res
            refreshPrivilegeBadge()
            showToast(if (res.available) "Root UID 0 verified!" else res.errorMessage.ifEmpty { "Root not detected on this device." })
        }
    }

    fun runShizukuProbe() {
        viewModelScope.launch {
            val res = app.shizukuManager.runVerificationProbe()
            _shizukuResult.value = res
            refreshPrivilegeBadge()
            showToast(if (res.available) "Shizuku UID 2000 verified!" else res.errorMessage.ifEmpty { res.uid })
        }
    }

    fun requestShizukuPermission() {
        val triggered = app.shizukuManager.requestPermission()
        if (!triggered) {
            showToast(app.shizukuManager.liveState.value.lastError.ifEmpty { app.shizukuManager.getStarterGuide() })
        }
        refreshPrivilegeBadge()
    }

    fun restoreOriginalSystemSettings() {
        viewModelScope.launch {
            val report = app.rootExecutor.restoreOriginalSystemSettings()
            showToast("Restored: $report")
            app.addActivityLog("System Settings Restored", report, "SUCCESS")
        }
    }

    private fun computePrivilegeStatus(
        root: PrivilegeCheckResult?,
        shizuku: ShizukuLiveState,
        shizukuProbe: PrivilegeCheckResult?,
    ): PrivilegeStatus {
        return when {
            root?.available == true -> PrivilegeStatus.ROOT_READY
            shizuku.binderAlive && shizuku.permissionGranted && (shizukuProbe == null || shizukuProbe.available) ->
                PrivilegeStatus.SHIZUKU_READY
            shizuku.binderAlive && shizuku.permissionGranted && shizukuProbe?.available == false ->
                PrivilegeStatus.SHIZUKU_ERROR
            shizuku.binderAlive && !shizuku.permissionGranted ->
                PrivilegeStatus.SHIZUKU_PERMISSION_DENIED
            shizuku.installed && !shizuku.binderAlive ->
                PrivilegeStatus.SHIZUKU_NOT_RUNNING
            shizuku.lastError.startsWith("ERR:") || shizukuProbe?.errorMessage?.startsWith("ERR:") == true ->
                PrivilegeStatus.SHIZUKU_ERROR
            else -> PrivilegeStatus.WEBVIEW_ONLY
        }
    }

    private fun refreshPrivilegeBadge() {
        val label = when {
            _rootResult.value?.available == true && (_shizukuResult.value?.available == true || app.shizukuManager.hasPermission()) ->
                "Root + Shizuku"
            _rootResult.value?.available == true -> "Root (UID 0)"
            _shizukuResult.value?.available == true || app.shizukuManager.hasPermission() -> "Shizuku (UID 2000)"
            else -> "Standard WebView"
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
                    concurrentPool = pool.coerceIn(1, 100),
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

    private fun saveDraftConfig(cfg: AutomationConfig) {
        runCatching {
            val root = JSONObject().apply {
                put("targetUrlsRaw", cfg.targetUrlsRaw)
                put("mode", cfg.mode.name)
                put("customJs", cfg.customJs)
                put("tabCount", cfg.tabCount)
                put("concurrentPool", cfg.concurrentPool)
                put("refreshSeconds", cfg.refreshSeconds)
                put("scrollSeconds", cfg.scrollSeconds)
                put("dwellSeconds", cfg.dwellSeconds)
                put("autoSyncRefreshFloor", cfg.autoSyncRefreshFloor)
                put("devicePoolFilter", cfg.devicePoolFilter.name)
                put("useProxyIfConnected", cfg.useProxyIfConnected)
                put("autoRotateOnRound", cfg.autoRotateOnRound)
                put("canvasAudioNoiseEnabled", cfg.canvasAudioNoiseEnabled)
                put("blockWidevineDrm", cfg.blockWidevineDrm)
                put("keepPageVisible", cfg.keepPageVisible)
                put("strictFullRoundBarrierWipe", cfg.strictFullRoundBarrierWipe)
                put("checkoutSafetyGuard", cfg.checkoutSafetyGuard)
                put("pauseOnCaptcha", cfg.pauseOnCaptcha)
                put("strictKillSwitch", cfg.strictKillSwitch)
                put("blockHomeCountry", cfg.blockHomeCountry)
                put("mixedContentBlock", cfg.mixedContentBlock)
                put("lowMemoryPause", cfg.lowMemoryPause)
                put("rootSystemTzSync", cfg.rootSystemTzSync)
                put("rootFirewallKillSwitch", cfg.rootFirewallKillSwitch)
                put("roundsLimit", cfg.roundsLimit)
                put("timeLimitMinutes", cfg.timeLimitMinutes)
                put(
                    "steps",
                    JSONArray().apply {
                        for (st in cfg.steps) {
                            put(
                                JSONObject().apply {
                                    put("id", st.id)
                                    put("action", st.action)
                                    put("label", st.label)
                                    put("param", st.param)
                                    put("optional", st.optional)
                                    put("enabled", st.enabled)
                                },
                            )
                        }
                    },
                )
                put(
                    "ctaBuckets",
                    JSONArray().apply {
                        for (b in cfg.ctaBuckets) {
                            put(
                                JSONObject().apply {
                                    put("type", b.type.name)
                                    put("enabled", b.enabled)
                                    put("customKeywords", JSONArray(b.customKeywords))
                                },
                            )
                        }
                    },
                )
                put("extraStepKeywords", JSONArray(cfg.extraStepKeywords))
            }
            app.getSharedPreferences(PREFS_APP, 0)
                .edit()
                .putString(KEY_DRAFT_CONFIG_JSON, root.toString())
                .apply()
        }
    }

    private fun loadDraftConfig(): AutomationConfig {
        val raw = app.getSharedPreferences(PREFS_APP, 0).getString(KEY_DRAFT_CONFIG_JSON, null)
            ?: return AutomationConfig()
        return runCatching {
            val obj = JSONObject(raw)
            val defaults = AutomationConfig()
            val modeName = obj.optString("mode", defaults.mode.name)
            val filterName = obj.optString("devicePoolFilter", defaults.devicePoolFilter.name)

            val stepsArr = obj.optJSONArray("steps")
            val parsedSteps = if (stepsArr != null && stepsArr.length() > 0) {
                buildList {
                    for (i in 0 until stepsArr.length()) {
                        val sObj = stepsArr.optJSONObject(i) ?: continue
                        add(
                            AutomationStepItem(
                                id = sObj.optString("id", UUID.randomUUID().toString()),
                                action = sObj.optString("action", "Wait"),
                                label = sObj.optString("label", "Step"),
                                param = sObj.optString("param", ""),
                                optional = sObj.optBoolean("optional", false),
                                enabled = sObj.optBoolean("enabled", true),
                            ),
                        )
                    }
                }
            } else defaults.steps

            val bucketsMap = mutableMapOf<CtaBucketType, CtaBucketConfig>()
            val bucketsArr = obj.optJSONArray("ctaBuckets")
            if (bucketsArr != null) {
                for (i in 0 until bucketsArr.length()) {
                    val bObj = bucketsArr.optJSONObject(i) ?: continue
                    val bType = runCatching { CtaBucketType.valueOf(bObj.optString("type")) }.getOrNull() ?: continue
                    val kwArr = bObj.optJSONArray("customKeywords")
                    val customList = buildList {
                        if (kwArr != null) {
                            for (j in 0 until kwArr.length()) {
                                val kw = normalizeKeywordDisplay(kwArr.optString(j))
                                if (kw.isNotEmpty()) add(kw)
                            }
                        }
                    }
                    bucketsMap[bType] = CtaBucketConfig(
                        type = bType,
                        enabled = bObj.optBoolean("enabled", bType != CtaBucketType.BUY_GUARDED),
                        customKeywords = customList,
                    )
                }
            }
            val mergedBuckets = CtaBucketType.entries.map { t ->
                bucketsMap[t] ?: CtaBucketConfig(type = t, enabled = t != CtaBucketType.BUY_GUARDED)
            }

            val extraArr = obj.optJSONArray("extraStepKeywords")
            val extraList = buildList {
                if (extraArr != null) {
                    for (i in 0 until extraArr.length()) {
                        val k = normalizeKeywordDisplay(extraArr.optString(i))
                        if (k.isNotEmpty()) add(k)
                    }
                }
            }

            AutomationConfig(
                targetUrlsRaw = obj.optString("targetUrlsRaw", defaults.targetUrlsRaw),
                mode = runCatching { AutomationMode.valueOf(modeName) }.getOrDefault(defaults.mode),
                customJs = obj.optString("customJs", defaults.customJs),
                tabCount = obj.optInt("tabCount", defaults.tabCount).coerceIn(1, 100),
                concurrentPool = obj.optInt("concurrentPool", defaults.concurrentPool)
                    .coerceIn(1, 100)
                    .coerceAtMost(obj.optInt("tabCount", defaults.tabCount).coerceIn(1, 100)),
                refreshSeconds = obj.optInt("refreshSeconds", defaults.refreshSeconds).coerceIn(10, 420),
                scrollSeconds = obj.optInt("scrollSeconds", defaults.scrollSeconds).coerceIn(3, 60),
                dwellSeconds = obj.optInt("dwellSeconds", defaults.dwellSeconds).coerceIn(5, 300),
                autoSyncRefreshFloor = obj.optBoolean("autoSyncRefreshFloor", defaults.autoSyncRefreshFloor),
                devicePoolFilter = runCatching { DevicePoolFilter.valueOf(filterName) }.getOrDefault(defaults.devicePoolFilter),
                useProxyIfConnected = obj.optBoolean("useProxyIfConnected", defaults.useProxyIfConnected),
                autoRotateOnRound = obj.optBoolean("autoRotateOnRound", defaults.autoRotateOnRound),
                canvasAudioNoiseEnabled = obj.optBoolean("canvasAudioNoiseEnabled", defaults.canvasAudioNoiseEnabled),
                blockWidevineDrm = obj.optBoolean("blockWidevineDrm", defaults.blockWidevineDrm),
                keepPageVisible = obj.optBoolean("keepPageVisible", defaults.keepPageVisible),
                strictFullRoundBarrierWipe = obj.optBoolean("strictFullRoundBarrierWipe", defaults.strictFullRoundBarrierWipe),
                checkoutSafetyGuard = obj.optBoolean("checkoutSafetyGuard", defaults.checkoutSafetyGuard),
                pauseOnCaptcha = obj.optBoolean("pauseOnCaptcha", defaults.pauseOnCaptcha),
                strictKillSwitch = obj.optBoolean("strictKillSwitch", defaults.strictKillSwitch),
                blockHomeCountry = obj.optBoolean("blockHomeCountry", defaults.blockHomeCountry),
                mixedContentBlock = obj.optBoolean("mixedContentBlock", defaults.mixedContentBlock),
                lowMemoryPause = obj.optBoolean("lowMemoryPause", defaults.lowMemoryPause),
                rootSystemTzSync = obj.optBoolean("rootSystemTzSync", defaults.rootSystemTzSync),
                rootFirewallKillSwitch = obj.optBoolean("rootFirewallKillSwitch", defaults.rootFirewallKillSwitch),
                roundsLimit = obj.optInt("roundsLimit", defaults.roundsLimit).coerceIn(0, 50),
                timeLimitMinutes = obj.optInt("timeLimitMinutes", defaults.timeLimitMinutes).coerceIn(0, 120),
                steps = parsedSteps,
                ctaBuckets = mergedBuckets,
                extraStepKeywords = extraList,
            )
        }.getOrDefault(AutomationConfig())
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
            defaultConcurrentPool = sp.getInt(KEY_DEF_POOL, 4).coerceIn(1, 100),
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
        private const val KEY_DRAFT_CONFIG_JSON = "draft_automation_config_json"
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
