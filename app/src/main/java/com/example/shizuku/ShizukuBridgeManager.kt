package com.example.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.example.BuildConfig
import com.example.privilege.CommandExecutionResult
import com.example.privilege.ExecutionMode
import com.example.privilege.PrivilegeCheckResult
import com.example.security.LogSanitizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

enum class PrivilegeStatus(val badgeLabel: String, val summary: String) {
    ROOT_READY("ROOT READY", "Root (UID 0) verified"),
    SHIZUKU_READY("SHIZUKU READY", "Shizuku (UID 2000) authorized"),
    WEBVIEW_ONLY("WEBVIEW ONLY", "Standard non-root WebView containment"),
    SHIZUKU_NOT_RUNNING("SHIZUKU OFFLINE", "Shizuku installed — service not running"),
    SHIZUKU_PERMISSION_DENIED("SHIZUKU DENIED", "Shizuku running — permission denied or pending"),
    SHIZUKU_ERROR("SHIZUKU ERROR", "Shizuku IPC error"),
}

data class ShizukuLiveState(
    val installed: Boolean = false,
    val binderAlive: Boolean = false,
    val permissionGranted: Boolean = false,
    val permissionDeniedExplicitly: Boolean = false,
    val verifiedIpc: Boolean = false,
    val lastError: String = "",
    val lastProof: String = "",
    val checkedAtMs: Long = 0L,
)

class ShizukuBridgeManager(context: Context) {
    private val appContext = context.applicationContext
    private val listenersRegistered = AtomicBoolean(false)

    private val _liveState = MutableStateFlow(snapshotCurrentState())
    val liveState: StateFlow<ShizukuLiveState> = _liveState.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshState(errorNote = "")
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        _liveState.update {
            it.copy(
                installed = isShizukuInstalled(),
                binderAlive = false,
                permissionGranted = false,
                verifiedIpc = false,
                lastError = "Shizuku binder disconnected (service stopped).",
                checkedAtMs = System.currentTimeMillis(),
            )
        }
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE_SHIZUKU) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            _liveState.update {
                it.copy(
                    installed = isShizukuInstalled(),
                    binderAlive = isBinderAlive(),
                    permissionGranted = granted,
                    permissionDeniedExplicitly = !granted,
                    verifiedIpc = if (!granted) false else it.verifiedIpc,
                    lastError = if (granted) "" else "User denied Shizuku permission.",
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
        }
    }

    fun registerListeners() {
        if (!listenersRegistered.compareAndSet(false, true)) return
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceivedListener) }
        runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionResultListener) }
        refreshState()
    }

    fun unregisterListeners() {
        if (!listenersRegistered.compareAndSet(true, false)) return
        runCatching { Shizuku.removeBinderReceivedListener(binderReceivedListener) }
        runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionResultListener) }
    }

    fun refreshState(errorNote: String? = null) {
        val installed = isShizukuInstalled()
        val binder = isBinderAlive()
        val granted = binder && hasPermission()
        _liveState.update { prev ->
            prev.copy(
                installed = installed,
                binderAlive = binder,
                permissionGranted = granted,
                permissionDeniedExplicitly = if (granted) false else prev.permissionDeniedExplicitly,
                verifiedIpc = if (binder && granted) prev.verifiedIpc else false,
                lastError = errorNote ?: when {
                    !installed -> ""
                    !binder -> "Shizuku installed but binder is offline."
                    !granted -> "Shizuku service running; awaiting permission."
                    else -> ""
                },
                checkedAtMs = System.currentTimeMillis(),
            )
        }
    }

    fun isShizukuInstalled(): Boolean {
        return runCatching {
            appContext.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        }.getOrDefault(false)
    }

    fun isBinderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean {
        return runCatching {
            if (!isBinderAlive()) return false
            if (Shizuku.isPreV11()) return false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermission(): Boolean {
        refreshState()
        if (!isBinderAlive()) {
            _liveState.update {
                it.copy(
                    lastError = if (isShizukuInstalled()) {
                        "Start Shizuku service first before requesting permission."
                    } else {
                        "Shizuku app (moe.shizuku.privileged.api) is not installed."
                    },
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
            return false
        }
        if (hasPermission()) {
            refreshState(errorNote = "")
            return true
        }
        return runCatching {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            true
        }.onFailure { ex ->
            _liveState.update {
                it.copy(lastError = LogSanitizer.sanitize(ex.message ?: "Permission request failed"))
            }
        }.getOrDefault(false)
    }

    fun getStarterGuide(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "Android 11+: Install Shizuku -> Developer Options -> Wireless Debugging -> Pairing -> Start Shizuku."
        } else {
            "Android 7–10: Use Root (Magisk/Sui) OR connect PC via USB and run the ADB starter command from Shizuku."
        }
    }

    suspend fun runVerificationProbe(): PrivilegeCheckResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val installed = isShizukuInstalled()
        val binder = isBinderAlive()
        if (!binder) {
            val msg = if (!installed) {
                "Shizuku not installed. ${getStarterGuide()}"
            } else {
                "Shizuku service is not running. Start Shizuku and re-try."
            }
            _liveState.update {
                it.copy(
                    installed = installed,
                    binderAlive = false,
                    permissionGranted = false,
                    verifiedIpc = false,
                    lastError = msg,
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
            return@withContext PrivilegeCheckResult(
                available = false,
                uid = if (!installed) "Not installed" else "Service offline",
                proofOutput = msg,
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                errorMessage = msg,
            )
        }
        if (!hasPermission()) {
            val msg = "Shizuku permission not granted. Tap Grant Shizuku to authorize."
            _liveState.update {
                it.copy(
                    installed = installed,
                    binderAlive = true,
                    permissionGranted = false,
                    verifiedIpc = false,
                    lastError = msg,
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
            return@withContext PrivilegeCheckResult(
                available = false,
                uid = "Permission needed",
                proofOutput = msg,
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                errorMessage = msg,
            )
        }

        val result = invokeUserService(timeoutMs = 7_000L) { iface ->
            iface.runVerificationProbe()
        }
        val ok = result.contains("AUTOPILOT_IPC_OK")
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        _liveState.update {
            it.copy(
                installed = installed,
                binderAlive = true,
                permissionGranted = true,
                verifiedIpc = ok,
                lastError = if (ok) "" else result,
                lastProof = if (ok) result else it.lastProof,
                checkedAtMs = System.currentTimeMillis(),
            )
        }
        PrivilegeCheckResult(
            available = ok,
            uid = if (ok) "UID 2000 (Shizuku)" else "IPC Failed",
            proofOutput = result,
            latencyMs = elapsed,
            errorMessage = if (ok) "" else result,
        )
    }

    suspend fun executeShellCommand(command: String, timeoutMs: Long = 8_000L): CommandExecutionResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        if (!isBinderAlive() || !hasPermission()) {
            return@withContext CommandExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "",
                modeUsed = ExecutionMode.SHIZUKU,
                errorMessage = if (!isBinderAlive()) "Shizuku binder offline" else "Shizuku permission missing",
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
        }
        val output = invokeUserService(timeoutMs = timeoutMs) { iface ->
            iface.execShellCommand(command)
        }
        val isErr = output.startsWith("ERR:") || output.startsWith("IPC err:") || output.startsWith("Probe timed out")
        CommandExecutionResult(
            exitCode = if (isErr) -1 else 0,
            stdout = if (isErr) "" else LogSanitizer.sanitize(output),
            stderr = if (isErr) LogSanitizer.sanitize(output) else "",
            modeUsed = ExecutionMode.SHIZUKU,
            errorMessage = if (isErr) LogSanitizer.sanitize(output) else "",
            latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
        )
    }

    private suspend fun invokeUserService(
        timeoutMs: Long,
        block: (IShizukuProbeService) -> String,
    ): String {
        val deferred = CompletableDeferred<String>()
        val args = Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, ShizukuProbeUserService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("probe")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null) {
                    if (!deferred.isCompleted) deferred.complete("ERR: Null IBinder from Shizuku UserService")
                    return
                }
                val iface = IShizukuProbeService.Stub.asInterface(service)
                val out = runCatching { block(iface) }.getOrElse { "IPC err: ${it.message}" }
                if (!deferred.isCompleted) deferred.complete(out)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!deferred.isCompleted) deferred.complete("ERR: Shizuku UserService disconnected")
            }
        }

        val bound = runCatching {
            Shizuku.bindUserService(args, connection)
            true
        }.getOrElse { ex ->
            return "ERR: Unable to bind Shizuku UserService (${ex.message ?: ex.javaClass.simpleName})"
        }
        if (!bound) return "ERR: Shizuku bindUserService returned false"

        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: "ERR: Shizuku UserService timed out (${timeoutMs}ms)"
        } finally {
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
    }

    private fun snapshotCurrentState(): ShizukuLiveState {
        val installed = isShizukuInstalled()
        val binder = isBinderAlive()
        val granted = binder && hasPermission()
        return ShizukuLiveState(
            installed = installed,
            binderAlive = binder,
            permissionGranted = granted,
            checkedAtMs = System.currentTimeMillis(),
        )
    }

    companion object {
        const val REQUEST_CODE_SHIZUKU = 7020
    }
}
