package com.example

import com.example.data.AutomationConfig
import com.example.data.CtaBucketConfig
import com.example.data.CtaBucketType
import com.example.data.normalizeKeywordDisplay
import com.example.data.parseStepDurationSeconds
import com.example.security.LogSanitizer
import com.example.stealth.DevicePoolFilter
import com.example.stealth.UnlimitedDeviceProfileGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun `default dwell is 60s and timing math stays synchronized`() {
        val cfg = AutomationConfig()
        assertEquals(60, cfg.dwellSeconds)
        assertEquals(60, cfg.effectiveDwellSeconds())
        assertEquals(10, cfg.effectiveScrollSeconds())
        assertEquals(70, cfg.scrollPlusDwellSeconds())
        assertTrue(cfg.estimateCycleSeconds() >= 75)
        assertEquals(120, parseStepDurationSeconds("120s"))
        assertEquals(60, parseStepDurationSeconds("60"))
    }

    @Test
    fun `unicode zero width chars stripped and deduplicated in cta buckets`() {
        val cleaned = normalizeKeywordDisplay("  এখনি\u200B সংগ্রহ   করুন\uFEFF ")
        assertEquals("এখনি সংগ্রহ করুন", cleaned)
        val bucket = CtaBucketConfig(
            type = CtaBucketType.GET_OFFER,
            enabled = true,
            customKeywords = listOf("এখনি সংগ্রহ করুন", "GET OFFER", "  Unique\u200B Deal  "),
        )
        val all = bucket.allActiveKeywords()
        assertTrue(all.contains("Unique Deal"))
        assertEquals(1, all.count { it.equals("get offer", ignoreCase = true) })
        assertEquals(1, all.count { it == "এখনি সংগ্রহ করুন" })
    }

    @Test
    fun `device profile generator enforces dec 2026 uniqueness and rules`() {
        val gen = UnlimitedDeviceProfileGenerator()
        val seen = mutableSetOf<String>()
        repeat(60) {
            val profile = gen.nextProfile(DevicePoolFilter.MIXED_AUTO)
            assertTrue("Duplicate signature detected: ${profile.signature}", seen.add(profile.signature))
            if (profile.displayName.contains("iOS") && profile.browserName.startsWith("Safari")) {
                assertTrue("iOS Safari UA must freeze OS token at 18_7", profile.userAgent.contains("18_7"))
            }
            if (profile.displayName.contains("Windows 8.1")) {
                assertTrue(
                    "Win 8.1 must cap Chrome at 109 or Firefox at 115",
                    profile.userAgent.contains("Chrome/109") || profile.userAgent.contains("Firefox/115"),
                )
            }
        }
    }

    @Test
    fun `log sanitizer redacts registered secrets and user pass urls`() {
        LogSanitizer.registerSensitiveValue("s3cr3tPass!")
        val cleaned = LogSanitizer.sanitize("Proxy socks5://admin:s3cr3tPass!@198.51.100.10:1080 failed")
        assertFalse(cleaned.contains("s3cr3tPass!"))
        assertTrue(cleaned.contains("***"))
    }
}
