package com.z_company.route.component.servicephase

import android.content.Context
import android.content.ContextWrapper
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.domain.track.VoiceCategory
import com.z_company.domain.track.VoiceCategorySettings
import com.z_company.domain.track.VoiceRepeat
import com.z_company.domain.track.VoiceRepeatState
import com.z_company.domain.track.VoiceTriggers
import com.z_company.domain.track.WarnPhrases
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceRepeatEmulatorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = object : ContextWrapper(instrumentation.targetContext) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int) =
            baseContext.getSharedPreferences("emulator_voice_repeat_" + name, mode)
    }

    @Test
    fun savedRepeatModeControlsEmulatorPlayback() {
        val phase = InstrumentationRegistry.getArguments().getString("phase") ?: "roundtrip"
        if (phase != "replay") save()
        if (phase != "save") replay()
    }

    private fun save() {
        val prefs = context.getSharedPreferences("warning_voice", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().clear().putInt("repeat", 30).commit())
        val settings = WarningVoiceSettings(context)
        for (category in VoiceCategory.entries) {
            settings.setCategory(category, VoiceCategorySettings(true, 1500, VoiceRepeat.Once))
            assertEquals(VoiceRepeat.Once, settings.category(category).repeat)
            settings.setCategory(category, VoiceTriggers.withLeadDistance(settings.category(category), 1000))
        }
        // Flush the earlier apply() calls to disk before the test process stops.
        assertTrue(prefs.edit().putInt("test_writer_pid", Process.myPid()).commit())
        Log.i(TAG, "save pid=" + Process.myPid() + " allCategories=once lead=1000")
    }

    private fun replay() {
        val prefs = context.getSharedPreferences("warning_voice", Context.MODE_PRIVATE)
        val pid = prefs.getInt("test_writer_pid", -1)
        assertTrue("missing persisted test fixture", pid > 0)
        if (InstrumentationRegistry.getArguments().getString("phase") == "replay") {
            assertTrue("expected a restarted Android process", pid != Process.myPid())
        }
        val settings = WarningVoiceSettings(context)
        for (category in VoiceCategory.entries) {
            assertEquals(VoiceCategorySettings(true, 1000, VoiceRepeat.Once), settings.category(category))
        }
        Log.i(TAG, "reload pid=" + Process.myPid() + " previousPid=" + pid + " allCategories=once")
        try {
            assertPlayback(settings, "once", 1)
            settings.setCategory(VoiceCategory.CROSSINGS, VoiceCategorySettings(true, 1000, VoiceRepeat.Distance(listOf(500, 300))))
            val reopened = WarningVoiceSettings(context)
            assertEquals(VoiceRepeat.Distance(listOf(500, 300)), reopened.category(VoiceCategory.CROSSINGS).repeat)
            assertPlayback(reopened, "distance", 3)
        } finally {
            assertTrue(prefs.edit().clear().commit())
        }
    }

    private fun assertPlayback(settings: WarningVoiceSettings, scenario: String, expected: Int) {
        val state = VoiceRepeatState(settings.category(VoiceCategory.CROSSINGS))
        val voice = WarningVoice(context, settings)
        val completions = AtomicInteger()
        var emitted = 0
        try {
            // Deterministic distances for one crossing, no real location or test account.
            for ((tick, meters) in listOf(1000, 800, 500, 400, 300, 200).withIndex()) {
                val play = state.shouldSpeak(tick * 30_000L, meters.toDouble())
                Log.i(TAG, scenario + " distance=" + meters + " enqueue=" + play)
                if (!play) continue
                emitted++
                val done = CountDownLatch(1)
                voice.speak(WarnPhrases.crossing(meters), key = "test-crossing-" + scenario) {
                    completions.incrementAndGet()
                    Log.i(TAG, scenario + " playbackComplete distance=" + meters)
                    done.countDown()
                }
                assertTrue("audio did not complete for " + scenario + " at " + meters, done.await(20, TimeUnit.SECONDS))
            }
            assertEquals("queued phrases", expected, emitted)
            assertEquals("completed audio", expected, completions.get())
        } finally {
            instrumentation.runOnMainSync { voice.shutdown() }
        }
    }

    private companion object {
        const val TAG = "VoiceRepeatEmulator"
    }
}
