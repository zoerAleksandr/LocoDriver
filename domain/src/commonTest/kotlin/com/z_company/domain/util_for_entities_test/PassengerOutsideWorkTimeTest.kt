package com.z_company.domain.util_for_entities_test

import com.z_company.domain.entities.route.BasicData
import com.z_company.domain.entities.route.Passenger
import com.z_company.domain.entities.route.actualWorkStart
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.UtilsForEntities.getPassengerTimeOutsideWork
import com.z_company.domain.entities.route.UtilsForEntities.getWorkTime
import com.z_company.domain.entities.route.UtilsForEntities.getWorkTimeInMonth
import com.z_company.domain.entities.Day
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.TagForDay
import com.z_company.domain.util.TimeCalculationContext
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class PassengerOutsideWorkTimeTest {

    private val hour = 3_600_000L

    @Test
    fun passengerBeforeTurnaroundIsNotAddedTwice() {
        val route = Route(
            basicData = BasicData(timeStartWork = 15 * hour, timeEndWork = 20 * hour, timeStartWorkBeforeArrival = 8 * hour),
            passengers = mutableListOf(
                Passenger(
                    timeDeparture = 10 * hour,
                    timeArrival = 15 * hour,
                    isWorkStartByArrival = true
                )
            )
        )

        assertEquals(5 * hour, route.getPassengerTimeOutsideWork())
        assertEquals(12 * hour, route.getWorkTime())
    }

    @Test
    fun passengerBeforeArrivalBasedWorkStartIsAdded() {
        val route = Route(
            basicData = BasicData(timeStartWork = 15 * hour, timeEndWork = 20 * hour),
            passengers = mutableListOf(
                Passenger(
                    timeDeparture = 10 * hour,
                    timeArrival = 15 * hour,
                    isWorkStartByArrival = true
                )
            )
        )

        assertEquals(5 * hour, route.getPassengerTimeOutsideWork())
        assertEquals(10 * hour, route.getWorkTime())
    }

    @Test
    fun editedStartClipsPassengerTimeAndShift() {
        val route = Route(
            basicData = BasicData(timeStartWork = 15 * hour, timeEndWork = 20 * hour, timeStartWorkBeforeArrival = 12 * hour),
            passengers = mutableListOf(
                Passenger(
                    timeDeparture = 10 * hour,
                    timeArrival = 15 * hour,
                    isWorkStartByArrival = true
                )
            )
        )

        assertEquals(3 * hour, route.getPassengerTimeOutsideWork())
        assertEquals(8 * hour, route.getWorkTime())
    }

    @Test
    fun listCalculationMergesOverlappingTripsInsideShift() {
        val route = Route(
            basicData = BasicData(timeStartWork = 15 * hour, timeEndWork = 20 * hour, timeStartWorkBeforeArrival = 12 * hour),
            passengers = mutableListOf(
                Passenger(
                    timeDeparture = 9 * hour,
                    timeArrival = 15 * hour,
                    isWorkStartByArrival = true,
                ),
                Passenger(
                    timeDeparture = 10 * hour,
                    timeArrival = 13 * hour,
                    isWorkStartByArrival = true,
                ),
            ),
        )
        val month = MonthOfYear(
            year = 1970,
            month = 0,
            days = (1..31).map { Day(it, TagForDay.WORKING_DAY) },
        )
        val utc = TimeZone.UTC

        assertEquals(
            3 * hour,
            listOf(route).getPassengerTimeOutsideWork(
                month,
                TimeCalculationContext(localTZ = utc, crossMonthTZ = utc),
            ),
        )
    }

    @Test
    fun workStartGapOverOneMinuteCountsAsWorkedTime() {
        val minute = 60_000L
        val route = Route(
            basicData = BasicData(
                timeStartWork = 15 * hour + 5 * minute,
                timeEndWork = 20 * hour,
            ),
            passengers = mutableListOf(
                Passenger(
                    timeDeparture = 10 * hour,
                    timeArrival = 15 * hour,
                    isWorkStartByArrival = true,
                    workStartOffsetMinutes = 5,
                )
            )
        )

        assertEquals(5 * hour, route.getPassengerTimeOutsideWork())
        // Работа 4:55 + проезд 5:00 + ожидание 0:05.
        assertEquals(10 * hour, route.getWorkTime())
    }

    @Test
    fun workStartGapOfOneMinuteIsNotWorkedTime() {
        val minute = 60_000L
        val route = Route(
            basicData = BasicData(
                timeStartWork = 15 * hour + minute,
                timeEndWork = 20 * hour,
            ),
            passengers = mutableListOf(
                Passenger(
                    timeDeparture = 10 * hour,
                    timeArrival = 15 * hour,
                    isWorkStartByArrival = true,
                    workStartOffsetMinutes = 1,
                )
            )
        )

        assertEquals(10 * hour - minute, route.getWorkTime())
    }
    @Test
    fun legacyStartUsesFirstDepartureBeforeTurnaround() {
        val route = Route(
            basicData = BasicData(timeStartWork = 13 * hour, timeEndWork = 20 * hour),
            passengers = mutableListOf(
                Passenger(timeDeparture = 21 * hour, timeArrival = 22 * hour),
                Passenger(timeDeparture = 11 * hour, timeArrival = 13 * hour, isWorkStartByArrival = true),
                Passenger(timeDeparture = 8 * hour, timeArrival = 10 * hour),
            ),
        )
        assertEquals(8 * hour, route.actualWorkStart)
        assertEquals(12 * hour, route.getWorkTime())
    }

    @Test
    fun actualStartSurvivesSyncSerialization() {
        val original = BasicData(
            timeStartWork = 13 * hour,
            timeEndWork = 20 * hour,
            timeStartWorkBeforeArrival = 8 * hour,
        )
        val restored = Json.decodeFromString<BasicData>(Json.encodeToString(original))
        assertEquals(8 * hour, restored.timeStartWorkBeforeArrival)
        assertEquals(13 * hour, restored.timeStartWork)
    }

    @Test
    fun shiftStartingBeforeTurnaroundIsSplitAcrossMonths() {
        val februaryStart = 31 * 24 * hour
        val departure = februaryStart - 2 * hour
        val arrival = februaryStart + hour
        val route = Route(
            basicData = BasicData(
                timeStartWork = arrival,
                timeEndWork = februaryStart + 5 * hour,
                timeStartWorkBeforeArrival = departure,
            ),
            passengers = mutableListOf(
                Passenger(timeDeparture = departure, timeArrival = arrival, isWorkStartByArrival = true),
            ),
        )
        val context = TimeCalculationContext(localTZ = TimeZone.UTC, crossMonthTZ = TimeZone.UTC)
        assertEquals(2 * hour, route.getWorkTimeInMonth(MonthOfYear(year = 1970, month = 0), context))
        assertEquals(5 * hour, route.getWorkTimeInMonth(MonthOfYear(year = 1970, month = 1), context))
    }

}
