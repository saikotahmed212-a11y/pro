package com.example.stealth

import java.security.SecureRandom
import java.util.LinkedList

enum class DevicePoolFilter(val label: String) {
    MIXED_AUTO("Mixed Auto (∞)"),
    WINDOWS("Windows"),
    MAC("Mac"),
    IPHONE("iPhone (iOS)"),
    ANDROID("Android"),
}

data class DeviceProfile(
    val signature: String,
    val family: String,
    val displayName: String,
    val osName: String,
    val browserName: String,
    val userAgent: String,
    val platform: String,
    val maxTouchPoints: Int,
    val screenWidth: Int,
    val screenHeight: Int,
    val devicePixelRatio: Double,
    val hardwareConcurrency: Int,
    val deviceMemoryGb: Int,
    val webglVendor: String,
    val webglRenderer: String,
    val webgpuVendor: String,
    val webgpuArch: String,
    val isDesktop: Boolean,
    val isSafariOrIos: Boolean,
    val isFirefox: Boolean,
    val sendWindowChrome: Boolean,
    val sendClientHints: Boolean,
    val secChUa: String,
    val secChUaFullVersionList: String,
    val secChUaMobile: String,
    val secChUaPlatform: String,
    val secChUaPlatformVersion: String,
    val orientationType: String,
    val roundSeed: Long,
)

class UnlimitedDeviceProfileGenerator {
    private val random = SecureRandom()
    private val recentSignatures = LinkedList<String>()
    private var lastFamily: String = ""
    var totalGenerated: Long = 0L
        private set

    fun nextProfile(filter: DevicePoolFilter = DevicePoolFilter.MIXED_AUTO): DeviceProfile {
        var attempt = 0
        while (attempt < 24) {
            val chosenFamily = pickFamily(filter)
            val candidate = when (chosenFamily) {
                "Windows" -> generateWindows()
                "Mac" -> generateMac()
                "iPhone" -> generateIphone()
                else -> generateAndroid()
            }
            if (!recentSignatures.contains(candidate.signature)) {
                recentSignatures.addLast(candidate.signature)
                while (recentSignatures.size > 500) recentSignatures.removeFirst()
                lastFamily = chosenFamily
                totalGenerated++
                return candidate
            }
            attempt++
        }
        val fallback = generateWindows()
        totalGenerated++
        lastFamily = "Windows"
        return fallback
    }

    private fun pickFamily(filter: DevicePoolFilter): String {
        return when (filter) {
            DevicePoolFilter.WINDOWS -> "Windows"
            DevicePoolFilter.MAC -> "Mac"
            DevicePoolFilter.IPHONE -> "iPhone"
            DevicePoolFilter.ANDROID -> "Android"
            DevicePoolFilter.MIXED_AUTO -> {
                // Weighted ~40% Windows, ~25% Mac, ~25% iPhone, ~10% strict NON-CONSECUTIVE Android
                val roll = random.nextInt(100)
                when {
                    roll < 40 -> "Windows"
                    roll < 65 -> "Mac"
                    roll < 90 -> "iPhone"
                    lastFamily != "Android" -> "Android"
                    else -> "Windows"
                }
            }
        }
    }

    private fun generateWindows(): DeviceProfile {
        val osPick = random.nextInt(100)
        val isWin81 = osPick < 5
        val isWin11 = osPick in 5..64
        val osLabel = when {
            isWin81 -> "Windows 8.1"
            isWin11 -> "Windows 11"
            else -> "Windows 10"
        }
        val ntVer = if (isWin81) "6.3" else "10.0"
        val chPlatformVer = when {
            isWin81 -> "\"6.3.0\""
            isWin11 -> listOf("\"15.0.0\"", "\"19.0.0\"").pick()
            else -> "\"10.0.0\""
        }
        val browserRoll = random.nextInt(100)
        val browser = when {
            browserRoll < 55 -> "Chrome"
            browserRoll < 80 -> "Edge"
            else -> "Firefox"
        }
        val major = when {
            isWin81 && browser == "Firefox" -> 115
            isWin81 -> 109
            browser == "Firefox" -> 158 + random.nextInt(5)
            else -> 154 + random.nextInt(6)
        }
        val build = if (isWin81) 5414 else (7000 + random.nextInt(900))
        val patch = random.nextInt(180)
        val fullVer = "$major.0.$build.$patch"
        val isFf = browser == "Firefox"
        val ua = when (browser) {
            "Chrome" -> "Mozilla/5.0 (Windows NT $ntVer; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
            "Edge" -> "Mozilla/5.0 (Windows NT $ntVer; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36 Edg/$major.0.0.0"
            else -> "Mozilla/5.0 (Windows NT $ntVer; Win64; x64; rv:$major.0) Gecko/20100101 Firefox/$major.0"
        }
        val screens = listOf(1920 to 1080, 1536 to 864, 1440 to 900, 1366 to 768, 2560 to 1440, 1280 to 720)
        val (w, h) = screens.pick()
        val dpr = listOf(1.0, 1.25, 1.5).pick()
        val cores = listOf(4, 6, 8, 12, 16).pick()
        val mem = listOf(8, 16, 32).pick()
        val gpu = listOf(
            Triple("Google Inc. (NVIDIA)", "ANGLE (NVIDIA, NVIDIA GeForce RTX 4070 Direct3D11 vs_5_0 ps_5_0, D3D11)", "nvidia" to "ada-lovelace"),
            Triple("Google Inc. (NVIDIA)", "ANGLE (NVIDIA, NVIDIA GeForce RTX 5070 Ti Direct3D11 vs_5_0 ps_5_0, D3D11)", "nvidia" to "blackwell"),
            Triple("Google Inc. (Intel)", "ANGLE (Intel, Intel(R) Iris(R) Xe Graphics Direct3D11 vs_5_0 ps_5_0, D3D11)", "intel" to "gen-12lp"),
            Triple("Google Inc. (Intel)", "ANGLE (Intel, Intel(R) Arc(TM) Graphics Direct3D11 vs_5_0 ps_5_0, D3D11)", "intel" to "xe-lpg"),
            Triple("Google Inc. (AMD)", "ANGLE (AMD, AMD Radeon RX 7800 XT Direct3D11 vs_5_0 ps_5_0, D3D11)", "amd" to "rdna-3"),
        ).pick()
        val brand = if (browser == "Edge") "Microsoft Edge" else "Google Chrome"
        val secCh = "\"Chromium\";v=\"$major\", \"$brand\";v=\"$major\", \"Not_A Brand\";v=\"24\""
        val secFull = "\"Chromium\";v=\"$fullVer\", \"$brand\";v=\"$fullVer\", \"Not_A Brand\";v=\"24.0.0.0\""
        val seed = random.nextLong()
        val sig = "Win|$osLabel|$browser|$fullVer|${w}x$h|${gpu.second}|$cores|$mem"
        return DeviceProfile(
            signature = sig,
            family = "Windows",
            displayName = "$osLabel • $browser $major",
            osName = osLabel,
            browserName = "$browser $major",
            userAgent = ua,
            platform = "Win32",
            maxTouchPoints = 0,
            screenWidth = w,
            screenHeight = h,
            devicePixelRatio = dpr,
            hardwareConcurrency = cores,
            deviceMemoryGb = mem,
            webglVendor = gpu.first,
            webglRenderer = gpu.second,
            webgpuVendor = gpu.third.first,
            webgpuArch = gpu.third.second,
            isDesktop = true,
            isSafariOrIos = false,
            isFirefox = isFf,
            sendWindowChrome = !isFf,
            sendClientHints = !isFf,
            secChUa = if (isFf) "" else secCh,
            secChUaFullVersionList = if (isFf) "" else secFull,
            secChUaMobile = if (isFf) "" else "?0",
            secChUaPlatform = if (isFf) "" else "\"Windows\"",
            secChUaPlatformVersion = if (isFf) "" else chPlatformVer,
            orientationType = "landscape-primary",
            roundSeed = seed,
        )
    }

    private fun generateMac(): DeviceProfile {
        val osPick = listOf("macOS 15 Sequoia" to "15.7", "macOS 26 Tahoe" to "26.2", "macOS 27 Golden Gate" to "27.1").pick()
        val chip = listOf("Apple M1", "Apple M2", "Apple M3 Pro", "Apple M4", "Apple M4 Pro").pick()
        val isSafari = random.nextInt(100) < 55
        val major = if (isSafari) listOf(18, 26, 27).pick() else (154 + random.nextInt(6))
        val minor = random.nextInt(4)
        val fullVer = "$major.0.${7000 + random.nextInt(900)}.${random.nextInt(150)}"
        val ua = if (isSafari) {
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/$major.$minor Safari/605.1.15"
        } else {
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
        }
        val (w, h) = listOf(1440 to 900, 1512 to 982, 1728 to 1117, 2560 to 1440).pick()
        val seed = random.nextLong()
        val bName = if (isSafari) "Safari $major.$minor" else "Chrome $major"
        val sig = "Mac|${osPick.first}|$chip|$bName|${w}x$h"
        return DeviceProfile(
            signature = sig,
            family = "Mac",
            displayName = "${osPick.first} • $bName",
            osName = osPick.first,
            browserName = bName,
            userAgent = ua,
            platform = "MacIntel",
            maxTouchPoints = 0,
            screenWidth = w,
            screenHeight = h,
            devicePixelRatio = 2.0,
            hardwareConcurrency = listOf(8, 10, 12, 14).pick(),
            deviceMemoryGb = listOf(8, 16, 24, 32).pick(),
            webglVendor = "Apple Inc.",
            webglRenderer = "Apple GPU ($chip)",
            webgpuVendor = "apple",
            webgpuArch = "metal-3",
            isDesktop = true,
            isSafariOrIos = isSafari,
            isFirefox = false,
            sendWindowChrome = !isSafari,
            sendClientHints = !isSafari,
            secChUa = if (isSafari) "" else "\"Chromium\";v=\"$major\", \"Google Chrome\";v=\"$major\", \"Not_A Brand\";v=\"24\"",
            secChUaFullVersionList = if (isSafari) "" else "\"Chromium\";v=\"$fullVer\", \"Google Chrome\";v=\"$fullVer\", \"Not_A Brand\";v=\"24.0.0.0\"",
            secChUaMobile = if (isSafari) "" else "?0",
            secChUaPlatform = if (isSafari) "" else "\"macOS\"",
            secChUaPlatformVersion = if (isSafari) "" else "\"${osPick.second}.0\"",
            orientationType = "landscape-primary",
            roundSeed = seed,
        )
    }

    private fun generateIphone(): DeviceProfile {
        val model = listOf(
            Triple("iPhone 13", 390, 844),
            Triple("iPhone 14 Pro", 393, 852),
            Triple("iPhone 15 Pro Max", 430, 932),
            Triple("iPhone 16 Pro", 402, 874),
            Triple("iPhone 17 Pro Max", 440, 956),
            Triple("iPhone 12", 390, 844),
        ).pick()
        val iosVer = listOf(18 to "18_7", 26 to "26_2", 27 to "27_1").pick()
        val isSafari = random.nextInt(100) < 70
        val chromeMajor = 154 + random.nextInt(6)
        // CRITICAL 2026 SAFARI UA RULE:
        // On iOS 26/27 Safari, Apple freezes the OS token to CPU iPhone OS 18_7 like Mac OS X
        // while incrementing Version/26.x or Version/27.x. Third-party CriOS carries real OS token.
        val ua = if (isSafari) {
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/${iosVer.first}.${random.nextInt(3)} Mobile/15E148 Safari/604.1"
        } else {
            val isEdge = random.nextBoolean()
            if (isEdge) {
                "Mozilla/5.0 (iPhone; CPU iPhone OS ${iosVer.second} like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) EdgiOS/$chromeMajor.0.0.0 Mobile/15E148 Safari/604.1"
            } else {
                "Mozilla/5.0 (iPhone; CPU iPhone OS ${iosVer.second} like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/$chromeMajor.0.0.0 Mobile/15E148 Safari/604.1"
            }
        }
        val bName = if (isSafari) "Safari ${iosVer.first}" else "CriOS $chromeMajor"
        val seed = random.nextLong()
        val sig = "iOS|${model.first}|${iosVer.first}|$bName"
        return DeviceProfile(
            signature = sig,
            family = "iPhone",
            displayName = "${model.first} • iOS ${iosVer.first} $bName",
            osName = "iOS ${iosVer.first}",
            browserName = bName,
            userAgent = ua,
            platform = "iPhone",
            maxTouchPoints = 5,
            screenWidth = model.second,
            screenHeight = model.third,
            devicePixelRatio = 3.0,
            hardwareConcurrency = 6,
            deviceMemoryGb = 8,
            webglVendor = "Apple Inc.",
            webglRenderer = "Apple GPU",
            webgpuVendor = "apple",
            webgpuArch = "metal-3",
            isDesktop = false,
            isSafariOrIos = true,
            isFirefox = false,
            sendWindowChrome = false,
            sendClientHints = false,
            secChUa = "",
            secChUaFullVersionList = "",
            secChUaMobile = "",
            secChUaPlatform = "",
            secChUaPlatformVersion = "",
            orientationType = "portrait-primary",
            roundSeed = seed,
        )
    }

    private fun generateAndroid(): DeviceProfile {
        val device = listOf(
            Triple("Galaxy S25", "SM-S931B", "Adreno (TM) 830"),
            Triple("Galaxy S24", "SM-S921B", "Adreno (TM) 750"),
            Triple("Galaxy A56", "SM-A566B", "Xclipse 540"),
            Triple("Pixel 10", "Pixel 10", "PowerVR DXT"),
            Triple("Pixel 9 Pro", "Pixel 9 Pro", "Mali-G715"),
            Triple("OnePlus 13", "CPH2653", "Adreno (TM) 830"),
            Triple("Xiaomi 15", "24129PN74G", "Adreno (TM) 830"),
            Triple("Redmi Note 14", "24115RA8EG", "Mali-G57 MC2"),
        ).pick()
        val androidVer = listOf(12, 13, 14, 15, 16).pick()
        val major = 154 + random.nextInt(6)
        val fullVer = "$major.0.${7000 + random.nextInt(900)}.${random.nextInt(150)}"
        val ua = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
        val (w, h) = listOf(393 to 873, 412 to 915, 384 to 854).pick()
        val dpr = listOf(2.625, 2.75, 3.0, 3.5).pick()
        val seed = random.nextLong()
        val sig = "Android|${device.first}|$androidVer|$major"
        return DeviceProfile(
            signature = sig,
            family = "Android",
            displayName = "${device.first} • Android $androidVer",
            osName = "Android $androidVer",
            browserName = "Chrome $major",
            userAgent = ua,
            platform = "Linux armv8l",
            maxTouchPoints = 5,
            screenWidth = w,
            screenHeight = h,
            devicePixelRatio = dpr,
            hardwareConcurrency = listOf(6, 8).pick(),
            deviceMemoryGb = listOf(6, 8, 12).pick(),
            webglVendor = "Qualcomm",
            webglRenderer = device.third,
            webgpuVendor = "qualcomm",
            webgpuArch = "adreno",
            isDesktop = false,
            isSafariOrIos = false,
            isFirefox = false,
            sendWindowChrome = false,
            sendClientHints = true,
            secChUa = "\"Chromium\";v=\"$major\", \"Google Chrome\";v=\"$major\", \"Not_A Brand\";v=\"24\"",
            secChUaFullVersionList = "\"Chromium\";v=\"$fullVer\", \"Google Chrome\";v=\"$fullVer\", \"Not_A Brand\";v=\"24.0.0.0\"",
            secChUaMobile = "?1",
            secChUaPlatform = "\"Android\"",
            secChUaPlatformVersion = "\"$androidVer.0.0\"",
            orientationType = "portrait-primary",
            roundSeed = seed,
        )
    }

    private fun <T> List<T>.pick(): T = this[random.nextInt(size)]
}
