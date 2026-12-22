package com.example

import android.Manifest
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AppScreen
import com.example.ui.AutoPilotViewModel
import com.example.ui.components.AutoPilotBottomBar
import com.example.ui.components.AutoPilotTopBar
import com.example.ui.components.PrivilegeDiagnosticDialog
import com.example.ui.screens.AutomationsScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.PermissionGateDialog
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.TabDetailScreen
import com.example.ui.screens.VpnScreen
import com.example.ui.theme.AutoPilotTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AutoPilotViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val prefs by viewModel.profilePrefs.collectAsStateWithLifecycle()
            val vpnState by viewModel.vpnState.collectAsStateWithLifecycle()
            val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
            val session by viewModel.session.collectAsStateWithLifecycle()
            val draftConfig by viewModel.draftConfig.collectAsStateWithLifecycle()
            val proxies by viewModel.proxies.collectAsStateWithLifecycle()
            val activeProxyId by viewModel.activeProxyId.collectAsStateWithLifecycle()
            val schedules by viewModel.schedules.collectAsStateWithLifecycle()
            val history by viewModel.history.collectAsStateWithLifecycle()
            val logs by viewModel.activityLogs.collectAsStateWithLifecycle()
            val rotationConfig by viewModel.rotationConfig.collectAsStateWithLifecycle()
            val strategy by viewModel.proxyStrategy.collectAsStateWithLifecycle()
            val failover by viewModel.failoverEnabled.collectAsStateWithLifecycle()
            val auditResults by viewModel.auditResults.collectAsStateWithLifecycle()
            val isRunningAudit by viewModel.isRunningAudit.collectAsStateWithLifecycle()
            val rootResult by viewModel.rootResult.collectAsStateWithLifecycle()
            val shizukuResult by viewModel.shizukuResult.collectAsStateWithLifecycle()
            val shizukuState by viewModel.shizukuState.collectAsStateWithLifecycle()
            val privilegeStatus by viewModel.privilegeStatus.collectAsStateWithLifecycle()
            val uniqueDeviceCount by viewModel.uniqueDeviceCounter.collectAsStateWithLifecycle()
            val showPermGate by viewModel.showPermissionGate.collectAsStateWithLifecycle()
            val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

            var pendingVpnIntent by remember { mutableStateOf<Intent?>(null) }
            var showPrivilegeDialog by remember { mutableStateOf(false) }
            val snackbarHostState = remember { SnackbarHostState() }

            // Reactive FLAG_SECURE privacy toggle (Layer 10)
            LaunchedEffect(prefs.flagSecureEnabled) {
                if (prefs.flagSecureEnabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            LaunchedEffect(toastMessage) {
                toastMessage?.let { msg ->
                    snackbarHostState.showSnackbar(msg)
                    viewModel.clearToast()
                }
            }

            val notifLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                viewModel.showToast(if (granted) "Notifications enabled" else "Notifications denied")
            }

            val vpnLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                if (result.resultCode == RESULT_OK) {
                    pendingVpnIntent?.let { viewModel.launchVpnService(it) }
                    pendingVpnIntent = null
                } else {
                    viewModel.showToast("VPN permission declined — Kill Switch stays engaged.")
                }
            }

            fun requestConnectVpn(startIntent: Intent?) {
                val prepare = runCatching { VpnService.prepare(this@MainActivity) }.getOrNull()
                if (prepare != null) {
                    pendingVpnIntent = startIntent
                    vpnLauncher.launch(prepare)
                } else if (startIntent != null) {
                    viewModel.launchVpnService(startIntent)
                }
            }

            // BackHandler for secondary screens
            BackHandler(
                enabled = currentScreen == AppScreen.MONITOR ||
                    currentScreen == AppScreen.TAB_DETAIL ||
                    currentScreen == AppScreen.HISTORY,
            ) {
                when (currentScreen) {
                    AppScreen.TAB_DETAIL -> viewModel.navigateTo(AppScreen.MONITOR)
                    AppScreen.MONITOR -> viewModel.navigateTo(AppScreen.HOME)
                    AppScreen.HISTORY -> viewModel.navigateTo(AppScreen.HOME)
                    else -> Unit
                }
            }

            val showChromeBars = currentScreen == AppScreen.HOME ||
                currentScreen == AppScreen.AUTOMATIONS ||
                currentScreen == AppScreen.VPN ||
                currentScreen == AppScreen.PROFILE

            AutoPilotTheme(themeMode = prefs.themeMode) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (showChromeBars) {
                            AutoPilotBottomBar(
                                currentScreen = currentScreen,
                                onSelect = { viewModel.navigateTo(it) },
                            )
                        }
                    },
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (showChromeBars) {
                            AutoPilotTopBar(
                                tunnelState = vpnState.tunnelState,
                                privilegeStatus = privilegeStatus,
                                onPrivilegeClick = { showPrivilegeDialog = true },
                                onVpnClick = { viewModel.navigateTo(AppScreen.VPN) },
                                onAvatarClick = { viewModel.navigateTo(AppScreen.PROFILE) },
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            when (currentScreen) {
                                AppScreen.HOME -> HomeScreen(
                                    vpnState = vpnState,
                                    session = session,
                                    schedules = schedules,
                                    logs = logs,
                                    prefs = prefs,
                                    onNewAutomation = { viewModel.navigateTo(AppScreen.AUTOMATIONS) },
                                    onOpenMonitor = { viewModel.navigateTo(AppScreen.MONITOR) },
                                    onOpenVpn = { viewModel.navigateTo(AppScreen.VPN) },
                                    onOpenHistory = { viewModel.navigateTo(AppScreen.HISTORY) },
                                    onAddSchedule = viewModel::addSchedule,
                                    onToggleSchedule = viewModel::toggleSchedule,
                                    onDeleteSchedule = viewModel::deleteSchedule,
                                )

                                AppScreen.AUTOMATIONS -> AutomationsScreen(
                                    config = draftConfig,
                                    presets = viewModel.presets,
                                    uniqueDeviceCounter = uniqueDeviceCount,
                                    onUpdateConfig = viewModel::updateDraftConfig,
                                    onSyncRefreshFloor = viewModel::syncRefreshFloorNow,
                                    onApplyPreset = viewModel::applyPreset,
                                    onAddStep = viewModel::addCustomStep,
                                    onUpdateStep = viewModel::updateStep,
                                    onMoveStep = viewModel::moveStep,
                                    onDeleteStep = viewModel::deleteStep,
                                    onToggleBucket = viewModel::toggleCtaBucket,
                                    onAddBucketKeyword = viewModel::addKeywordToBucket,
                                    onRemoveBucketKeyword = viewModel::removeKeywordFromBucket,
                                    onStartAutomation = viewModel::startAutomationSession,
                                )

                                AppScreen.MONITOR -> MonitorScreen(
                                    session = session,
                                    vpnState = vpnState,
                                    logs = logs,
                                    onBack = { viewModel.navigateTo(AppScreen.HOME) },
                                    onSelectFilter = viewModel::setMonitorFilter,
                                    onOpenTab = { viewModel.openTabDetail(it) },
                                    onTogglePause = viewModel::togglePauseSession,
                                    onStop = viewModel::stopAutomationSession,
                                    onAddTab = viewModel::addExtraTab,
                                    onRestart = viewModel::restartAutomationSession,
                                    onRotateNow = viewModel::rotateIpNow,
                                )

                                AppScreen.TAB_DETAIL -> TabDetailScreen(
                                    session = session,
                                    vpnState = vpnState,
                                    onBack = { viewModel.navigateTo(AppScreen.MONITOR) },
                                    onSelectTab = { viewModel.openTabDetail(it) },
                                    onReload = viewModel::triggerReloadSelectedTab,
                                    onSwitchDevice = { viewModel.switchDeviceProfileForTab(it) },
                                    onClearCache = { viewModel.clearCacheForCurrentApp() },
                                    onScanResult = viewModel::reportWebViewScanResult,
                                    onTabTelemetry = viewModel::reportTabTelemetry,
                                    onTabPhase = viewModel::reportTabPhase,
                                    onChallengeCleared = viewModel::markTabChallengeCleared,
                                    onToast = viewModel::showToast,
                                )

                                AppScreen.VPN -> VpnScreen(
                                    vpnState = vpnState,
                                    proxies = proxies,
                                    activeProxyId = activeProxyId,
                                    rotationConfig = rotationConfig,
                                    proxyStrategy = strategy,
                                    failoverEnabled = failover,
                                    auditResults = auditResults,
                                    isRunningAudit = isRunningAudit,
                                    onConnectProxy = { node -> requestConnectVpn(viewModel.buildVpnStartIntent(node)) },
                                    onDisconnect = viewModel::disconnectVpn,
                                    onSwitchNextProxy = {
                                        if (proxies.isEmpty()) {
                                            viewModel.showToast("Add a proxy node first.")
                                        } else {
                                            val idx = proxies.indexOfFirst { it.id == activeProxyId }
                                            val next = proxies[(idx + 1) % proxies.size]
                                            requestConnectVpn(viewModel.buildVpnStartIntent(next))
                                        }
                                    },
                                    onAddBulkProxies = viewModel::addBulkProxies,
                                    onDeleteProxy = viewModel::deleteProxy,
                                    onTestAllProxies = viewModel::testAllProxies,
                                    onClearAllProxies = viewModel::clearAllProxies,
                                    onSetStrategy = viewModel::setProxyStrategy,
                                    onSetFailover = viewModel::setFailoverEnabled,
                                    onSetKillSwitch = { enabled -> AutoPilotApp.instance.zeroLeakGuard.setKillSwitch(enabled) },
                                    onSaveRotation = viewModel::saveRotationConfig,
                                    onRotateNow = viewModel::rotateIpNow,
                                    onRunLeakAudit = viewModel::runLeakAudit,
                                )

                                AppScreen.PROFILE -> ProfileScreen(
                                    prefs = prefs,
                                    privilegeStatus = privilegeStatus,
                                    shizukuState = shizukuState,
                                    rootResult = rootResult,
                                    shizukuResult = shizukuResult,
                                    onUpdatePrefs = viewModel::updateProfilePrefs,
                                    onRunRootProbe = viewModel::runRootProbe,
                                    onRunShizukuProbe = viewModel::runShizukuProbe,
                                    onRequestShizukuPermission = viewModel::requestShizukuPermission,
                                    onRestoreSystemSettings = viewModel::restoreOriginalSystemSettings,
                                    onOpenPermissionGate = viewModel::showPermissionGateDialog,
                                    onClearCache = { viewModel.clearCacheForCurrentApp() },
                                    onExportJson = viewModel::exportVaultJson,
                                    onReadCrashLog = viewModel::getLastCrashLog,
                                    onResetVault = viewModel::resetLocalVault,
                                    onToast = viewModel::showToast,
                                )

                                AppScreen.HISTORY -> HistoryScreen(
                                    history = history,
                                    onBack = { viewModel.navigateTo(AppScreen.HOME) },
                                    onClearAll = viewModel::clearHistory,
                                )
                            }
                        }
                    }

                    if (showPermGate) {
                        PermissionGateDialog(
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    viewModel.showToast("Notification permission not required below Android 13.")
                                }
                            },
                            onRequestVpn = { requestConnectVpn(null) },
                            onContinue = viewModel::dismissPermissionGate,
                        )
                    }

                    if (showPrivilegeDialog) {
                        PrivilegeDiagnosticDialog(
                            privilegeStatus = privilegeStatus,
                            shizukuState = shizukuState,
                            rootResult = rootResult,
                            shizukuResult = shizukuResult,
                            starterGuide = viewModel.getShizukuStarterGuide(),
                            onDismiss = { showPrivilegeDialog = false },
                            onProbeRoot = viewModel::runRootProbe,
                            onProbeShizuku = viewModel::runShizukuProbe,
                            onRequestShizukuPermission = viewModel::requestShizukuPermission,
                        )
                    }
                }
            }
        }
    }
}
