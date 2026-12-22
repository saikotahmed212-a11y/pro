package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.stealth.DevicePoolFilter
import com.example.stealth.DeviceProfile
import java.text.Normalizer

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
        val seen = LinkedHashSet<String>()
        val result = ArrayList<String>()
        for (raw in type.defaultKeywords + customKeywords) {
            val clean = normalizeKeywordDisplay(raw)
            if (clean.isEmpty()) continue
            val key = normalizeKeywordKey(clean)
            if (seen.add(key)) {
                result.add(clean)
            }
        }
        return result
    }
}

fun normalizeKeywordDisplay(raw: String): String {
    val stripped = raw
        .replace("\u200B", "")
        .replace("\u200C", "")
        .replace("\u200D", "")
        .replace("\uFEFF", "")
    return Normalizer.normalize(stripped, Normalizer.Form.NFC)
        .replace(Regex("\\s+"), " ")
        .trim()
}

fun normalizeKeywordKey(raw: String): String =
    normalizeKeywordDisplay(raw).lowercase()

fun parseStepDurationSeconds(param: String): Int? {
    val trimmed = param.trim()
    if (trimmed.isEmpty()) return null
    val match = Regex("(\\d+)\\s*s?$", RegexOption.IGNORE_CASE).find(trimmed) ?: return null
    return match.groupValues[1].toIntOrNull()?.coerceIn(1, 600)
}

data class AutomationStepItem(
    val id: String,
    val action: String, // Open URL, Scroll, Click CTA, Wait, Extract Data, Custom JS
    val label: String,
    val param: String = "",
    val optional: Boolean = false,
    val enabled: Boolean = true,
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
    val refreshSeconds: Int = 80,
    val scrollSeconds: Int = 10,
    val dwellSeconds: Int = 60,
    val autoSyncRefreshFloor: Boolean = true,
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
) {
    fun effectiveScrollSeconds(): Int {
        val scrollStep = steps.firstOrNull { it.enabled && it.action == "Scroll" }
        return scrollStep?.let { parseStepDurationSeconds(it.param) }?.coerceIn(3, 120)
            ?: scrollSeconds.coerceIn(3, 120)
    }

    fun effectiveDwellSeconds(): Int {
        val waitStep = steps.firstOrNull { it.enabled && it.action == "Wait" }
        return waitStep?.let { parseStepDurationSeconds(it.param) }?.coerceIn(5, 300)
            ?: dwellSeconds.coerceIn(5, 300)
    }

    fun scrollPlusDwellSeconds(): Int {
        val hasScroll = steps.none { it.action == "Scroll" } || steps.any { it.enabled && it.action == "Scroll" }
        val hasWait = steps.none { it.action == "Wait" } || steps.any { it.enabled && it.action == "Wait" }
        val s = if (hasScroll && mode != AutomationMode.MONITOR_EXTRACT && mode != AutomationMode.AUTO_CLICK) effectiveScrollSeconds() else 0
        val w = if (hasWait) effectiveDwellSeconds() else 0
        return s + w
    }

    fun estimateCycleSeconds(): Int {
        val enabledSteps = steps.filter { it.enabled }
        if (enabledSteps.isEmpty()) return scrollPlusDwellSeconds() + 5
        var total = 0
        for (step in enabledSteps) {
            total += when (step.action) {
                "Open URL" -> 3
                "Scroll" -> parseStepDurationSeconds(step.param) ?: scrollSeconds
                "Click CTA" -> 4
                "Wait" -> parseStepDurationSeconds(step.param) ?: dwellSeconds
                "Extract Data" -> 1
                "Custom JS" -> 1
                else -> 2
            }
        }
        return maxOf(total + 2, scrollPlusDwellSeconds() + 5)
    }
}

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

enum class TabCyclePhase(val label: String) {
    IDLE("Idle"),
    LOADING("Loading"),
    SCROLLING("Scrolling"),
    SCANNING_CTA("Scanning CTA"),
    DWELLING("Dwelling"),
    RETURNING("Returning"),
    EXTRACTING("Extracting"),
    COOLDOWN("Cooldown"),
    CHALLENGE("Challenge"),
    STOPPED("Stopped"),
}

data class AutomationTabState(
    val tabIndex: Int, // 1..100
    val url: String,
    val status: TabStatus = TabStatus.QUEUED,
    val cyclePhase: TabCyclePhase = TabCyclePhase.IDLE,
    val dwellRemainingSec: Int = 0,
    val originalUrl: String = url,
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
        description = "Eased human scroll, Shadow DOM & iframe CTA scan, safe auto-click + 60s dwell",
        steps = listOf(
            AutomationStepItem("s1", "Open URL", "Open Target URL", ""),
            AutomationStepItem("s2", "Scroll", "Human Eased Scroll", "10s"),
            AutomationStepItem("s3", "Click CTA", "Scan & Click CTA Buckets", "EN + BN"),
            AutomationStepItem("s4", "Wait", "Dwell & Auto-Return", "60s"),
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
            AutomationStepItem("a3", "Wait", "Post-Click Dwell", "60s"),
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
            AutomationStepItem("d3", "Wait", "Read Pause", "60s"),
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
            AutomationStepItem("e2", "Scroll", "Explore Page", "10s"),
            AutomationStepItem("e3", "Click CTA", "Click Explore/See Offer", "EN + BN"),
            AutomationStepItem("e4", "Wait", "Dwell on Destination", "60s"),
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
            AutomationStepItem("m3", "Wait", "Dwell & Auto-Return", "30s"),
        ),
    ),
)
