package com.z_company.domain.track

import com.z_company.domain.track.BrakeDepartureAnnouncements.Reason
import com.z_company.domain.track.BrakeDepartureAnnouncements.StationTimes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrakeDepartureAnnouncementsTest {
    private val stations = listOf(SectionStation(0.0, "A"), SectionStation(5.0, "B"), SectionStation(10.0, "C"))
    private val tests = listOf(
        SectionBrakeTest(2.0, direction = BrakeTestDirection.REVERSE),
        SectionBrakeTest(5.0, direction = BrakeTestDirection.FORWARD),
        SectionBrakeTest(7.0, direction = BrakeTestDirection.FORWARD),
        SectionBrakeTest(9.0, direction = BrakeTestDirection.FORWARD),
    )

    @Test fun initialDepartureWaitsForFirstMatchingPeregonAndSpeaksOnce() {
        val state = BrakeDepartureAnnouncements()
        fun tick(km: Double, speed: Double) = state.update(km, 1, speed, 1L, stations, tests, false) {
            StationTimes(it == "A", null, null)
        }
        assertNull(tick(0.0, 0.0))
        assertNull(tick(0.0, 25.0))
        assertNull(tick(1.0, 25.0))
        assertNull(tick(5.0, 35.0))
        assertEquals(Reason.INITIAL, tick(5.1, 35.0))
        assertNull(tick(6.0, 35.0))
        assertNull(tick(8.0, 35.0))
    }

    @Test fun dwellThresholdsAreInclusiveForBothTrainTypes() {
        for ((passenger, threshold) in listOf(false to 30L, true to 20L)) {
            for (difference in listOf(-1L, 0L, 1L)) {
                val state = BrakeDepartureAnnouncements()
                val duration = threshold * 60_000 + difference
                val times = StationTimes(false, 10L, duration + 10L)
                assertNull(state.update(5.0, 1, 0.0, 1L, stations, tests, passenger) { times })
                assertEquals(
                    if (difference < 0) null else Reason.AFTER_SHORT_TEST,
                    state.update(5.4, 1, 7.0, 2L, stations, tests, passenger) { times },
                )
                assertNull(state.update(5.8, 1, 12.0, 3L, stations, tests, passenger) { times })
            }
        }
    }

    @Test fun reverseDepartureWaitsForRecordedTimesAndUsesReverseTest() {
        val state = BrakeDepartureAnnouncements()
        var times = StationTimes(false, 0L, null)
        fun tick(km: Double, speed: Double) = state.update(km, -1, speed, 1L, stations, tests, false) { times }
        assertNull(tick(5.0, 0.0))
        assertNull(tick(4.8, 15.0))
        times = times.copy(departureMs = 30 * 60_000L)
        assertEquals(Reason.AFTER_SHORT_TEST, tick(4.5, 20.0))
        assertNull(tick(3.0, 30.0))
    }

    @Test fun drivingOrStoppingBetweenStationsDoesNotArmAnnouncement() {
        val state = BrakeDepartureAnnouncements()
        for ((km, speed) in listOf(5.5 to 20.0, 6.0 to 0.0, 6.1 to 20.0)) {
            assertNull(state.update(km, 1, speed, 1L, stations, tests, false) { StationTimes(true, null, null) })
        }
    }

    @Test fun departureAnnouncementsUseRecordedPhrases() {
        assertEquals("На этом перегоне будет проба тормозов после отправления с начальной станции",
            WarnPhrases.brakeDepartureAnnouncement(Reason.INITIAL).text)
        assertEquals("На этом перегоне будет проба тормозов после сокращённого опробования тормозов",
            WarnPhrases.brakeDepartureAnnouncement(Reason.AFTER_SHORT_TEST).text)
    }

    @Test fun brakeTestIsAnnouncedAtTheMarkerOnceInItsAssignedDirection() {
        val state = BrakeTestPassageAnnouncements()
        assertEquals(emptyList(), state.update("S", 6.9, 1, true, tests))
        assertEquals(listOf(tests[2]), state.update("S", 7.1, 1, true, tests))
        assertEquals(emptyList(), state.update("S", 7.3, 1, true, tests))
        assertEquals("Сейчас проба тормозов", WarnPhrases.brakeAtPlace().text)

        val reverse = BrakeTestPassageAnnouncements()
        assertEquals(emptyList(), reverse.update("S", 2.1, -1, true, tests))
        assertEquals(listOf(tests[0]), reverse.update("S", 1.9, -1, true, tests))
    }
}
