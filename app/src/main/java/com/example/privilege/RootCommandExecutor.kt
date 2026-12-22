package com.example.privilege

import android.content.Context
import android.os.Build
import android.os.Process
import com.example.security.LogSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStreamReader

enum class ExecutionMode(val label: String) {
    ROOT("Root (UID 0)"),
    SHIZUKU("Shizuku (UID 2000)"),
    STANDARD_WEBVIEW("Standard WebView"),
}

data class CommandExecutionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val modeUsed: ExecutionMode,
    val errorMessage: String = "",
    val latencyMs: Long = 0L,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

data class PrivilegeCheckResult(
    val available: Boolean,
    val uid: String = "",
    val androidRelease: String = Build.VERSION.RELEASE ?: "",
    val proofOutput: String = "",
    val latencyMs: Long = 0L,
    val checkedAtMs: Long = System.currentTimeMillis(),
    val errorMessage: String = "",
)

class RootCommandExecutor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("autopilot_root_backups", Context.MODE_PRIVATE)
    private val appUid: Int = Process.myUid()

    @Volatile
    var lastDiagnosticError: String = ""
        private set

    fun shellEscapeArg(raw: String): String =
        "'" + raw.replace("'", "'\"'\"'") + "'"

    suspend fun verifyRoot(): PrivilegeCheckResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val result = execSu("id; getprop ro.build.version.release; echo AUTOPILOT_ROOT_OK", timeoutMs = 6_000L)
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        val ok = result.isSuccess && result.stdout.contains("AUTOPILOT_ROOT_OK") && result.stdout.contains("uid=0")
        val err = when {
            ok -> ""
            result.errorMessage.isNotEmpty() -> result.errorMessage
            result.stderr.isNotBlank() -> result.stderr.trim()
            result.stdout.isNotBlank() -> "Root binary returned exit=${result.exitCode}"
            else -> "No su binary or root denied"
        }
        lastDiagnosticError = err
        PrivilegeCheckResult(
            available = ok,
            uid = if (ok) "UID 0 (Root)" else "Not available",
            proofOutput = result.stdout.trim().ifEmpty { err },
            latencyMs = elapsed,
            errorMessage = err,
        )
    }

    suspend fun executeCommandWithFallback(
        command: String,
        shizukuExecutor: suspend (String) -> CommandExecutionResult,
        webViewFallbackReason: String = "Standard non-root WebView containment active",
    ): CommandExecutionResult = withContext(Dispatchers.IO) {
        val rootCheck = verifyRoot()
        if (rootCheck.available) {
            val res = execSu(command)
            if (res.isSuccess) return@withContext res
        }
        val shizukuRes = shizukuExecutor(command)
        if (shizukuRes.isSuccess) return@withContext shizukuRes

        CommandExecutionResult(
            exitCode = -1,
            stdout = "",
            stderr = shizukuRes.errorMessage.ifEmpty { rootCheck.errorMessage },
            modeUsed = ExecutionMode.STANDARD_WEBVIEW,
            errorMessage = webViewFallbackReason,
        )
    }

    suspend fun applySystemTimezone(timezoneId: String): Boolean = withContext(Dispatchers.IO) {
        if (timezoneId.isBlank() || !timezoneId.matches(Regex("[A-Za-z0-9_/+\\-]+"))) return@withContext false
        if (!prefs.contains(KEY_BACKUP_TZ)) {
            val current = execSu("getprop persist.sys.timezone").stdout.trim()
            if (current.isNotEmpty()) prefs.edit().putString(KEY_BACKUP_TZ, current).apply()
        }
        val quotedTz = shellEscapeArg(timezoneId)
        val cmd = "setprop persist.sys.timezone $quotedTz && cmd alarm set-timezone $quotedTz 2>/dev/null || service call alarm 3 s16 $quotedTz"
        execSu(cmd).isSuccess
    }

    suspend fun applyFirewallKillSwitch(proxyIp: String, proxyPort: Int): Boolean = withContext(Dispatchers.IO) {
        val safeIp = proxyIp.trim()
        if (!safeIp.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) || proxyPort !in 1..65535) return@withContext false
        val chain = "AUTOPILOT_V7_$appUid"
        val script = buildString {
            append("iptables -N $chain 2>/dev/null || iptables -F $chain; ")
            append("iptables -A $chain -o lo -j ACCEPT; ")
            append("iptables -A $chain -d $safeIp -p tcp --dport $proxyPort -j ACCEPT; ")
            append("iptables -A $chain -d $safeIp -p udp --dport $proxyPort -j ACCEPT; ")
            append("iptables -A $chain -d 1.1.1.1 -p tcp --dport 443 -j ACCEPT; ")
            append("iptables -A $chain -j DROP; ")
            append("iptables -C OUTPUT -m owner --uid-owner $appUid -j $chain 2>/dev/null || iptables -I OUTPUT 1 -m owner --uid-owner $appUid -j $chain; ")
            append("ip6tables -C OUTPUT -m owner --uid-owner $appUid -j DROP 2>/dev/null || ip6tables -I OUTPUT 1 -m owner --uid-owner $appUid -j DROP")
        }
        execSu(script).isSuccess
    }

    suspend fun cleanupFirewallRules(): Boolean = withContext(Dispatchers.IO) {
        val chain = "AUTOPILOT_V7_$appUid"
        val script = buildString {
            append("iptables -D OUTPUT -m owner --uid-owner $appUid -j $chain 2>/dev/null || true; ")
            append("iptables -F $chain 2>/dev/null || true; ")
            append("iptables -X $chain 2>/dev/null || true; ")
            append("ip6tables -D OUTPUT -m owner --uid-owner $appUid -j DROP 2>/dev/null || true")
        }
        execSu(script).isSuccess
    }

    suspend fun allowDozeAndBackground(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val safePkg = packageName.replace(Regex("[^A-Za-z0-9._]"), "")
        if (safePkg.isEmpty()) return@withContext false
        val cmd = "dumpsys deviceidle whitelist +$safePkg && appops set $safePkg RUN_ANY_IN_BACKGROUND allow"
        execSu(cmd).isSuccess
    }

    suspend fun deepCleanAppCache(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val safePkg = packageName.replace(Regex("[^A-Za-z0-9._]"), "")
        if (safePkg.isEmpty()) return@withContext false
        val cmd = "rm -rf /data/data/$safePkg/cache/* /data/data/$safePkg/code_cache/* /data/data/$safePkg/app_webview/Default/Cache/* /data/data/$safePkg/app_webview/Default/GPUCache/* /data/data/$safePkg/app_webview/Default/'Code Cache'/*"
        execSu(cmd).isSuccess
    }

    suspend fun restoreOriginalSystemSettings(): String = withContext(Dispatchers.IO) {
        val restored = mutableListOf<String>()
        prefs.getString(KEY_BACKUP_TZ, null)?.let { oldTz ->
            if (oldTz.isNotBlank()) {
                val quoted = shellEscapeArg(oldTz)
                execSu("setprop persist.sys.timezone $quoted && cmd alarm set-timezone $quoted 2>/dev/null || true")
                restored.add("TZ=$oldTz")
                prefs.edit().remove(KEY_BACKUP_TZ).apply()
            }
        }
        cleanupFirewallRules()
        restored.add("Firewall cleaned")
        restored.joinToString(", ")
    }

    suspend fun runSafeDiagnostic(command: String): String = withContext(Dispatchers.IO) {
        val trimmed = command.trim()
        val allowedPrefixes = listOf("id", "getprop", "uname", "date", "dumpsys deviceidle", "iptables -L", "ip6tables -L")
        if (allowedPrefixes.none { trimmed.startsWith(it) }) {
            return@withContext "Blocked: Only read-only diagnostic root commands are permitted."
        }
        val res = execSu(trimmed)
        res.stdout.ifEmpty { res.stderr.ifEmpty { res.errorMessage.ifEmpty { "Exit ${res.exitCode}" } } }
    }

    suspend fun execSu(command: String, timeoutMs: Long = 8_000L): CommandExecutionResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        var process: java.lang.Process? = null
        try {
            process = ProcessBuilder("su", "-c", command).start()
            val proc = process
            val timedResult = withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val outDeferred = async(Dispatchers.IO) {
                        InputStreamReader(proc.inputStream).use { it.readText() }
                    }
                    val errDeferred = async(Dispatchers.IO) {
                        InputStreamReader(proc.errorStream).use { it.readText() }
                    }
                    val exitCode = proc.waitFor()
                    val stdout = LogSanitizer.sanitize(outDeferred.await())
                    val stderr = LogSanitizer.sanitize(errDeferred.await())
                    CommandExecutionResult(
                        exitCode = exitCode,
                        stdout = stdout,
                        stderr = stderr,
                        modeUsed = ExecutionMode.ROOT,
                        errorMessage = if (exitCode == 0) "" else stderr.trim().ifEmpty { "su exited with code $exitCode" },
                        latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                    )
                }
            }
            if (timedResult != null) {
                timedResult
            } else {
                proc.destroyForcibly()
                CommandExecutionResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "",
                    modeUsed = ExecutionMode.ROOT,
                    errorMessage = "Root command timed out after ${timeoutMs}ms",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
        } catch (ex: Exception) {
            CommandExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "",
                modeUsed = ExecutionMode.ROOT,
                errorMessage = LogSanitizer.sanitize(ex.message ?: "su execution failed"),
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
        } finally {
            runCatching { process?.inputStream?.close() }
            runCatching { process?.errorStream?.close() }
            runCatching { process?.outputStream?.close() }
            runCatching { process?.destroy() }
        }
    }

    companion object {
        private const val KEY_BACKUP_TZ = "original_timezone"
    }
}
