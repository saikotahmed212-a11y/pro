package com.example

import android.app.Application
import com.example.data.AppDatabase
import com.example.data.AutoPilotRepository
import com.example.privilege.RootCommandExecutor
import com.example.security.LeakSelfTestRunner
import com.example.security.LogSanitizer
import com.example.security.SecureCredentialVault
import com.example.shizuku.ShizukuBridgeManager
import com.example.stealth.UnlimitedDeviceProfileGenerator
import com.example.vpn.AutoPilotVpnService
import com.example.vpn.DohResolver
import com.example.vpn.LocalProxyBridge
import com.example.vpn.ProxyHealthChecker
import com.example.vpn.ZeroLeakGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AutoPilotApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: AppDatabase
        private set
    lateinit var repository: AutoPilotRepository
        private set
    lateinit var credentialVault: SecureCredentialVault
        private set
    lateinit var zeroLeakGuard: ZeroLeakGuard
        private set
    lateinit var dohResolver: DohResolver
        private set
    lateinit var localProxyBridge: LocalProxyBridge
        private set
    lateinit var proxyHealthChecker: ProxyHealthChecker
        private set
    lateinit var rootExecutor: RootCommandExecutor
        private set
    lateinit var shizukuManager: ShizukuBridgeManager
        private set
    lateinit var deviceGenerator: UnlimitedDeviceProfileGenerator
        private set
    lateinit var leakSelfTestRunner: LeakSelfTestRunner
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        installSanitizedCrashHandler()

        database = AppDatabase.getInstance(this)
        repository = AutoPilotRepository(database.appDao())
        credentialVault = SecureCredentialVault(this)
        zeroLeakGuard = ZeroLeakGuard()

        val socketProtector = { socket: java.net.Socket ->
            AutoPilotVpnService.activeInstance?.protectSocketSafe(socket) ?: true
        }
        dohResolver = DohResolver(socketProtector = socketProtector)
        localProxyBridge = LocalProxyBridge(
            protectSocket = socketProtector,
            physicalNetworkProvider = { AutoPilotVpnService.activeInstance?.getPhysicalNetwork() },
            dohResolver = dohResolver,
        )
        proxyHealthChecker = ProxyHealthChecker(dohResolver)
        rootExecutor = RootCommandExecutor(this)
        shizukuManager = ShizukuBridgeManager(this)
        deviceGenerator = UnlimitedDeviceProfileGenerator()
        leakSelfTestRunner = LeakSelfTestRunner(
            context = this,
            zeroLeakGuard = zeroLeakGuard,
            localProxyBridge = localProxyBridge,
            healthChecker = proxyHealthChecker,
            credentialVault = credentialVault,
        )

        // ServiceWorker kill switch is installed lazily inside WebViewHardeningManager.configureHardenedWebView()
        // so Chromium is not initialized prematurely during Application.onCreate() (Layer 1 launch gate).
    }

    fun addActivityLog(title: String, detail: String, level: String = "INFO") {
        val safeTitle = LogSanitizer.sanitize(title)
        val safeDetail = LogSanitizer.sanitize(detail)
        appScope.launch {
            runCatching { repository.addLog(safeTitle, safeDetail, level) }
        }
    }

    fun readLastCrashLog(): String {
        val file = File(filesDir, CRASH_FILE_NAME)
        if (!file.exists()) return "No crash logs recorded."
        return runCatching { LogSanitizer.sanitize(file.readText()) }.getOrDefault("Unable to read crash log.")
    }

    fun clearCrashLog() {
        runCatching { File(filesDir, CRASH_FILE_NAME).delete() }
    }

    private fun installSanitizedCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val raw = "[$ts] Thread=${thread.name}\n${throwable.stackTraceToString()}"
                val sanitized = LogSanitizer.sanitize(raw).take(8192)
                File(filesDir, CRASH_FILE_NAME).writeText(sanitized)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        private const val CRASH_FILE_NAME = "last_crash.txt"

        @Volatile
        lateinit var instance: AutoPilotApp
            private set
    }
}
