package com.example.shizuku

import android.os.Process
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

class ShizukuProbeUserService : IShizukuProbeService.Stub() {
    override fun runVerificationProbe(): String {
        val start = System.currentTimeMillis()
        val uid = Process.myUid()
        val idOut = exec("id")
        val releaseOut = exec("getprop ro.build.version.release").trim()
        val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        return "uid=$uid\n${idOut.trim()}\nandroid=$releaseOut\nlatency_ms=$latency\nAUTOPILOT_IPC_OK"
    }

    override fun execShellCommand(command: String): String {
        val safe = command.trim()
        if (safe.isEmpty()) return "ERR: Empty command"
        return exec(safe)
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun exec(cmd: String): String {
        var process: java.lang.Process? = null
        return try {
            process = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val out = InputStreamReader(process.inputStream).use { it.readText() }
            val finished = process.waitFor(6, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return "ERR: Command timed out in UID 2000 UserService"
            }
            out
        } catch (ex: Exception) {
            "ERR: ${ex.message ?: ex.javaClass.simpleName}"
        } finally {
            runCatching { process?.inputStream?.close() }
            runCatching { process?.outputStream?.close() }
            runCatching { process?.destroy() }
        }
    }
}
