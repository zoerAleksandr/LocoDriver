package com.z_company.domain.track

import com.z_company.domain.autorecord.MotionSample
import com.z_company.domain.track.BrakeTestAnnouncements.Event
import com.z_company.domain.track.BrakeTestAnnouncements.Reason
import com.z_company.domain.track.BrakeTestAnnouncements.StationTimes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class BrakeTestAnnouncementsTest {
    private val stations = listOf(SectionStation(0.0, "A"), SectionStation(5.0, "B"), SectionStation(10.0, "C"), SectionStation(15.0, "D"))
    private val reversePlace = SectionBrakeTest(2.0, direction = BrakeTestDirection.REVERSE)
    private val place = SectionBrakeTest(7.0, direction = BrakeTestDirection.FORWARD)
    private val nextPlace = SectionBrakeTest(9.0, direction = BrakeTestDirection.FORWARD)
    /** Место на первом перегоне (A — B). */
    private val firstPlace = SectionBrakeTest(3.0, direction = BrakeTestDirection.FORWARD)
    private val tests = listOf(reversePlace, place, nextPlace)
    private val withFirst = listOf(reversePlace, firstPlace, place, nextPlace)

    private fun record(order: Int, arrivalMs: Long?, departureMs: Long?) = StationTimes(order, arrivalMs, departureMs)

    private val delay = BrakeTestAnnouncements.DECISION_DELAY_MS
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private val workStarted = t0 - 50 * min

    /** Станции поезда: первоначальная (отправление час назад), промежуточная B без времён, конечная C. */
    private val initialOld = listOf(record(0, null, t0 - 60 * min), record(1, null, null), record(2, null, null))

    @Test fun passengerLabelRestrictsTestsByTrainNumber() {
        val passengerPlace = place.copy(label = "Для ПАСС. поездов")
        val places = listOf(passengerPlace, nextPlace)
        fun applicable(number: String?) = places.filter { it.appliesToTrain(SpeedScale.isPassengerTrainNumber(number)) }

        assertEquals(places, applicable("№ 145А"))
        assertEquals(places, applicable("6001"))
        assertEquals(listOf(nextPlace), applicable("2501"))
        assertEquals(listOf(nextPlace), applicable("7631"))
        assertEquals(listOf(nextPlace), applicable(""))
        assertEquals(listOf(nextPlace), applicable(null))
    }

    @Test fun excludedPassengerPlaceIsNotAnnouncedEvenWithAnExistingTarget() {
        val passengerPlace = place.copy(label = "пасс")
        val all = listOf(passengerPlace, nextPlace)
        val freight = all.filter { it.appliesToTrain(isPassenger = false) }
        val state = BrakeTestAnnouncements()
        state.observeStationTimes(listOf(record(0, null, t0)), t0 + delay, passenger = true, workStartedMs = t0)
        assertEquals(listOf(Event.Stretch(passengerPlace, Reason.INITIAL)), state.updatePosition(6.0, 1, true, stations, all))

        assertEquals(emptyList(), state.approachTargets(6.0, 1, true, freight) { it == passengerPlace })
        assertEquals(emptyList(), state.updatePosition(7.01, 1, true, stations, freight))
    }

    @Test fun markedPlacesAreAnnouncedWithoutDepartureAndWithOrdinaryAlertsOff() {
        val state = BrakeTestAnnouncements()
        val marked = setOf(firstPlace, place, nextPlace, reversePlace)
        val unmarked = firstPlace.copy(km = 8.0)
        val places = listOf(nextPlace, reversePlace, unmarked, place, firstPlace)

        assertEquals(listOf(place, nextPlace), state.approachTargets(6.0, 1, false, places) { it in marked })
        assertEquals(listOf(reversePlace), state.approachTargets(6.0, -1, false, places) { it in marked })
        assertEquals(emptyList(), state.approachTargets(6.0, 0, false, places) { it in marked })
        assertEquals(listOf(nextPlace), state.approachTargets(7.0, 1, false, places) { it in marked })
        assertEquals(emptyList(), state.approachTargets(6.0, 1, false, places) { false })
    }

    @Test fun ordinaryAndMarkedApproachesShareOneTarget() {
        val state = BrakeTestAnnouncements()
        state.observeStationTimes(listOf(record(0, null, t0)), t0 + delay, passenger = false, workStartedMs = workStarted)
        assertEquals(listOf(Event.Stretch(place, Reason.INITIAL)), state.updatePosition(6.0, 1, true, stations, tests))

        assertEquals(listOf(place, nextPlace), state.approachTargets(6.0, 1, true, tests) { true })
        assertEquals(listOf(place), state.approachTargets(6.0, 1, true, tests) { false })
        assertEquals(listOf(nextPlace), state.approachTargets(6.0, 1, false, tests) { it == nextPlace })
        assertEquals(listOf(Event.AtPlace(place)), state.updatePosition(7.01, 1, true, stations, tests))
    }

    // --- постоянные места («напоминать всегда»): перегон + «сейчас», без привязки к отправлению ---

    @Test fun markedPlacesSpeakOnStretchEntryAndAtThePlace() {
        val state = BrakeTestAnnouncements()
        assertEquals(listOf(Event.Stretch(place, Reason.MARKED)), state.updateMarkedPlaces(5.2, 1, true, stations, tests, "s") { it == place })
        assertEquals(emptyList(), state.updateMarkedPlaces(5.5, 1, true, stations, tests, "s") { it == place }, "на перегоне один раз")
        assertEquals(listOf(Event.AtPlace(place)), state.updateMarkedPlaces(7.05, 1, true, stations, tests, "s") { it == place })
        assertEquals(emptyList(), state.updateMarkedPlaces(7.2, 1, true, stations, tests, "s") { it == place }, "в месте один раз")
    }

    @Test fun markedPlacesWaitForMovementAndSilenceUnknownDirection() {
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.updateMarkedPlaces(5.2, 1, false, stations, tests, "s") { it == place }, "на стоянке тишина")
        assertEquals(listOf(Event.Stretch(place, Reason.MARKED)), state.updateMarkedPlaces(5.3, 1, true, stations, tests, "s") { it == place })
        assertEquals(emptyList(), state.updateMarkedPlaces(5.4, 0, true, stations, tests, "s") { it == place })
    }

    @Test fun markedPlaceBehindTheFirstFixStaysSilent() {
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.updateMarkedPlaces(7.2, 1, true, stations, tests, "s") { it == place })
        assertEquals(emptyList(), state.updateMarkedPlaces(7.3, 1, true, stations, tests, "s") { it == place }, "место не видели впереди")
    }

    @Test fun markedStretchAnnouncesTheFirstPlaceAndPassesEachAtItsPlace() {
        val state = BrakeTestAnnouncements()
        assertEquals(listOf(Event.Stretch(place, Reason.MARKED)), state.updateMarkedPlaces(5.2, 1, true, stations, tests, "s") { true })
        assertEquals(emptyList(), state.updateMarkedPlaces(5.4, 1, true, stations, tests, "s") { true }, "второе место перегона не объявляется на перегоне")
        assertEquals(listOf(Event.AtPlace(place), Event.AtPlace(nextPlace)), state.updateMarkedPlaces(9.05, 1, true, stations, tests, "s") { true })
    }

    @Test fun markedPlacesFollowDirectionAndResetOnChange() {
        val state = BrakeTestAnnouncements()
        assertEquals(
            listOf(Event.Stretch(reversePlace, Reason.MARKED)),
            state.updateMarkedPlaces(4.8, -1, true, stations, tests, "s") { it == reversePlace },
        )
        // Смена направления сбрасывает состояние: место прямого направления объявится заново.
        assertEquals(listOf(Event.Stretch(place, Reason.MARKED)), state.updateMarkedPlaces(5.2, 1, true, stations, tests, "s") { true })
    }

    private fun BrakeTestAnnouncements.update(
        headKm: Double,
        direction: Int,
        moving: Boolean,
        nowMs: Long,
        stations: List<SectionStation>,
        tests: List<SectionBrakeTest>,
        records: List<StationTimes>,
        passenger: Boolean,
        workStartedMs: Long = workStarted,
    ): List<Event> {
        observeStationTimes(records, nowMs, passenger, workStartedMs)
        return updatePosition(headKm, direction, moving, stations, tests)
    }

    @Test fun departuresBeforeCurrentWorkPeriodNeverAnnounce() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0 - 3 * 60 * min), record(1, t0 - 40 * min, t0 - 20 * min), record(2, null, null))
        for (km in listOf(0.5, 1.0, 3.0, 6.9, 7.1, 8.0, 12.0)) {
            assertEquals(emptyList(), state.update(km, 1, true, t0 + 15 * min, stations, withFirst, records, false, t0), "км $km")
        }
    }

    @Test fun decisionWaitsForTwoMinutesAfterTheRecordedDeparture() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0), record(1, null, null))
        assertEquals(emptyList(), state.update(2.0, 1, true, t0 + delay - 1, stations, withFirst, records, false), "время должно успеть записаться")
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(2.0, 1, true, t0 + delay, stations, withFirst, records, false))
    }

    @Test fun chainEndsAtThePlaceAndIsNotRepeatedForTheSameDeparture() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0), record(1, null, null))
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(2.0, 1, true, t0 + delay, stations, withFirst, records, false))
        assertEquals(firstPlace, state.target)
        assertEquals(emptyList(), state.update(2.5, 1, true, t0 + delay + 1000, stations, withFirst, records, false), "на перегоне говорят один раз")
        assertEquals(listOf(Event.AtPlace(firstPlace)), state.update(3.05, 1, true, t0 + 5 * min, stations, withFirst, records, false))
        assertNull(state.target)
        assertEquals(emptyList(), state.update(7.05, 1, true, t0 + 6 * min, stations, withFirst, records, false), "следующее место не объявляется")
        assertEquals(emptyList(), state.update(7.1, 1, true, t0 + 8 * min, stations, withFirst, records, false), "то же отправление не включает цепочку снова")
    }

    @Test fun intermediateDepartureNeedsRecordedDwell() {
        fun firstEvent(dwellMs: Long, passenger: Boolean): List<Event> {
            val records = listOf(record(0, null, t0 - 3 * 60 * min), record(1, t0 - dwellMs, t0), record(2, null, null))
            return BrakeTestAnnouncements().update(6.0, 1, true, t0 + delay, stations, tests, records, passenger)
        }
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), firstEvent(30 * min, passenger = false))
        assertEquals(emptyList(), firstEvent(29 * min, passenger = false))
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), firstEvent(20 * min, passenger = true))
        assertEquals(emptyList(), firstEvent(19 * min, passenger = true))
    }

    @Test fun departureRecordedWhileMovingStillCounts() {
        // Тест юзера: станция пройдена без остановки, стоянка > 30 минут записана в «Поезде» с отправлением t0.
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.update(5.4, 1, true, t0 + 60_000, stations, tests, initialOld, false), "записи нет - тишина")
        val entered = listOf(initialOld[0], record(1, t0 - 36 * min, t0), initialOld[2])
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), state.update(5.6, 1, true, t0 + 2 * min, stations, tests, entered, false))
        assertEquals(listOf(Event.AtPlace(place)), state.update(7.05, 1, true, t0 + 4 * min, stations, tests, entered, false))
    }

    @Test fun recordThatComesLateStillCountsForTheTrackedTrain() {
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.update(5.4, 1, true, t0 + 9 * min, stations, tests, initialOld, false))
        val recorded = listOf(initialOld[0], record(1, t0 - 36 * min, t0), initialOld[2])
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), state.update(5.5, 1, true, t0 + 25 * min, stations, tests, recorded, false))
    }

    @Test fun firstOpeningAfterDepartureUsesFirstPlaceFromOrigin() {
        val now = t0 + 40 * min
        val recorded = listOf(record(0, null, t0), record(1, t0 + 20 * min, t0 + 22 * min), initialOld[2])
        val beforePlace = BrakeTestAnnouncements().apply { reset(now) }
        beforePlace.observeStationTimes(recorded, now, passenger = false, workStartedMs = workStarted)
        assertEquals(emptyList(), beforePlace.updatePosition(6.5, 1, true, stations, tests), "место отправления неизвестно")
        assertEquals(
            listOf(Event.Stretch(place, Reason.INITIAL)),
            beforePlace.updatePosition(6.5, 1, true, stations, tests, sectionId = "section", departureKm = 0.0),
        )

        val afterPlace = BrakeTestAnnouncements().apply { reset(now) }
        afterPlace.observeStationTimes(recorded, now, passenger = false, workStartedMs = workStarted)
        assertEquals(emptyList(), afterPlace.updatePosition(8.0, 1, true, stations, tests, sectionId = "section", departureKm = 0.0))
        assertEquals(BrakeTestAnnouncements.Progress(place.locationOn("section"), BrakeTestAnnouncements.Phase.PASSED), afterPlace.progress)
        assertFalse(afterPlace.isArmed)
    }

    @Test fun restoredAnnouncementKeepsThePointAndSkipsTheIntro() {
        val now = t0 + 40 * min
        val records = listOf(record(0, null, t0))
        val location = place.locationOn("section")
        val selected = BrakeTestAnnouncements.Progress(location, BrakeTestAnnouncements.Phase.SELECTED)
        val beforeRestart = BrakeTestAnnouncements().apply { reset(t0 - min) }
        beforeRestart.observeStationTimes(records, t0 + delay, passenger = false, workStartedMs = workStarted)
        assertEquals(listOf(Event.Stretch(place, Reason.INITIAL)), beforeRestart.updatePosition(6.0, 1, true, stations, tests, sectionId = "section"))
        assertEquals(selected, beforeRestart.progress)
        val afterInterruption = BrakeTestAnnouncements().apply { reset(now) }
        afterInterruption.observeStationTimes(records, now, passenger = false, workStartedMs = workStarted)
        afterInterruption.restoreProgress(selected)
        assertEquals(
            listOf(Event.Stretch(place, Reason.INITIAL)),
            afterInterruption.updatePosition(6.5, 1, true, stations, tests, sectionId = "section"),
        )

        beforeRestart.markAnnounced(location)
        val announced = selected.copy(phase = BrakeTestAnnouncements.Phase.ANNOUNCED)
        assertEquals(announced, beforeRestart.progress)

        val afterRestart = BrakeTestAnnouncements().apply { reset(now) }
        afterRestart.observeStationTimes(records, now, passenger = false, workStartedMs = workStarted)
        afterRestart.restoreProgress(announced)
        assertEquals(emptyList(), afterRestart.updatePosition(6.5, 1, true, stations, tests, sectionId = "section"))
        assertEquals(place, afterRestart.target)
        assertEquals(listOf(place), afterRestart.approachTargets(6.5, 1, true, tests) { false })
        assertEquals(listOf(Event.AtPlace(place)), afterRestart.updatePosition(7.05, 1, true, stations, tests, sectionId = "section"))
        val passed = selected.copy(phase = BrakeTestAnnouncements.Phase.PASSED)
        assertEquals(passed, afterRestart.progress)

        val afterPass = BrakeTestAnnouncements().apply { reset(now + min) }
        afterPass.observeStationTimes(records, now + min, passenger = false, workStartedMs = workStarted)
        afterPass.restoreProgress(passed)
        assertEquals(emptyList(), afterPass.updatePosition(8.0, 1, true, stations, tests, sectionId = "section"))
        assertNull(afterPass.target)
    }

    @Test fun lateOpeningAfterDepartureFromAnOffAxisParkUsesTheSectionStart() {
        val now = t0 + 40 * min
        val recorded = listOf(record(0, null, t0).copy(name = "Лужская (Нефтяной парк)"))
        val state = BrakeTestAnnouncements().apply { reset(now) }
        state.observeStationTimes(recorded, now, passenger = false, workStartedMs = workStarted)
        val departure = requireNotNull(state.departure)
        val section = SectionProfile(
            "luga", "Лужская — Луга", "Лужская", "Луга", 205.408, "axis",
            SectionAxis("luga", "axis", listOf(AxisPoint(0.0, 59.63, 28.51), AxisPoint(205.408, 58.74, 29.85))),
            emptyList(), emptyList(),
            listOf(SectionStation(0.0, "Лужская"), SectionStation(12.693, "Котлы-2"), SectionStation(25.732, "Разъезд 135 км")),
        )
        val point133 = SectionBrakeTest(24.131, direction = BrakeTestDirection.FORWARD, railKm = 133, picket = 5)
        val departureKm = BrakeTestAnnouncements.departureKm(section, departure, 1, emptyList())
        assertEquals(0.0, departureKm)
        assertNull(BrakeTestAnnouncements.departureKm(section, departure, -1, emptyList()))
        assertEquals(
            listOf(Event.Stretch(point133, Reason.INITIAL)),
            state.updatePosition(17.0, 1, true, section.stations, listOf(point133), section.id, departureKm),
        )
    }

    @Test fun departureTimeEnteredInAdvanceWaits() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0 + 3 * min), record(1, null, null))
        assertEquals(emptyList(), state.update(0.3, 1, true, t0 + 4 * min, stations, withFirst, records, false))
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(0.4, 1, true, t0 + 5 * min, stations, withFirst, records, false))
    }

    @Test fun missingArrivalWaitsForTheRecordForTheTrackedTrain() {
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.update(5.4, 1, true, t0 + delay, stations, tests, initialOld, false))
        val noArrival = listOf(initialOld[0], record(1, null, t0), initialOld[2])
        assertEquals(emptyList(), state.update(5.5, 1, true, t0 + 3 * min, stations, tests, noArrival, false), "прибытия нет - ждём")
        val recorded = listOf(initialOld[0], record(1, t0 - 36 * min, t0), initialOld[2])
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), state.update(5.6, 1, true, t0 + 20 * min, stations, tests, recorded, false))

    }

    @Test fun announcementsWaitForMovement() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0), record(1, null, null))
        assertEquals(emptyList(), state.update(5.15, 1, false, t0 + delay, stations, tests, records, false), "на стоянке тишина")
        assertEquals(listOf(Event.Stretch(place, Reason.INITIAL)), state.update(5.16, 1, true, t0 + delay + 1000, stations, tests, records, false))
    }

    @Test fun decisionIsMadeEvenWhileDirectionIsUnknown() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0), record(1, null, null))
        assertEquals(emptyList(), state.update(2.0, 0, true, t0 + delay, stations, withFirst, records, false))
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(2.1, 1, true, t0 + delay + 1000, stations, withFirst, records, false))
    }

    @Test fun passingStationRecordIsNotADeparture() {
        val state = BrakeTestAnnouncements()
        val records = listOf(initialOld[0], record(1, t0 - min, null), initialOld[2])
        assertEquals(emptyList(), state.update(6.0, 1, true, t0 + delay, stations, tests, records, false))
    }

    @Test fun longDwellBeforeStationUsesTheNextStretchAndSupersedesInitialDeparture() {
        val state = BrakeTestAnnouncements()
        val departure = t0 - 42 * min
        val initial = listOf(record(0, null, departure - 4 * min), initialOld[1], initialOld[2])
        assertEquals(emptyList(), state.update(4.0, 1, true, departure, stations, tests, initial, false))

        val afterDwell = listOf(initial[0], record(1, departure, t0), initialOld[2])
        assertEquals(emptyList(), state.update(4.8, 1, true, t0 + delay, stations, tests, afterDwell, false))
        assertEquals(
            listOf(Event.Stretch(place, Reason.AFTER_DWELL)),
            state.update(5.1, 1, true, t0 + 4 * min, stations, tests, afterDwell, false),
        )
        assertEquals(emptyList(), state.update(4.99, 1, true, t0 + 4 * min + 1_000L, stations, tests, afterDwell, false))
        assertEquals(emptyList(), state.update(5.12, 1, true, t0 + 4 * min + 2_000L, stations, tests, afterDwell, false))
        assertEquals(place, state.target)
    }

    @Test fun confirmedGpsDepartureWithRecordedArrivalWaitsForTheStretchAndSoundsOnce() {
        val state = BrakeTestAnnouncements()
        val arrival = t0 - 70 * min
        val awaitingDeparture = listOf(initialOld[0], record(1, arrival, null), initialOld[2])
        observeDwell(state, arrival + 20_000L)
        assertEquals(emptyList(), state.update(10.3, -1, true, t0 + min, stations, tests, awaitingDeparture, false))
        state.resetStretch()
        assertEquals(
            listOf(Event.Stretch(reversePlace, Reason.AFTER_DWELL)),
            state.update(4.8, -1, true, t0 + 34 * min, stations, tests, awaitingDeparture, false),
        )
        val savedDeparture = requireNotNull(state.departure)
        val restored = BrakeTestAnnouncements().apply { reset(t0 + 35 * min) }
        restored.observeStationTimes(awaitingDeparture, t0 + 35 * min, passenger = false, workStartedMs = workStarted) { station ->
            savedDeparture.timeMs.takeIf { station.id == savedDeparture.station.id && station.arrivalMs == arrival }
        }
        assertEquals(savedDeparture.key, restored.departure?.key)
        restored.restoreProgress(state.progress)
        assertEquals(
            listOf(Event.Stretch(reversePlace, Reason.AFTER_DWELL)),
            restored.updatePosition(4.5, -1, true, stations, tests),
        )
        assertEquals(listOf(Event.AtPlace(reversePlace)), state.update(1.9, -1, true, t0 + 40 * min, stations, tests, awaitingDeparture, false))

        val recorded = listOf(initialOld[0], record(1, arrival, t0 + 40 * min), initialOld[2])
        assertEquals(emptyList(), state.update(1.8, -1, true, t0 + 42 * min, stations, tests, recorded, false))
        assertFalse(state.isArmed)
        assertNull(state.target)
    }

    @Test fun absentOrUnrelatedArrivalCannotUseGpsDeparture() {
        val state = BrakeTestAnnouncements()
        val arrival = t0 - 36 * min
        observeDwell(state, arrival)
        assertEquals(emptyList(), state.update(5.1, 1, true, t0 + min, stations, tests, initialOld, false))
        val unrelated = listOf(initialOld[0], record(1, arrival - 8 * min, null), initialOld[2])
        assertEquals(emptyList(), state.update(5.2, 1, true, t0 + min, stations, tests, unrelated, false))
    }

    @Test fun gapInGpsCannotCountAsLongDwell() {
        val state = BrakeTestAnnouncements()
        val arrival = t0 - 36 * min
        for (offset in 0L..60_000L step 10_000L) {
            state.observeMotion(MotionSample(arrival + offset, 0.0, 0.0, 0.0, 5f))
        }
        observeDeparture(state)
        val records = listOf(initialOld[0], record(1, arrival, null), initialOld[2])
        assertEquals(emptyList(), state.update(5.1, 1, true, t0 + min, stations, tests, records, false))
    }

    @Test fun falseSpeedWithUnchangedCoordinatesDoesNotConfirmDeparture() {
        val state = BrakeTestAnnouncements()
        val arrival = t0 - 36 * min
        observeStanding(state, arrival)
        for (offset in 0L..60_000L step 10_000L) {
            state.observeMotion(MotionSample(t0 + offset, 0.0, 0.0, 12.0, 5f))
        }
        val records = listOf(initialOld[0], record(1, arrival, null), initialOld[2])
        assertEquals(emptyList(), state.update(5.1, 1, true, t0 + min, stations, tests, records, false))
    }

    @Test fun aSingleCoordinateJumpDoesNotConfirmDeparture() {
        val state = BrakeTestAnnouncements()
        val arrival = t0 - 36 * min
        observeStanding(state, arrival)
        for (offset in 0L..60_000L step 10_000L) {
            val longitude = if (offset == 0L) 0.0 else 0.0009
            state.observeMotion(MotionSample(t0 + offset, 0.0, longitude, 12.0, 5f))
        }
        val records = listOf(initialOld[0], record(1, arrival, null), initialOld[2])
        assertEquals(emptyList(), state.update(5.1, 1, true, t0 + min, stations, tests, records, false))
    }

    @Test fun unreliableFixRestartsMovementConfirmation() {
        val state = BrakeTestAnnouncements()
        val arrival = t0 - 36 * min
        observeStanding(state, arrival)
        for (step in 0..5) {
            val accuracy = if (step == 2) 100f else 5f
            state.observeMotion(MotionSample(t0 + step * 10_000L, 0.0, step * 0.0003, 12.0, accuracy))
        }
        val records = listOf(initialOld[0], record(1, arrival, null), initialOld[2])
        assertEquals(emptyList(), state.update(5.1, 1, true, t0 + 50_000L, stations, tests, records, false))
        state.observeMotion(MotionSample(t0 + min, 0.0, 0.0018, 12.0, 5f))
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), state.update(5.2, 1, true, t0 + min, stations, tests, records, false))
    }

    private fun observeStanding(state: BrakeTestAnnouncements, arrival: Long) {
        for (time in arrival until t0 step 10_000L) {
            state.observeMotion(MotionSample(time, 0.0, 0.0, 0.0, 5f))
        }
    }

    private fun observeDeparture(state: BrakeTestAnnouncements) {
        for (step in 0..3) {
            state.observeMotion(MotionSample(t0 + step * 10_000L, 0.0, step * 0.0003, 12.0, 5f))
        }
    }

    private fun observeDwell(state: BrakeTestAnnouncements, arrival: Long) {
        observeStanding(state, arrival)
        observeDeparture(state)
    }

    @Test fun stretchWithoutAPlaceWaitsForTheNextStretch() {
        val state = BrakeTestAnnouncements()
        val far = SectionBrakeTest(12.0, direction = BrakeTestDirection.FORWARD)
        val records = listOf(record(0, null, t0), record(1, null, null))
        assertEquals(emptyList(), state.update(5.6, 1, true, t0 + delay, stations, listOf(far), records, false), "на этом перегоне места нет")
        assertNull(state.target)
        assertEquals(listOf(Event.Stretch(far, Reason.INITIAL)), state.update(10.2, 1, true, t0 + delay + 60_000, stations, listOf(far), records, false))
    }

    @Test fun departureOfSelectedTrainSurvivesFirstAxisFixInTheMiddleOfALaterStretch() {
        val records = listOf(record(0, null, t0), record(1, null, null), record(2, null, null))
        val far = SectionBrakeTest(14.0, direction = BrakeTestDirection.FORWARD)

        val secondStretch = BrakeTestAnnouncements().apply { reset(t0 - min) }
        assertEquals(
            listOf(Event.Stretch(place, Reason.INITIAL)),
            secondStretch.update(6.5, 1, true, t0 + 15 * min, stations, tests, records, false),
        )
        assertEquals(listOf(Event.AtPlace(place)), secondStretch.updatePosition(7.05, 1, true, stations, tests))

        val thirdStretch = BrakeTestAnnouncements().apply { reset(t0 - min) }
        thirdStretch.observeStationTimes(records, t0 + delay, passenger = false, workStartedMs = workStarted)
        thirdStretch.observeStationTimes(records, t0 + 45 * min, passenger = false, workStartedMs = workStarted)
        assertEquals(
            listOf(Event.Stretch(far, Reason.INITIAL)),
            thirdStretch.updatePosition(12.0, 1, true, stations, listOf(far)),
        )
        assertEquals(emptyList(), thirdStretch.updatePosition(12.1, 1, true, stations, listOf(far)))
    }

    @Test fun reverseDepartureUsesTheReversePlace() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0), record(1, null, null))
        assertEquals(listOf(Event.Stretch(reversePlace, Reason.INITIAL)), state.update(4.8, -1, true, t0 + delay, stations, tests, records, false))
        assertEquals(listOf(Event.AtPlace(reversePlace)), state.update(1.9, -1, true, t0 + delay + 1000, stations, tests, records, false))
    }

    @Test fun sectionChangeKeepsTheNeedAndResetDecidesAnew() {
        val records = listOf(record(0, null, t0), record(1, null, null))
        val state = BrakeTestAnnouncements()
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(2.0, 1, true, t0 + delay, stations, withFirst, records, false))
        state.resetStretch()
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(2.1, 1, true, t0 + delay + 1000, stations, withFirst, records, false))
        // После повторного выбора поезда нужен либо старт на оси, либо сохранённая точка.
        state.reset(t0 + 3 * min)
        state.observeStationTimes(records, t0 + 3 * min, passenger = false, workStartedMs = workStarted)
        assertEquals(emptyList(), state.updatePosition(2.2, 1, true, stations, withFirst))
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.updatePosition(2.2, 1, true, stations, withFirst, departureKm = 0.0))
    }
}
