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

    @Test fun `certificate limit keeps lower track speeds and gaps and removes redundant changes`() {
        val source = listOf(
            PermanentSpeedRange("3", 0.0, 1.0, 90, passenger = 115),
            PermanentSpeedRange("3", 1.0, 2.0, 100, passenger = 120),
            PermanentSpeedRange("3", 2.0, 3.0, 60, passenger = 70),
        )
        val capped = source.withTrainSpeedLimit(75)
        assertEquals(75, permanentSpeedForOccupiedRange(capped, "3", PermanentSpeedCategory.FREIGHT, 0.5, 1.5))
        assertEquals(60, permanentSpeedForOccupiedRange(capped, "3", PermanentSpeedCategory.FREIGHT, 1.8, 2.1))
        assertEquals(75, permanentSpeedForOccupiedRange(capped, "3", PermanentSpeedCategory.PASSENGER, 0.5, 1.5))
        assertNull(permanentSpeedForOccupiedRange(capped, "3", PermanentSpeedCategory.FREIGHT_EMPTY, 0.5, 1.5))
        assertEquals(listOf(PermanentSpeedChange(2.0, 75, 60)),
            permanentSpeedChanges(capped, "3", PermanentSpeedCategory.FREIGHT, 3.0, false))
        assertEquals(source, source.withTrainSpeedLimit(null))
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

    @Test fun decreaseTakesEffectUnderTheHeadAndIncreaseOnlyAfterTheTailClears() {
        // Правило владельца (29.11.2026): знак снижения меняется, как только голова прошла границу; повышение - когда хвост вышел из старой зоны.
        val forwardSpeeds = listOf(
            PermanentSpeedRange("3", 0.0, 1.0, freight = 80),
            PermanentSpeedRange("3", 1.0, 2.0, freight = 60),
            PermanentSpeedRange("3", 2.0, 3.0, freight = 90),
        )
        fun speed(headKm: Double, lengthKm: Double, direction: Int): Int? {
            return permanentSpeedUnderTrain(forwardSpeeds, "3", PermanentSpeedCategory.FREIGHT, headKm, direction, lengthKm)
        }
        // Снижение 80 -> 60 на 1,0: голова за границей, хвост ещё в старой зоне - уже 60.
        assertEquals(80, speed(0.9, 0.5, 1))
        assertEquals(60, speed(1.0, 0.5, 1))
        assertEquals(60, speed(1.2, 0.5, 1))
        // Повышение 60 -> 90 на 2,0: голова за границей - ещё 60; хвост вышел - 90.
        assertEquals(60, speed(2.2, 0.5, 1))
        assertEquals(90, speed(2.5, 0.5, 1))
        assertEquals(90, speed(2.0, 0.0, 1))
        // Обратным ходом (в сторону убывания км): на 1,0 снижение 80 -> 60 - сразу под головой.
        fun backwards(ranges: List<PermanentSpeedRange>, headKm: Double): Int? {
            return permanentSpeedUnderTrain(ranges, "3", PermanentSpeedCategory.FREIGHT, headKm, -1, 0.5)
        }
        val backwardsDown = listOf(
            PermanentSpeedRange("3", 0.0, 1.0, freight = 60),
            PermanentSpeedRange("3", 1.0, 2.0, freight = 80),
        )
        assertEquals(80, backwards(backwardsDown, 1.2))
        assertEquals(60, backwards(backwardsDown, 1.0))
        assertEquals(60, backwards(backwardsDown, 0.8))
        assertEquals(60, backwards(backwardsDown, 0.5))
        // Обратным ходом повышение 60 -> 80 - только когда хвост вышел из старой зоны.
        val backwardsUp = listOf(
            PermanentSpeedRange("3", 0.0, 1.0, freight = 80),
            PermanentSpeedRange("3", 1.0, 2.0, freight = 60),
        )
        assertEquals(60, backwards(backwardsUp, 0.8))
        assertEquals(80, backwards(backwardsUp, 0.5))
        assertNull(occupiedTrainRangeKm(1.0, 0.5, 0))
    }

    @Test fun signDistanceIsFromTheHeadForDecreaseAndFromTheTailForIncrease() {
        val up = PermanentSpeedChange(10.0, 60, 80)
        val down = PermanentSpeedChange(10.0, 80, 60)
        // Снижение: знак меняется под головой - расстояние от локомотива до границы.
        assertEquals(0.3, permanentSpeedChangeDistanceKm(down, 9.7, 1, 0.5)!!, 1e-6)
        // Повышение: знак меняется, когда хвост вышел из старой зоны.
        assertEquals(0.8, permanentSpeedChangeDistanceKm(up, 9.7, 1, 0.5)!!, 1e-6)
        assertEquals(0.8, permanentSpeedChangeDistanceKm(up, 10.3, -1, 0.5)!!, 1e-6)
        assertEquals(0.3, permanentSpeedChangeDistanceKm(down, 10.3, -1, 0.5)!!, 1e-6)
        // Граница без данных: вход - под головой, выход - после хвоста.
        assertEquals(0.3, permanentSpeedChangeDistanceKm(PermanentSpeedChange(10.0, 80, null), 9.7, 1, 0.5)!!, 1e-6)
        assertEquals(0.8, permanentSpeedChangeDistanceKm(PermanentSpeedChange(10.0, null, 80), 9.7, 1, 0.5)!!, 1e-6)
        // Предупреждение о смене всегда от локомотива до границы.
        assertEquals(0.3, permanentSpeedChangeAheadKm(up, 9.7, 1)!!, 1e-6)
        assertEquals(0.3, permanentSpeedChangeAheadKm(down, 9.7, 1)!!, 1e-6)
        assertEquals(0.3, permanentSpeedChangeAheadKm(up, 10.3, -1)!!, 1e-6)
    }

    @Test fun shortLowerZoneTakesEffectUnderTheHeadAndHoldsUntilTheTailClearsInBothDirections() {
        val ranges = listOf(
            PermanentSpeedRange("3", 0.0, 10.0, freight = 80),
            PermanentSpeedRange("3", 10.0, 10.2, freight = 40),
            PermanentSpeedRange("3", 10.2, 20.0, freight = 80),
        )
        val category = PermanentSpeedCategory.FREIGHT
        for ((dir, entrance, exit) in listOf(Triple(1, 10.0, 10.2), Triple(-1, 10.2, 10.0))) {
            val clear = exit + dir * 0.8
            val changes = permanentSpeedChangesForTrain(ranges, "3", category, 20.0, dir, 0.8)
                .filter { it.before != null && it.after != null }
            val decrease = PermanentSpeedChange(entrance, 80, 40)
            val increase = PermanentSpeedChange(clear, 40, 80)
            assertEquals(listOf(decrease, increase), changes)
            assertEquals(decrease, permanentSpeedChangeTakenEffect(entrance - dir * 0.1, exit + dir * 0.1, dir, changes))
            assertEquals(40, permanentSpeedUnderTrain(ranges, "3", category, exit + dir * 0.1, dir, 0.8))
            assertNull(permanentSpeedChangeTakenEffect(entrance, clear - dir * 0.01, dir, changes))
            assertEquals(increase, permanentSpeedChangeTakenEffect(clear - dir * 0.01, clear, dir, changes))
            assertEquals(80, permanentSpeedUnderTrain(ranges, "3", category, clear, dir, 0.8))
            assertNull(permanentSpeedChangeTakenEffect(clear, clear + dir * 0.01, dir, changes))
            assertEquals(increase, permanentSpeedChangeTakenEffect(entrance - dir * 0.1, clear + dir * 0.1, dir, changes))
        }
    }

    @Test fun shortHigherZoneNeverTakesEffectAndTheEndUsesTheActualSpeed() {
        fun changes(speedAfter: Int, speedBefore: Int = 40, length: Double? = 0.8) = permanentSpeedChangesForTrain(
            listOf(
                PermanentSpeedRange("3", 0.0, 10.0, freight = speedBefore),
                PermanentSpeedRange("3", 10.0, 10.2, freight = 80),
                PermanentSpeedRange("3", 10.2, 20.0, freight = speedAfter),
            ), "3", PermanentSpeedCategory.FREIGHT, 20.0, 1, length,
        ).filter { it.before != null && it.after != null }

        assertEquals(emptyList(), changes(40))
        assertEquals(emptyList(), changes(40, length = 0.2))
        assertEquals(listOf(PermanentSpeedChange(10.8, 40, 60)), changes(60))
        assertEquals(listOf(PermanentSpeedChange(10.2, 60, 40)), changes(40, speedBefore = 60))
        assertEquals(listOf(PermanentSpeedChange(10.0, 40, 80), PermanentSpeedChange(10.2, 80, 60)),
            changes(60, length = null))
    }

    @Test fun changeWarningNamesTheExactDistanceFromTheLocomotive() {
        // 1,5 км настройки раньше превращались в «через один километр».
        assertEquals(WarnPhrases.constChangeM(1500, 40).text, WarnPhrases.constChangeExact(1500, 40).text)
        assertEquals(WarnPhrases.constChange(2, 40).text, WarnPhrases.constChangeExact(2000, 40).text)
        assertEquals(WarnPhrases.constChange(1, 80).text, WarnPhrases.constChangeExact(1000, 80).text)
        assertEquals(WarnPhrases.constChangeM(950, 80).text, WarnPhrases.constChangeExact(950, 80).text)
        assertEquals("Через тысячу пятьсот метров смена постоянной скорости на сорок километров в час",
            WarnPhrases.constChangeExact(1500, 40).text)
        assertEquals(WarnPhrases.duExit(60, 80).keys.drop(2), WarnPhrases.constNewSpeed(80).keys)
        assertEquals("Постоянная скорость восемьдесят километров в час", WarnPhrases.constNewSpeed(80).text)
    }

    @Test fun onlyTheNearestChangeAheadIsAnnounced() {
        // Правило владельца 12.12: 80 → 60 на двести метров → 80 - о втором 80 не говорить, пока не началось 60.
        val changes = permanentSpeedChangesForTrain(
            listOf(
                PermanentSpeedRange("1", 0.0, 10.0, freight = 80),
                PermanentSpeedRange("1", 10.0, 10.2, freight = 60),
                PermanentSpeedRange("1", 10.2, 20.0, freight = 80),
            ), "1", PermanentSpeedCategory.FREIGHT, 20.0, 1, 0.0,
        )
        assertEquals(10.0, nearestPermanentSpeedChange(changes, 8.5, 1)?.axisKm)
        assertEquals(10.2, nearestPermanentSpeedChange(changes, 10.1, 1)?.axisKm)
        assertNull(nearestPermanentSpeedChange(changes, 10.2, 1))
        // Обратное направление: ближайшая смена - по ходу (в сторону убывания км), а не по минимуму оси.
        val reverse = permanentSpeedChangesForTrain(
            listOf(
                PermanentSpeedRange("1", 0.0, 10.0, freight = 80),
                PermanentSpeedRange("1", 10.0, 10.2, freight = 60),
                PermanentSpeedRange("1", 10.2, 20.0, freight = 80),
            ), "1", PermanentSpeedCategory.FREIGHT, 20.0, -1, 0.0,
        )
        assertEquals(10.2, nearestPermanentSpeedChange(reverse, 10.3, -1)?.axisKm)
        assertEquals(10.0, nearestPermanentSpeedChange(reverse, 10.1, -1)?.axisKm)
        assertNull(nearestPermanentSpeedChange(reverse, 10.0, -1))
    }

    @Test fun ownerCaseHeadBeyondDecreaseBoundaryAlreadyShowsNewSpeed() {
        // Поездка 29.11.2026: «Лужская — Луга», поезд 832 м, голова в 90 м за границей снижения 80 -> 40 (ось 113,749);
        // панель показывала «80 → 40 через 744 м» и предупреждение при настройке 1,5 км не звучало.
        val series = listOf(
            PermanentSpeedRange("2", 0.0, 113.749, freight = 80),
            PermanentSpeedRange("2", 113.749, 115.839, freight = 40),
            PermanentSpeedRange("2", 115.839, 205.408, freight = 80),
        )
        val category = PermanentSpeedCategory.FREIGHT
        val (from, to) = occupiedTrainRangeKm(113.839, 0.832, 1)!!
        assertEquals(40, permanentSpeedForOccupiedRange(series, "2", category, from, to))
        val changes = permanentSpeedChanges(series, "2", category, 205.408, reversed = false)
        assertEquals(listOf(PermanentSpeedChange(113.749, 80, 40), PermanentSpeedChange(115.839, 40, 80)), changes)
        // Снижение уже позади головы: впереди на панели только повышение, до выхода хвоста из зоны 40.
        val ahead = changes.mapNotNull { change ->
            permanentSpeedChangeDistanceKm(change, 113.839, 1, 0.832)?.let { change to it }
        }.filter { it.second > 1e-6 }
        assertEquals(listOf(changes[1]), ahead.map { it.first })
        assertEquals(2.832, ahead.single().second, 1e-6)
        // Пока голова не дошла до снижения - «через N м» от локомотива до границы.
        assertEquals(0.9, permanentSpeedChangeDistanceKm(changes[0], 112.849, 1, 0.832)!!, 1e-6)
        // Предупреждение о повышении - за 1,5 км от локомотива до границы; новая скорость - когда хвост вышел из зоны 40.
        assertEquals(1.5, permanentSpeedChangeAheadKm(changes[1], 114.339, 1)!!, 1e-6)
        val effective = permanentSpeedChangesForTrain(series, "2", category, 205.408, 1, 0.832)
        assertNull(permanentSpeedChangeTakenEffect(116.5, 116.6, 1, effective))
        assertEquals(PermanentSpeedChange(115.839 + 0.832, 40, 80), permanentSpeedChangeTakenEffect(116.6, 116.7, 1, effective))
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

class PermanentSpeedAnnouncementTest {
    private val decrease = PermanentSpeedChange(10.0, 80, 40)
    private val increase = PermanentSpeedChange(11.0, 40, 80)
    private val nothing = PermanentSpeedAnnouncement.Decision.Nothing

    @Test fun bothChangesAreSpokenOnceWhenTheyTakeEffect() {
        val s = PermanentSpeedAnnouncement()
        assertEquals(nothing, s.update(null, 80, moving = true, onRestriction = false))
        assertEquals(PermanentSpeedAnnouncement.Decision.Speak(40, increase = false, afterExit = false),
            s.update(decrease, 40, moving = true, onRestriction = true))
        assertEquals(nothing, s.update(null, 40, moving = true, onRestriction = false))
        assertEquals(PermanentSpeedAnnouncement.Decision.Speak(80, increase = true, afterExit = false),
            s.update(increase, 80, moving = true, onRestriction = false))
        assertEquals(nothing, s.update(null, 80, moving = true, onRestriction = false))
    }

    @Test fun increaseInsideARestrictionWaitsForTheExitAndForMotion() {
        val s = PermanentSpeedAnnouncement()
        assertEquals(nothing, s.update(increase, 80, moving = true, onRestriction = true))
        assertEquals(nothing, s.update(null, 80, moving = false, onRestriction = false))
        assertEquals(PermanentSpeedAnnouncement.Decision.Speak(80, increase = true, afterExit = true),
            s.update(null, 80, moving = true, onRestriction = false))
        assertEquals(nothing, s.update(null, 80, moving = true, onRestriction = false))
    }

    @Test fun aNewDecreaseDataGapOrResetInvalidatesADeferredIncrease() {
        val s = PermanentSpeedAnnouncement()
        s.update(increase, 80, moving = true, onRestriction = true)
        assertEquals(PermanentSpeedAnnouncement.Decision.Speak(40, increase = false, afterExit = false),
            s.update(decrease.copy(axisKm = 12.0), 40, moving = true, onRestriction = true))
        assertEquals(nothing, s.update(null, 40, moving = true, onRestriction = false))
        s.update(increase, 80, moving = true, onRestriction = true)
        assertEquals(nothing, s.update(null, null, moving = true, onRestriction = false))
        assertEquals(nothing, s.update(null, 80, moving = true, onRestriction = false))
        s.update(increase, 80, moving = true, onRestriction = true)
        assertEquals(nothing, s.update(null, 80, moving = true, onRestriction = false, reset = true))
    }
}
