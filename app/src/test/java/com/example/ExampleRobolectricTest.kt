package com.example

import android.content.Context
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.example.automation.AgentScriptBuilder
import com.example.data.CtaBucketConfig
import com.example.data.CtaBucketType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("AutoPilot", appName)
    }

    @Test
    fun `main activity launches without crash and without FLAG_SECURE blocking preview`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val flags = activity.window.attributes.flags
        val hasFlagSecure = (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        assertTrue("FLAG_SECURE must default to false so preview renders visibly", !hasFlagSecure)
        controller.destroy()
    }

    @Test
    fun `parses bengali unicode cta result cleanly`() {
        val raw = "\"{\\\"challengeDetected\\\":false,\\\"clicked\\\":true,\\\"matchedBucket\\\":\\\"Download\\\",\\\"matchedKeyword\\\":\\\"ডাউনলোড করুন\\\",\\\"elementText\\\":\\\"ফ্রি ডাউনলোড করুন\\\",\\\"elementTag\\\":\\\"a\\\"}\""
        val parsed = AgentScriptBuilder.parseEvaluateJsonResult(raw)
        assertTrue(parsed.clicked)
        assertFalse(parsed.challengeDetected)
        assertEquals("Download", parsed.matchedBucket)
        assertEquals("ডাউনলোড করুন", parsed.matchedKeyword)
        assertEquals("ফ্রি ডাউনলোড করুন", parsed.elementText)
    }

    @Test
    fun `generates cta script including active buckets, specificity scoring, and bridge`() {
        val buckets = listOf(CtaBucketConfig(CtaBucketType.GET_OFFER, enabled = true, customKeywords = listOf("promo2026", "এখনি সংগ্রহ করুন")))
        val js = AgentScriptBuilder.buildGuaranteedCtaAutoClickScript(
            buckets = buckets,
            extraKeywords = listOf("সংগ্রহ করুন"),
            checkoutSafetyGuard = true,
            pauseOnCaptcha = true,
        )
        assertTrue(js.contains("promo2026"))
        assertTrue(js.contains("shadowRoot"))
        assertTrue(js.contains("contentDocument"))
        assertTrue(js.contains("confirm payment"))
        assertTrue(js.contains("scoreMatch"))
        assertTrue(js.contains("AutoPilotBridge"))
        assertTrue(js.contains("normalize('NFC')"))
    }

    @Test
    fun `concurrent pool supports 1 to 100, syncs smartly with total tabs, and persists across restarts`() {
        val app = ApplicationProvider.getApplicationContext<AutoPilotApp>()
        val vm1 = com.example.ui.AutoPilotViewModel(app)
        vm1.updateDraftConfig { it.copy(tabCount = 10, concurrentPool = 4) }
        // Raising Concurrent Pool to 100 bumps Total Tabs up to 100
        vm1.updateDraftConfig { it.copy(concurrentPool = 100) }
        assertEquals(100, vm1.draftConfig.value.concurrentPool)
        assertEquals(100, vm1.draftConfig.value.tabCount)

        // Persisted config must not clamp 100 back to 12 on restart
        val vm2 = com.example.ui.AutoPilotViewModel(app)
        assertEquals(100, vm2.draftConfig.value.concurrentPool)
        assertEquals(100, vm2.draftConfig.value.tabCount)

        // Lowering Total Tabs below Concurrent Pool lowers Concurrent Pool to match
        vm2.updateDraftConfig { it.copy(tabCount = 24) }
        assertEquals(24, vm2.draftConfig.value.tabCount)
        assertEquals(24, vm2.draftConfig.value.concurrentPool)
    }
}
