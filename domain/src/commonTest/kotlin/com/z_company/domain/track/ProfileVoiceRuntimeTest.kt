package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileVoiceRuntimeTest {
    private val voice = ProfileVoiceRuntime()
    private val settings = voice.settings(true, 2000, 0, listOf(500))
    private val off = settings.copy(enabled = false)

    private fun fix(km: Double, time: Long, speed: Double = 60.0, received: Long = time,
                    crossings: List<Double> = emptyList(), zones: List<ResolvedWarning> = emptyList(),
                    length: Int = 800, dir: Int = 1, ranges: List<PermanentSpeedRange> = emptyList(),
                    records: List<BrakeTestAnnouncements.StationTimes> = emptyList(), workStart: Long = 0L) =
        voice.fix("section", km, 10.0, dir, speed, received, time, length,
            settings, settings, settings, settings, zones, crossings, ranges, "1",
            PermanentSpeedCategory.FREIGHT,
            listOf(SectionStation(0.0, "A"), SectionStation(6.0, "B")),
            listOf(KmMark(0.0, 10.0)), listOf(SectionBrakeTest(3.0, "НТ", direction = BrakeTestDirection.FORWARD)),
            records, workStart, 200_000L + time, 59.0, 30.0, 4f)

    private fun next(time: Long): WarnPhrase? = voice.poll(time)?.also { voice.playbackFinished(true) }

    @Test fun liveCrossingUsesVeraAndAndroidRepeatSteps() {
        assertTrue(fix(1.0, 1000, crossings = listOf(3.0)))
        assertEquals(WarnPhrases.crossing(2000).keys, next(1000)?.keys)
        fix(2.2, 2000, crossings = listOf(3.0))
        assertNull(next(2000))
        fix(2.5, 3000, crossings = listOf(3.0))
        assertEquals(WarnPhrases.crossing(500).keys, next(3000)?.keys)
        fix(3.2, 4000, crossings = listOf(3.0))
        assertNull(next(4000))
    }

    @Test fun staleStoppedAndLostFixDoNotStartSpeech() {
        assertFalse(fix(2.6, 5000, received = 1000, crossings = listOf(3.0)))
        assertNull(next(5000))
        assertFalse(fix(2.6, 6000, speed = 0.0, crossings = listOf(3.0)))
        assertNull(next(6000))
        assertTrue(fix(2.6, 7000, crossings = listOf(3.0)))
        voice.suspendFix(false)
        assertNull(next(7001))
        fix(2.7, 8000, crossings = listOf(3.0))
        assertNull(next(8000))
        fix(2.8, 10_000, crossings = listOf(3.0))
        assertEquals(WarnPhrases.crossing(200).keys, next(10_000)?.keys)
    }

    @Test fun sameWarningDoesNotRepeatAtOwnerSeam() {
        val zone = assertNotNull(voice.warning("stable-owner-zone", "section", 2.2, 2.4, "speed", 40, ""))
        fix(1.95, 1000, zones = listOf(zone), length = 0)
        assertEquals(zone.warning.spokenPhrase(250).keys, next(1000)?.keys)
        fix(2.05, 2000, zones = listOf(zone), length = 0)
        assertNull(next(2000))
        fix(2.22, 3000, zones = listOf(zone), length = 0)
        assertEquals(zone.warning.spokenEnterPhrase().keys, next(3000)?.keys)
        fix(2.50, 4000, zones = emptyList(), length = 0)
        assertNull(next(4000))
    }

    @Test fun lostWarningIsNotReplayedWhenFixReturns() {
        val zone = assertNotNull(voice.warning("removed", "section", 2.2, 2.4, "speed", 40, ""))
        fix(2.25, 1000, zones = listOf(zone), length = 0)
        assertNotNull(voice.poll(1000))  // Start saying the entry, then lose the fix.
        voice.suspendFix(false)
        fix(2.26, 2000, zones = emptyList(), length = 0)
        fix(2.27, 4500, zones = emptyList(), length = 0)
        assertNull(next(4500))
    }

    @Test fun warningExitWaitsForTailAndWinsBeforeNoMore() {
        val zone = assertNotNull(voice.warning("only", "section", 2.0, 2.2, "speed", 40, ""))
        fix(1.8, 1000, zones = listOf(zone))
        assertEquals(zone.warning.spokenPhrase(200).keys, next(1000)?.keys)
        fix(2.1, 2000, zones = listOf(zone))
        assertEquals(zone.warning.spokenEnterPhrase().keys, next(2000)?.keys)
        fix(2.8, 3000, zones = listOf(zone))
        assertNull(next(3000))
        fix(3.05, 4000, zones = listOf(zone))
        assertEquals(zone.warning.spokenExitPhrase()?.keys, next(4000)?.keys)
        assertEquals(WarnPhrases.duNoMore().keys, next(4000)?.keys)
    }

    @Test fun withoutKnownLengthNoExitOrAllClearIsSpoken() {
        val zone = assertNotNull(voice.warning("only", "section", 2.0, 2.2, "speed", 40, ""))
        fix(2.1, 1000, zones = listOf(zone), length = 0)
        assertNotNull(next(1000))
        fix(2.8, 2000, zones = listOf(zone), length = 0)
        assertNull(next(2000))
    }

    @Test fun brakeTestUsesRecordedDepartureAndItsDirection() {
        val record = BrakeTestAnnouncements.StationTimes(0, null, 65_000L, name = "A")
        fix(1.2, 1000, records = listOf(record), workStart = 60_000L)
        val message = assertNotNull(next(1000))
        assertEquals(WarnPhrases.brakeDeparture(13, 1).keys, message.keys)
        assertEquals(WarnPhrases.brakeApproach(1800).keys, next(1000)?.keys)
        fix(3.03, 2000, records = listOf(record), workStart = 60_000L)
        assertEquals(WarnPhrases.brakeAtPlace().keys, next(2000)?.keys)
    }

    @Test fun permanentSpeedUsesSharedOccupiedTrainChange() {
        val ranges = listOf(PermanentSpeedRange("1", 0.0, 3.0, freight = 80),
            PermanentSpeedRange("1", 3.0, 10.0, freight = 60))
        fix(1.22, 1000, ranges = ranges)
        assertNull(next(1000))
        fix(1.35, 2000, ranges = ranges)
        assertEquals(WarnPhrases.constChangeExact(1650, 80, 60).keys, next(2000)?.keys)
        fix(3.02, 3000, ranges = ranges)
        assertEquals(WarnPhrases.constNewSpeed(60).keys, next(3000)?.keys)
    }
}
