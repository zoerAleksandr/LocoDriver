package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PermanentSpeedTest {
    private val ranges = listOf(
        PermanentSpeedRange("3", 0.0, 1.0, 80, 70, 100),
        PermanentSpeedRange("3", 1.0, 2.0, 60, null, 90),
        PermanentSpeedRange("4", 0.0, 2.0, 50, 40, 80),
    )

    @Test fun `path category and whole train are respected`() {
        assertEquals(60, permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT, 0.9, 1.1))
        assertEquals(40, permanentSpeedForOccupiedRange(ranges, "4", PermanentSpeedCategory.FREIGHT_EMPTY, 0.9, 1.1))
        assertNull(permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT_EMPTY, 0.9, 1.1))
        assertNull(permanentSpeedForOccupiedRange(ranges, "3", null, 0.0, 0.1))
    }

    @Test fun `higher speed waits until the entire train leaves the lower speed`() {
        val speeds = listOf(PermanentSpeedRange("3", 0.0, 1.0, freight = 60), PermanentSpeedRange("3", 1.0, 2.0, freight = 80))
        assertEquals(60, permanentSpeedForOccupiedRange(speeds, "3", PermanentSpeedCategory.FREIGHT, 0.9, 1.3))
        assertEquals(80, permanentSpeedForOccupiedRange(speeds, "3", PermanentSpeedCategory.FREIGHT, 1.0, 1.3))
    }

    @Test fun `gaps overlaps and unknown path are not guessed`() {
        assertNull(permanentSpeedForOccupiedRange(ranges, "2", PermanentSpeedCategory.FREIGHT, 0.0, 0.1))
        assertNull(permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT, 1.9, 2.1))
        assertNull(permanentSpeedForOccupiedRange(ranges + ranges[0], "3", PermanentSpeedCategory.FREIGHT, 0.1, 0.2))
        assertEquals(60, permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT, 1.0, 1.0))
    }

    @Test fun `future station segments report next speed and whether all remain equal`() {
        val stations = listOf(SectionStation(0.0, "A"), SectionStation(1.0, "B"), SectionStation(2.0, "C"), SectionStation(3.0, "D"))
        val equal = listOf(PermanentSpeedRange("3", 0.0, 3.0, freight = 80))
        assertEquals(FutureSegmentSpeed(80, true), futureSegmentSpeed(equal, "3", PermanentSpeedCategory.FREIGHT, stations, 0.0, 1, 3.0))
        val different = listOf(
            PermanentSpeedRange("3", 0.0, 1.0, freight = 80),
            PermanentSpeedRange("3", 1.0, 2.0, freight = 60),
            PermanentSpeedRange("3", 2.0, 3.0, freight = 80),
        )
        assertEquals(FutureSegmentSpeed(80, false), futureSegmentSpeed(different, "3", PermanentSpeedCategory.FREIGHT, stations, 0.0, 1, 3.0))
        assertEquals(FutureSegmentSpeed(80, false), futureSegmentSpeed(different, "3", PermanentSpeedCategory.FREIGHT, stations, 3.0, -1, 3.0))
        val changesInsidePeregon = listOf(
            PermanentSpeedRange("3", 0.0, 0.5, freight = 80),
            PermanentSpeedRange("3", 0.5, 1.0, freight = 60),
            PermanentSpeedRange("3", 1.0, 3.0, freight = 80),
        )
        assertNull(futureSegmentSpeed(changesInsidePeregon, "3", PermanentSpeedCategory.FREIGHT, stations, 0.0, 1, 3.0))
    }

    @Test fun `station crossing uses the axis and follows travel direction`() {
        val stations = listOf(SectionStation(1.0, "B"), SectionStation(2.0, "C"))
        assertEquals(listOf("B", "C"), stationsCrossed(0.9, 2.1, 1, stations).map { it.name })
        assertEquals(listOf("C"), stationsCrossed(2.1, 1.9, -1, stations).map { it.name })
        assertEquals(emptyList(), stationsCrossed(1.0, 1.0, 1, stations))
    }
}

class PermanentSpeedCategoryTest {
    @Test fun `numbers and certificate determine defaults without guessing missing values`() {
        val empty = com.z_company.domain.brake.BrakeCertificateData(rowsMode = true,
            rows = listOf(com.z_company.domain.brake.AxleRowData("3,5", "4")))
        assertEquals(PermanentSpeedCategory.PASSENGER, defaultPermanentSpeedCategory("№ 6002", empty))
        assertEquals(PermanentSpeedCategory.PASSENGER, defaultPermanentSpeedCategory("101А", null))
        assertEquals(PermanentSpeedCategory.FREIGHT_EMPTY, defaultPermanentSpeedCategory("9301", null))
        assertEquals(PermanentSpeedCategory.FREIGHT_EMPTY, defaultPermanentSpeedCategory("9002", null))
        assertEquals(PermanentSpeedCategory.FREIGHT_EMPTY, defaultPermanentSpeedCategory("2602", empty))
        assertEquals(PermanentSpeedCategory.FREIGHT, defaultPermanentSpeedCategory("2602", empty.copy(rows = listOf(com.z_company.domain.brake.AxleRowData("4,5", "4")))))
        assertEquals(PermanentSpeedCategory.FREIGHT, defaultPermanentSpeedCategory("2602", empty.copy(rows = listOf(com.z_company.domain.brake.AxleRowData("3,5", "")))))
        assertEquals(PermanentSpeedCategory.FREIGHT, defaultPermanentSpeedCategory(null, null))
    }
}

class PermanentSpeedChangeTest {
    private val speeds = listOf(
        PermanentSpeedRange("3", 0.0, 1.0, freight = 80),
        PermanentSpeedRange("3", 1.0, 2.0, freight = 60),
        PermanentSpeedRange("3", 2.5, 3.0, freight = 90),
        PermanentSpeedRange("4", 0.0, 3.0, freight = 50),
    )
    @Test fun transitionsRespectDirectionTrackAndUnknownGaps() {
        val forward = permanentSpeedChanges(speeds, "3", PermanentSpeedCategory.FREIGHT, 3.0, false)
        assertEquals(listOf(PermanentSpeedChange(1.0, 80, 60), PermanentSpeedChange(2.0, 60, null), PermanentSpeedChange(2.5, null, 90)), forward)
        val reverse = permanentSpeedChanges(speeds, "3", PermanentSpeedCategory.FREIGHT, 3.0, true)
        assertEquals(listOf(PermanentSpeedChange(2.5, 90, null), PermanentSpeedChange(2.0, null, 60), PermanentSpeedChange(1.0, 60, 80)), reverse)
        assertEquals(emptyList(), permanentSpeedChanges(speeds, "4", PermanentSpeedCategory.FREIGHT, 3.0, false))
        assertEquals(emptyList(), permanentSpeedChanges(speeds, "3", PermanentSpeedCategory.PASSENGER, 3.0, false))
    }

    @Test fun currentSpeedChangesOnlyAfterTailClearsThePreviousRangeInEitherDirection() {
        val forwardSpeeds = listOf(
            PermanentSpeedRange("3", 0.0, 1.0, freight = 80),
            PermanentSpeedRange("3", 1.0, 2.0, freight = 60),
            PermanentSpeedRange("3", 2.0, 3.0, freight = 90),
        )
        val beforeFirstTailCrossing = trainSpeedEvaluationKm(1.2, 0.5, 1)!!
        val afterFirstTailCrossing = trainSpeedEvaluationKm(1.5, 0.5, 1)!!
        assertEquals(80, permanentSpeedForOccupiedRange(forwardSpeeds, "3", PermanentSpeedCategory.FREIGHT, beforeFirstTailCrossing, beforeFirstTailCrossing))
        assertEquals(60, permanentSpeedForOccupiedRange(forwardSpeeds, "3", PermanentSpeedCategory.FREIGHT, afterFirstTailCrossing, afterFirstTailCrossing))

        val beforeSecondTailCrossing = trainSpeedEvaluationKm(2.2, 0.5, 1)!!
        val afterSecondTailCrossing = trainSpeedEvaluationKm(2.5, 0.5, 1)!!
        assertEquals(60, permanentSpeedForOccupiedRange(forwardSpeeds, "3", PermanentSpeedCategory.FREIGHT, beforeSecondTailCrossing, beforeSecondTailCrossing))
        assertEquals(90, permanentSpeedForOccupiedRange(forwardSpeeds, "3", PermanentSpeedCategory.FREIGHT, afterSecondTailCrossing, afterSecondTailCrossing))

        val reverse = listOf(
            PermanentSpeedRange("3", 0.0, 1.0, freight = 60),
            PermanentSpeedRange("3", 1.0, 2.0, freight = 80),
        )
        val beforeReverseTailCrossing = trainSpeedEvaluationKm(0.8, 0.5, -1)!!
        val afterReverseTailCrossing = trainSpeedEvaluationKm(0.5, 0.5, -1)!!
        assertEquals(80, permanentSpeedForOccupiedRange(reverse, "3", PermanentSpeedCategory.FREIGHT, beforeReverseTailCrossing, beforeReverseTailCrossing))
        assertEquals(60, permanentSpeedForOccupiedRange(reverse, "3", PermanentSpeedCategory.FREIGHT, afterReverseTailCrossing, afterReverseTailCrossing))
    }

    @Test fun speedChangeDistanceAlwaysIncludesTrainLength() {
        val up = PermanentSpeedChange(10.0, 60, 80)
        val down = PermanentSpeedChange(10.0, 80, 60)
        assertEquals(0.8, permanentSpeedChangeDistanceKm(up, 9.7, 1, 0.5)!!, 1e-6)
        assertEquals(0.8, permanentSpeedChangeDistanceKm(down, 9.7, 1, 0.5)!!, 1e-6)
        assertEquals(0.8, permanentSpeedChangeDistanceKm(up, 10.3, -1, 0.5)!!, 1e-6)
    }

    @Test fun wholeSectionSpeedAnnouncementIsOncePerSectionAndDirection() {
        val gate = WholeSectionSpeedAnnouncementGate()
        assertEquals(true, gate.shouldAnnounce("section-a", 1))
        assertEquals(false, gate.shouldAnnounce("section-a", 1))
        assertEquals(true, gate.shouldAnnounce("section-a", -1))
        assertEquals(true, gate.shouldAnnounce("section-b", 1))
        gate.reset()
        assertEquals(true, gate.shouldAnnounce("section-a", 1))
    }
}

/** Постоянная скорость перегона ждёт выхода всем составом из временного ограничения. */
class StationSpeedAnnouncementTest {
    private val andosovo = SectionStation(20.1, "Андосово")
    private val pilna = SectionStation(31.5, "Пильна")

    @Test fun stationSpeedIsSpokenRightAfterTheStationWithoutARestriction() {
        val s = StationSpeedAnnouncement()
        assertEquals(StationSpeedAnnouncement.Decision.Speak(andosovo, afterExit = false), s.update(andosovo, onRestriction = false))
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(null, onRestriction = false))
    }

    @Test fun stationSpeedInsideARestrictionWaitsForTheTailAndIsSpokenOnce() {
        val s = StationSpeedAnnouncement()
        // Ось станции прошла головой, поезд ещё на ограничении (в том числе хвостом) - молчим.
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(andosovo, onRestriction = true))
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(null, onRestriction = true))
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(null, onRestriction = true))
        // Вышли всем составом - говорить сразу после «конец ограничения».
        assertEquals(StationSpeedAnnouncement.Decision.Speak(andosovo, afterExit = true), s.update(null, onRestriction = false))
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(null, onRestriction = false))
    }

    @Test fun newerStationReplacesTheDeferredOne() {
        val s = StationSpeedAnnouncement()
        s.update(andosovo, onRestriction = true)
        assertEquals(StationSpeedAnnouncement.Decision.Speak(pilna, afterExit = false), s.update(pilna, onRestriction = false))
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(null, onRestriction = false))
        s.update(andosovo, onRestriction = true)
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(pilna, onRestriction = true))
        assertEquals(StationSpeedAnnouncement.Decision.Speak(pilna, afterExit = true), s.update(null, onRestriction = false))
    }

    @Test fun sectionDirectionOrTrainChangeDropsTheDeferredSpeed() {
        val s = StationSpeedAnnouncement()
        s.update(andosovo, onRestriction = true)
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(null, onRestriction = false, reset = true))
        assertEquals(StationSpeedAnnouncement.Decision.Nothing, s.update(null, onRestriction = false))
    }
}
