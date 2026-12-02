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
    private val window = BrakeTestAnnouncements.DECISION_WINDOW_MS
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    /** Станции поезда: первоначальная (отправление час назад), промежуточная B без времён, конечная C. */
    private val initialOld = listOf(record(0, null, t0 - 60 * min), record(1, null, null), record(2, null, null))

    @Test fun oldDeparturesNeverAnnounce() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0 - 3 * 60 * min), record(1, t0 - 40 * min, t0 - 20 * min), record(2, null, null))
        for (km in listOf(0.5, 1.0, 3.0, 6.9, 7.1, 8.0, 12.0)) {
            assertEquals(emptyList(), state.update(km, 1, true, t0 + 15 * min, stations, withFirst, records, false), "км $km")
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

    @Test fun recordThatComesLateStillCountsWithinTheWindow() {
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.update(5.4, 1, true, t0 + 9 * min, stations, tests, initialOld, false))
        val recorded = listOf(initialOld[0], record(1, t0 - 36 * min, t0), initialOld[2])
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), state.update(5.5, 1, true, t0 + 9 * min + 1000, stations, tests, recorded, false))
    }

    @Test fun recordThatComesTooLateIsIgnored() {
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.update(5.4, 1, true, t0 + window + 1, stations, tests, initialOld, false))
        val recorded = listOf(initialOld[0], record(1, t0 - 36 * min, t0), initialOld[2])
        assertEquals(emptyList(), state.update(5.5, 1, true, t0 + window + 2 * min, stations, tests, recorded, false))
    }

    @Test fun departureTimeEnteredInAdvanceWaits() {
        val state = BrakeTestAnnouncements()
        val records = listOf(record(0, null, t0 + 3 * min), record(1, null, null))
        assertEquals(emptyList(), state.update(0.3, 1, true, t0 + 4 * min, stations, withFirst, records, false))
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(0.4, 1, true, t0 + 5 * min, stations, withFirst, records, false))
    }

    @Test fun missingArrivalWaitsForTheRecordOnlyWithinTheWindow() {
        val state = BrakeTestAnnouncements()
        assertEquals(emptyList(), state.update(5.4, 1, true, t0 + delay, stations, tests, initialOld, false))
        val noArrival = listOf(initialOld[0], record(1, null, t0), initialOld[2])
        assertEquals(emptyList(), state.update(5.5, 1, true, t0 + 3 * min, stations, tests, noArrival, false), "прибытия нет - ждём")
        val recorded = listOf(initialOld[0], record(1, t0 - 36 * min, t0), initialOld[2])
        assertEquals(listOf(Event.Stretch(place, Reason.AFTER_DWELL)), state.update(5.6, 1, true, t0 + 4 * min, stations, tests, recorded, false))

        val late = BrakeTestAnnouncements()
        assertEquals(emptyList(), late.update(5.4, 1, true, t0 + window + 1, stations, tests, noArrival, false))
        assertEquals(emptyList(), late.update(5.5, 1, true, t0 + window + 2 * min, stations, tests, recorded, false))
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
        // Смена поезда: решение принимается заново по тому же отправлению, пока оно недавнее.
        state.reset()
        assertEquals(listOf(Event.Stretch(firstPlace, Reason.INITIAL)), state.update(2.2, 1, true, t0 + 3 * min, stations, withFirst, records, false))
        val stateLater = BrakeTestAnnouncements()
        assertEquals(emptyList(), stateLater.update(2.2, 1, true, t0 + window + 1, stations, withFirst, records, false), "отправление давно")
    }
}
