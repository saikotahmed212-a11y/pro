package com.example.privilege

import android.content.Context
import android.os.Build
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

data class PrivilegeCheckResult(
    val available: Boolean,
    val uid: String = "",
    val androidRelease: String = Build.VERSION.RELEASE ?: "",
    val proofOutput: String = "",
    val latencyMs: Long = 0L,
    val checkedAtMs: Long = System.currentTimeMillis(),
)

class RootCommandExecutor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("autopilot_root_backups", Context.MODE_PRIVATE)
    private val appUid: Int = Process.myUid()

    suspend fun verifyRoot(): PrivilegeCheckResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val result = execSu("id; getprop ro.build.version.release; echo AUTOPILOT_ROOT_OK")
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        val ok = result.output.contains("AUTOPILOT_ROOT_OK") && result.output.contains("uid=0")
        PrivilegeCheckResult(
            available = ok,
            uid = if (ok) "UID 0 (Root)" else "Not available",
            proofOutput = result.output.trim().ifEmpty { result.error.trim().ifEmpty { "No su binary detected" } },
            latencyMs = elapsed,
        )
    }

    suspend fun applySystemTimezone(timezoneId: String): Boolean = withContext(Dispatchers.IO) {
        if (timezoneId.isBlank() || !timezoneId.matches(Regex("[A-Za-z0-9_/+\\-]+"))) return@withContext false
        if (!prefs.contains(KEY_BACKUP_TZ)) {
            val current = execSu("getprop persist.sys.timezone").output.trim()
            if (current.isNotEmpty()) prefs.edit().putString(KEY_BACKUP_TZ, current).apply()
        }
        val cmd = "setprop persist.sys.timezone '$timezoneId' && cmd alarm set-timezone '$timezoneId' 2>/dev/null || service call alarm 3 s16 '$timezoneId'"
        execSu(cmd).exitCode == 0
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
        execSu(script).exitCode == 0
    }

    suspend fun cleanupFirewallRules(): Boolean = withContext(Dispatchers.IO) {
        val chain = "AUTOPILOT_V7_$appUid"
        val script = buildString {
            append("iptables -D OUTPUT -m owner --uid-owner $appUid -j $chain 2>/dev/null || true; ")
            append("iptables -F $chain 2>/dev/null || true; ")
            append("iptables -X $chain 2>/dev/null || true; ")
            append("ip6tables -D OUTPUT -m owner --uid-owner $appUid -j DROP 2>/dev/null || true")
        }
        execSu(script).exitCode == 0
    }

    suspend fun allowDozeAndBackground(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val safePkg = packageName.replace(Regex("[^A-Za-z0-9._]"), "")
        val cmd = "dumpsys deviceidle whitelist +$safePkg && appops set $safePkg RUN_ANY_IN_BACKGROUND allow"
        execSu(cmd).exitCode == 0
    }

    suspend fun deepCleanAppCache(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val safePkg = packageName.replace(Regex("[^A-Za-z0-9._]"), "")
        val cmd = "rm -rf /data/data/$safePkg/cache/* /data/data/$safePkg/code_cache/* /data/data/$safePkg/app_webview/Default/Cache/* /data/data/$safePkg/app_webview/Default/GPUCache/* /data/data/$safePkg/app_webview/Default/'Code Cache'/*"
        execSu(cmd).exitCode == 0
    }

    suspend fun restoreOriginalSystemSettings(): String = withContext(Dispatchers.IO) {
        val restored = mutableListOf<String>()
        prefs.getString(KEY_BACKUP_TZ, null)?.let { oldTz ->
            if (oldTz.isNotBlank()) {
                execSu("setprop persist.sys.timezone '$oldTz' && cmd alarm set-timezone '$oldTz' 2>/dev/null || true")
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
        res.output.ifEmpty { res.error.ifEmpty { "Exit ${res.exitCode}" } }
    }

    private data class ShellResult(val exitCode: Int, val output: String, val error: String)

    private fun execSu(command: String): ShellResult {
        return runCatching {
            val process = ProcessBuilder("su", "-c", command).start()
            val out = BufferedReader(InputStreamReader(process.inputStream)).readText()
            val err = BufferedReader(InputStreamReader(process.errorStream)).readText()
            val code = process.waitFor()
            ShellResult(code, out, err)
        }.getOrElse { ex ->
            ShellResult(-1, "", ex.message ?: "su execution failed")
        }
    }

    companion object {
        private const val KEY_BACKUP_TZ = "original_timezone"
    }
}
