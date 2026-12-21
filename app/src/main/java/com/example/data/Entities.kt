package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.stealth.DevicePoolFilter
import com.example.stealth.DeviceProfile

@Entity(tableName = "proxy_nodes")
data class ProxyNodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val label: String,
    val protocol: String, // SOCKS5, HTTP, HTTPS
    val host: String,
    val port: Int,
    val username: String = "",
    val encryptedPassword: String = "",
    val udpOverSocks5: Boolean = false,
    val encryptedRotationUrl: String = "",
    val rotationMethod: String = "POST",
    val rotationIntervalSec: Int = 185,
    val lastExitIp: String = "",
    val lastCountryCode: String = "",
    val lastTimezone: String = "",
    val lastLatencyMs: Long = 0L,
    val lastStatus: String = "Untested",
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val targetUrls: String,
    val mode: String,
    val tabCount: Int,
    val concurrentPool: Int,
    val timeLabel: String,
    val repeatRule: String,
    val enabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "history_entries")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val targetUrls: String,
    val mode: String,
    val totalTabs: Int,
    val roundsCompleted: Int,
    val ctaClicksCount: Int,
    val durationSec: Long,
    val status: String, // Completed, Paused, Stopped, Challenge
    val timestampMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "activity_logs")
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val detail: String,
    val level: String = "INFO", // INFO, SUCCESS, WARN, ERROR, CLICK
    val timestampMs: Long = System.currentTimeMillis(),
)

enum class AutomationMode(val label: String) {
    AUTO_AGENT("Auto Agent"),
    AUTO_CLICK("Auto-Click"),
    DEEP_READ("Deep Read"),
    SEARCH_EXPLORE("Search & Explore"),
    MONITOR_EXTRACT("Monitor & Extract"),
    CUSTOM_JS("Custom JS"),
}

enum class CtaBucketType(val title: String, val defaultKeywords: List<String>) {
    DOWNLOAD(
        title = "Download",
        defaultKeywords = listOf(
            "download", "free download", "get app", "install", "download now", "apk", "pdf",
            "ডাউনলোড", "ডাউনলোড করুন", "ফ্রি ডাউনলোড",
        ),
    ),
    GET_OFFER(
        title = "Get Offer",
        defaultKeywords = listOf(
            "get offer", "claim offer", "view deal", "see offer", "unlock", "grab deal", "special offer",
            "অফার", "সংগ্রহ করুন", "এখনি সংগ্রহ করুন", "অফার দেখুন",
        ),
    ),
    GET_STARTED(
        title = "Get Started",
        defaultKeywords = listOf(
            "get started", "start now", "try free", "sign up", "learn more", "continue", "explore", "next",
            "শুরু করুন", "দেখুন", "প্যাকেজের ভেতরে কী কী আছে দেখুন", "এগিয়ে যান",
        ),
    ),
    BUY_GUARDED(
        title = "Buy (Guarded)",
        defaultKeywords = listOf(
            "buy", "buy now", "order", "pricing", "shop now", "add to cart",
            "এখনি কিনুন", "অর্ডার", "অর্ডার করুন",
        ),
    ),
}

data class CtaBucketConfig(
    val type: CtaBucketType,
    val enabled: Boolean = true,
    val customKeywords: List<String> = emptyList(),
) {
    fun allActiveKeywords(): List<String> {
        if (!enabled) return emptyList()
        return (type.defaultKeywords + customKeywords)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
}

data class AutomationStepItem(
    val id: String,
    val action: String, // Open URL, Scroll, Click CTA, Wait, Extract Data, Custom JS
    val label: String,
    val param: String = "",
    val optional: Boolean = false,
)

data class AutomationPreset(
    val id: String,
    val name: String,
    val mode: AutomationMode,
    val description: String,
    val steps: List<AutomationStepItem>,
)

data class AutomationConfig(
    val targetUrlsRaw: String = "https://example.com",
    val mode: AutomationMode = AutomationMode.AUTO_AGENT,
    val customJs: String = "// Runs after document_start stealth\nconsole.log('AutoPilot v7 ready');",
    val tabCount: Int = 4,
    val concurrentPool: Int = 4,
    val refreshSeconds: Int = 30,
    val scrollSeconds: Int = 10,
    val dwellSeconds: Int = 5,
    val devicePoolFilter: DevicePoolFilter = DevicePoolFilter.MIXED_AUTO,
    val useProxyIfConnected: Boolean = true,
    val autoRotateOnRound: Boolean = false,
    val canvasAudioNoiseEnabled: Boolean = true,
    val blockWidevineDrm: Boolean = true,
    val keepPageVisible: Boolean = true,
    val strictFullRoundBarrierWipe: Boolean = true,
    val checkoutSafetyGuard: Boolean = true,
    val pauseOnCaptcha: Boolean = true,
    val strictKillSwitch: Boolean = true,
    val blockHomeCountry: Boolean = true,
    val mixedContentBlock: Boolean = true,
    val lowMemoryPause: Boolean = true,
    val rootSystemTzSync: Boolean = false,
    val rootFirewallKillSwitch: Boolean = false,
    val roundsLimit: Int = 0, // 0 = unlimited
    val timeLimitMinutes: Int = 0,
    val steps: List<AutomationStepItem> = defaultAutomationPresets().first().steps,
    val ctaBuckets: List<CtaBucketConfig> = CtaBucketType.entries.map {
        CtaBucketConfig(type = it, enabled = it != CtaBucketType.BUY_GUARDED)
    },
    val extraStepKeywords: List<String> = emptyList(),
)

enum class TabStatus(val label: String) {
    QUEUED("Queued"),
    LOADING("Loading"),
    LIVE("Live"),
    CLICKING("CTA Click"),
    PAUSED("Paused"),
    CHALLENGE("Challenge"),
    CLEARING_CACHE("Clearing Cache"),
    STOPPED("Stopped"),
}

data class AutomationTabState(
    val tabIndex: Int, // 1..100
    val url: String,
    val status: TabStatus = TabStatus.QUEUED,
    val loadTimeMs: Long = 0L,
    val uptimeSec: Long = 0L,
    val refreshes: Int = 0,
    val scrolls: Int = 0,
    val ctaClicks: Int = 0,
    val lastClickedLabel: String = "",
    val lastAgentNote: String = "Ready",
    val profile: DeviceProfile,
    val exitIp: String = "",
    val countryCode: String = "",
    val timezone: String = "",
    val locale: String = "en-US",
    val lastCacheClearedMb: Double = 0.0,
)

fun defaultAutomationPresets(): List<AutomationPreset> = listOf(
    AutomationPreset(
        id = "full_auto",
        name = "Full Auto Agent",
        mode = AutomationMode.AUTO_AGENT,
        description = "Eased human scroll, Shadow DOM & iframe CTA scan, safe auto-click + dwell",
        steps = listOf(
            AutomationStepItem("s1", "Open URL", "Open Target URL", ""),
            AutomationStepItem("s2", "Scroll", "Human Eased Scroll", "10s"),
            AutomationStepItem("s3", "Click CTA", "Scan & Click CTA Buckets", "EN + BN"),
            AutomationStepItem("s4", "Wait", "Dwell & Auto-Return", "5s"),
            AutomationStepItem("s5", "Extract Data", "Extract Title & CTAs", "title,links"),
        ),
    ),
    AutomationPreset(
        id = "auto_click",
        name = "Auto-Click Flow",
        mode = AutomationMode.AUTO_CLICK,
        description = "Priority CTA matching for Download, Get Offer, Get Started & custom buttons",
        steps = listOf(
            AutomationStepItem("a1", "Open URL", "Open Target URL", ""),
            AutomationStepItem("a2", "Click CTA", "Immediate CTA Scan", "ShadowDOM+iframe"),
            AutomationStepItem("a3", "Wait", "Post-Click Dwell", "6s"),
        ),
    ),
    AutomationPreset(
        id = "deep_read",
        name = "Deep Read Flow",
        mode = AutomationMode.DEEP_READ,
        description = "Slow paced scroll with micro-pauses, occasional scroll-back-up, high dwell",
        steps = listOf(
            AutomationStepItem("d1", "Open URL", "Open Article", ""),
            AutomationStepItem("d2", "Scroll", "Deep Read Scroll", "18s"),
            AutomationStepItem("d3", "Wait", "Read Pause", "8s"),
            AutomationStepItem("d4", "Click CTA", "Safe Next/Learn More", "optional", optional = true),
        ),
    ),
    AutomationPreset(
        id = "search_explore",
        name = "Search & Explore",
        mode = AutomationMode.SEARCH_EXPLORE,
        description = "Explores navigation links, menus, and safe offer/started buttons",
        steps = listOf(
            AutomationStepItem("e1", "Open URL", "Open Hub URL", ""),
            AutomationStepItem("e2", "Scroll", "Explore Page", "8s"),
            AutomationStepItem("e3", "Click CTA", "Click Explore/See Offer", "EN + BN"),
            AutomationStepItem("e4", "Wait", "Dwell on Destination", "5s"),
        ),
    ),
    AutomationPreset(
        id = "monitor_extract",
        name = "Monitor & Extract",
        mode = AutomationMode.MONITOR_EXTRACT,
        description = "Monitors page state, extracts titles/CTAs, and detects challenge iframes",
        steps = listOf(
            AutomationStepItem("m1", "Open URL", "Open Monitored URL", ""),
            AutomationStepItem("m2", "Extract Data", "Snapshot DOM & CTAs", "json"),
            AutomationStepItem("m3", "Wait", "Refresh Interval", "30s"),
        ),
    ),
)
