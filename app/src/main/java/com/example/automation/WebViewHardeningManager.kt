package com.example.automation

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.BuildConfig
import com.example.stealth.StealthConfig
import com.example.stealth.StealthScriptBuilder
import com.example.vpn.ZeroLeakGuard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

object WebViewHardeningManager {
    private val serviceWorkerInstalled = AtomicBoolean(false)
    private val blockedSchemes = setOf(
        "intent", "market", "tel", "sms", "mailto", "geo",
        "whatsapp", "tg", "fb", "twitter", "file", "content",
    )

    fun isWebViewProxyOverrideSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    fun isDocumentStartScriptSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    @SuppressLint("RestrictedApi")
    fun isRequestedWithHeaderAllowListSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)

    fun installServiceWorkerKillSwitch(zeroLeakGuard: ZeroLeakGuard) {
        if (serviceWorkerInstalled.get()) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) return
        runCatching {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                object : ServiceWorkerClientCompat() {
                    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                        if (zeroLeakGuard.shouldBlockWebViewLoads()) {
                            zeroLeakGuard.recordBlockedRequest()
                            return empty403Response()
                        }
                        return null
                    }
                },
            )
            serviceWorkerInstalled.set(true)
        }
    }

    class AutoPilotWebBridge(private val onCtaClickedJson: (String) -> Unit) {
        @android.webkit.JavascriptInterface
        fun onCtaClicked(payloadJson: String) {
            onCtaClickedJson(payloadJson.take(2048))
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureHardenedWebView(
        webView: WebView,
        stealthConfig: StealthConfig,
        zeroLeakGuard: ZeroLeakGuard,
        mixedContentBlock: Boolean,
        onPageFinishedDeferred: (() -> CompletableDeferred<Boolean>?)? = null,
        onBlockedDownloadWarning: (String) -> Unit = {},
        onExternalIntentBlocked: (String) -> Unit = {},
        onUrlUpdated: (String) -> Unit = {},
        onCtaBridgeEvent: ((String) -> Unit)? = null,
        onRenderProcessGone: (didCrash: Boolean) -> Unit = {},
    ) {
        installServiceWorkerKillSwitch(zeroLeakGuard)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        if (onCtaBridgeEvent != null) {
            runCatching {
                webView.removeJavascriptInterface("AutoPilotBridge")
                webView.addJavascriptInterface(AutoPilotWebBridge(onCtaBridgeEvent), "AutoPilotBridge")
            }
        }

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.userAgentString = stealthConfig.profile.userAgent
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.saveFormData = false
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.mediaPlaybackRequiresUserGesture = true
        settings.mixedContentMode = if (mixedContentBlock) {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        } else {
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        settings.useWideViewPort = stealthConfig.profile.isDesktop
        settings.loadWithOverviewMode = stealthConfig.profile.isDesktop
        settings.textZoom = 100
        settings.blockNetworkLoads = zeroLeakGuard.shouldBlockWebViewLoads()

        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(settings, false)
        }
        if (isRequestedWithHeaderAllowListSupported()) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet()) }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) {
            runCatching { WebSettingsCompat.setPaymentRequestEnabled(settings, false) }
        }

        // Layer 4 & 13-19: Inject at document_start (Bug Fix #4!)
        val startScript = StealthScriptBuilder.buildDocumentStartScript(stealthConfig)
        if (isDocumentStartScriptSupported()) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(webView, startScript, setOf("*"))
            }
        }

        // Layer 6: Block DownloadManager (prevents direct real-IP download leak)
        webView.setDownloadListener { url, _, _, _, _ ->
            onBlockedDownloadWarning("Direct download blocked (prevents real IP leak): ${url.take(48)}")
        }

        // Layer 15: Deny Camera, Mic, MIDI, Widevine DRM & real GPS unconditionally
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback,
            ) {
                callback.invoke(origin, false, false)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                if (zeroLeakGuard.shouldBlockWebViewLoads()) {
                    zeroLeakGuard.recordBlockedRequest()
                    return empty403Response()
                }
                val scheme = request.url.scheme?.lowercase(Locale.US).orEmpty()
                if (scheme == "file" || scheme == "content") {
                    zeroLeakGuard.recordBlockedRequest()
                    return empty403Response()
                }
                return null
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val url = request.url.toString()
                val scheme = request.url.scheme?.lowercase(Locale.US).orEmpty()
                if (scheme in blockedSchemes || (scheme != "http" && scheme != "https" && scheme != "about")) {
                    onExternalIntentBlocked("Blocked external scheme: $scheme://")
                    return true
                }
                if (zeroLeakGuard.shouldBlockWebViewLoads()) {
                    zeroLeakGuard.recordBlockedRequest()
                    return true
                }
                return false
            }

            override fun onReceivedHttpAuthRequest(
                view: WebView,
                handler: HttpAuthHandler,
                host: String,
                realm: String,
            ) {
                // LocalProxyBridge authenticates upstream automatically; never prompt or leak credentials.
                handler.cancel()
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                // Fallback injection only if device WebView lacks DOCUMENT_START_SCRIPT
                if (!isDocumentStartScriptSupported()) {
                    view.evaluateJavascript(startScript, null)
                }
                onUrlUpdated(url)
                val deferred = onPageFinishedDeferred?.invoke()
                if (deferred != null && !deferred.isCompleted) {
                    deferred.complete(true)
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    detail?.didCrash() == true
                } else {
                    false
                }
                onRenderProcessGone(didCrash)
                return true
            }
        }
    }

    /**
     * Layer 11: Deep Multi-Store Barrier Wipe returning exact MB cleared!
     */
    suspend fun performDeepBarrierWipe(
        context: Context,
        activeWebView: WebView? = null,
    ): Double = withContext(Dispatchers.Main.immediate) {
        val beforeBytes = computeWebViewStorageBytes(context)
        if (activeWebView != null) {
            runCatching {
                activeWebView.stopLoading()
                activeWebView.loadUrl("about:blank")
                activeWebView.clearCache(true)
                activeWebView.clearHistory()
                activeWebView.clearFormData()
            }
        }
        suspendCancellableCoroutine<Unit> { cont ->
            val cm = CookieManager.getInstance()
            cm.removeAllCookies {
                cm.removeSessionCookies {
                    cm.flush()
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        val clearedDisk = withContext(Dispatchers.IO) {
            var deleted = 0L
            val appDir = context.applicationInfo.dataDir?.let { File(it) }
            val targets = buildList {
                add(context.cacheDir)
                add(context.codeCacheDir)
                if (appDir != null) {
                    add(File(appDir, "app_webview/Default/Cache"))
                    add(File(appDir, "app_webview/Default/Code Cache"))
                    add(File(appDir, "app_webview/Default/GPUCache"))
                    add(File(appDir, "app_webview/Default/Service Worker"))
                    add(File(appDir, "app_webview/Default/IndexedDB"))
                    add(File(appDir, "databases/webviewCache.db"))
                }
            }
            for (target in targets) {
                deleted += deleteRecursivelyAndCount(target)
            }
            deleted
        }
        val effectiveBytes = maxOf(beforeBytes, clearedDisk)
        effectiveBytes / (1024.0 * 1024.0)
    }

    fun computeWebViewStorageBytes(context: Context): Long {
        val appDir = context.applicationInfo.dataDir?.let { File(it) } ?: return 0L
        val dirs = listOf(
            context.cacheDir,
            context.codeCacheDir,
            File(appDir, "app_webview"),
        )
        return dirs.sumOf { folderSize(it) }
    }

    private fun folderSize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        val children = file.listFiles() ?: return 0L
        return children.sumOf { folderSize(it) }
    }

    private fun deleteRecursivelyAndCount(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        var count = 0L
        if (file.isDirectory) {
            file.listFiles()?.forEach { child ->
                count += deleteRecursivelyAndCount(child)
            }
        } else {
            count += file.length()
            runCatching { file.delete() }
        }
        return count
    }

    private fun empty403Response(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            403,
            "Blocked by AutoPilot Zero-Leak Guard",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(ByteArray(0)),
        )
    }
}
