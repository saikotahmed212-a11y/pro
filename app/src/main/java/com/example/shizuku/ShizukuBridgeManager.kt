package com.example.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.example.BuildConfig
import com.example.privilege.PrivilegeCheckResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

class ShizukuBridgeManager(private val context: Context) {
    private val appContext = context.applicationContext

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

    fun requestPermission() {
        runCatching {
            if (isBinderAlive() && !hasPermission()) {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            }
        }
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
        if (!isBinderAlive()) {
            return@withContext PrivilegeCheckResult(
                available = false,
                uid = "Shizuku offline",
                proofOutput = getStarterGuide(),
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
        }
        if (!hasPermission()) {
            return@withContext PrivilegeCheckResult(
                available = false,
                uid = "Permission needed",
                proofOutput = "Grant AutoPilot permission in Shizuku manager, then re-run probe.",
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
        }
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
                val iface = IShizukuProbeService.Stub.asInterface(service)
                val proof = runCatching { iface.runVerificationProbe() }.getOrElse { "IPC err: ${it.message}" }
                if (!deferred.isCompleted) deferred.complete(proof)
                runCatching { Shizuku.unbindUserService(args, this, true) }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!deferred.isCompleted) deferred.complete("Shizuku UserService disconnected")
            }
        }

        val bound = runCatching {
            Shizuku.bindUserService(args, connection)
            true
        }.getOrDefault(false)
        if (!bound) {
            return@withContext PrivilegeCheckResult(
                available = false,
                uid = "Bind failed",
                proofOutput = "Unable to bind Shizuku UserService.",
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
        }
        val output = withTimeoutOrNull(6_000L) { deferred.await() } ?: "Probe timed out (6s)"
        val ok = output.contains("AUTOPILOT_IPC_OK")
        PrivilegeCheckResult(
            available = ok,
            uid = if (ok) "UID 2000 (Shizuku)" else "Failed",
            proofOutput = output,
            latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
        )
    }

    companion object {
        const val REQUEST_CODE_SHIZUKU = 7020
    }
}
