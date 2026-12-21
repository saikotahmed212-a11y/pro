package com.example.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class ExitIpInfo(
    val ip: String,
    val countryCode: String,
    val timezone: String,
    val isp: String,
    val latencyMs: Long,
)

data class RotationResult(
    val success: Boolean,
    val statusCode: Int,
    val retryAfterSeconds: Int = 0,
    val message: String,
)

class ProxyHealthChecker(
    private val dohResolver: DohResolver,
) {
    suspend fun probeBaselineDirectIp(): ExitIpInfo? = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder()
            .dns(dohResolver.buildOkHttpDns())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        queryIpEndpoint(client)
    }

    suspend fun probeExitIpViaLocalBridge(localPort: Int): ExitIpInfo? = withContext(Dispatchers.IO) {
        if (localPort <= 0) return@withContext null
        val client = OkHttpClient.Builder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", localPort)))
            .dns(LoopbackOnlyDns)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
        queryIpEndpoint(client)
    }

    suspend fun testUpstreamProxy(config: UpstreamProxyConfig): ExitIpInfo? = withContext(Dispatchers.IO) {
        val proxyType = when (config.protocol) {
            ProxyProtocol.SOCKS5 -> Proxy.Type.SOCKS
            ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> Proxy.Type.HTTP
        }
        val builder = OkHttpClient.Builder()
            .proxy(Proxy(proxyType, InetSocketAddress(config.host, config.port)))
            .dns(dohResolver.buildOkHttpDns())
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
        if (config.protocol != ProxyProtocol.SOCKS5 && config.username.isNotEmpty()) {
            val credential = Credentials.basic(config.username, config.password)
            builder.proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) return@proxyAuthenticator null
                response.request.newBuilder()
                    .header("Proxy-Authorization", credential)
                    .build()
            }
        }
        queryIpEndpoint(builder.build())
    }

    suspend fun echoXRequestedWithViaBridge(localPort: Int): String? = withContext(Dispatchers.IO) {
        if (localPort <= 0) return@withContext null
        return@withContext runCatching {
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", localPort)))
                .dns(LoopbackOnlyDns)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url("https://httpbin.org/headers")
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()
    }

    suspend fun triggerRotationLink(
        url: String,
        method: String,
        directTrigger: Boolean,
        localBridgePort: Int,
    ): RotationResult = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty() || (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://"))) {
            return@withContext RotationResult(false, 0, message = "Invalid rotation URL")
        }
        val builder = OkHttpClient.Builder()
            .dns(if (directTrigger) dohResolver.buildOkHttpDns() else LoopbackOnlyDns)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
        if (!directTrigger && localBridgePort > 0) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", localBridgePort)))
        }
        val client = builder.build()

        var attempt = 0
        val backoffMs = listOf(1000L, 2500L, 5000L, 10000L)
        while (attempt < 4) {
            val reqBuilder = Request.Builder().url(cleanUrl)
            if (method.equals("POST", ignoreCase = true)) {
                reqBuilder.post("".toRequestBody(null))
            } else {
                reqBuilder.get()
            }
            val result = runCatching {
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    val code = resp.code
                    val bodyStr = resp.body?.string().orEmpty()
                    when {
                        code in 200..299 -> RotationResult(true, code, message = "Rotation triggered (HTTP $code)")
                        code == 429 -> {
                            val headerWait = resp.header("Retry-After")?.toIntOrNull() ?: 0
                            val jsonWait = runCatching {
                                if (bodyStr.startsWith("{")) JSONObject(bodyStr).optInt("retry_after", 0) else 0
                            }.getOrDefault(0)
                            val totalWait = maxOf(headerWait, jsonWait) + 5
                            RotationResult(false, 429, totalWait, "Rate limited (429) — retry in ${totalWait}s")
                        }
                        code == 502 || code == 504 -> {
                            RotationResult(false, code, message = "Gateway $code (attempt ${attempt + 1}/4)")
                        }
                        else -> RotationResult(false, code, message = "Rotation HTTP $code")
                    }
                }
            }.getOrElse { err ->
                RotationResult(false, 0, message = err.message ?: err.javaClass.simpleName)
            }
            if (result.success || result.statusCode == 429 || (result.statusCode != 502 && result.statusCode != 504)) {
                return@withContext result
            }
            attempt++
            if (attempt < 4) delay(backoffMs[attempt - 1])
        }
        RotationResult(false, 504, message = "Rotation failed after 4 retries")
    }

    private fun queryIpEndpoint(client: OkHttpClient): ExitIpInfo? {
        val start = System.currentTimeMillis()
        val urls = listOf(
            "https://ipwho.is/",
            "https://ipinfo.io/json",
        )
        for (url in urls) {
            val info = runCatching {
                val req = Request.Builder().url(url).header("Accept", "application/json").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val raw = resp.body?.string().orEmpty()
                    val json = JSONObject(raw)
                    val ip = json.optString("ip").trim()
                    if (ip.isEmpty()) return@use null
                    val country = json.optString("country_code").ifEmpty { json.optString("country") }
                    val tz = when (val tzVal = json.opt("timezone")) {
                        is JSONObject -> tzVal.optString("id")
                        is String -> tzVal
                        else -> ""
                    }
                    val isp = when (val conn = json.opt("connection")) {
                        is JSONObject -> conn.optString("isp").ifEmpty { conn.optString("org") }
                        else -> json.optString("org")
                    }
                    ExitIpInfo(
                        ip = ip,
                        countryCode = country.uppercase(),
                        timezone = tz,
                        isp = isp,
                        latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                    )
                }
            }.getOrNull()
            if (info != null) return info
        }
        return null
    }
}
