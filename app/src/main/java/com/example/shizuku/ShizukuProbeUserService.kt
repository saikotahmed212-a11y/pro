package com.example.shizuku

import android.os.Process
import java.io.BufferedReader
import java.io.InputStreamReader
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
        if (safe.isEmpty()) return "Empty command"
        return exec(safe)
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun exec(cmd: String): String {
        return runCatching {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val out = BufferedReader(InputStreamReader(p.inputStream)).readText()
            p.waitFor()
            out
        }.getOrElse { ex ->
            "ERR: ${ex.message ?: ex.javaClass.simpleName}"
        }
    }
}
