@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.z_company.domain.salary

import com.z_company.domain.entities.route.BasicData
import com.z_company.domain.entities.route.Passenger
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.Station
import com.z_company.domain.entities.route.Train
import com.z_company.domain.entities.setting.ServicePhase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class TravelCompensationTest {
    @Test
    fun recognizesReturnWithTrainAfterPassengerLegWithoutRest() {
        val route = Route(
            basicData = basic("12T09:00", "12T16:00"),
            trains = mutableListOf(train("Б", "А", "12T12:00")),
            passengers = mutableListOf(Passenger(
                stationDeparture = "А", stationArrival = "Б", timeDeparture = at("12T09:05"),
            )),
        )
        val compensation = calculate(listOf(route)).single()
        assertEquals(35_454, compensation.rateKopecks)
        assertEquals(1, compensation.multiplier)
    }

    @Test
    fun connectsReversedShiftsWithoutRestAndCountsOnlyOnce() {
        val outbound = shift("14T09:00", "14T16:00", "А", "Б")
        val inbound = shift("15T01:00", "15T08:00", "Б", "А")
        val compensation = calculate(listOf(inbound, outbound)).single()
        assertEquals(outbound.basicData.id, compensation.paymentRouteId)
        assertEquals(LocalDate(2026, 11, 14), compensation.departureDate)
    }

    @Test
    fun showsSingleCompensationOnTheShiftAfterTurnaroundRest() {
        val outbound = shift("15T09:00", "15T16:00", "А", "Б", rest = true)
        val inbound = shift("16T01:00", "16T08:00", "Б", "А")
        val compensation = calculate(listOf(outbound, inbound)).single()
        assertEquals(inbound.basicData.id, compensation.paymentRouteId)
        assertEquals(LocalDate(2026, 11, 15), compensation.departureDate)
        assertEquals(1, compensation.multiplier)
    }

    @Test
    fun requiresTwoRestsAndThreeDifferentSectionsForDoubleRate() {
        val outbound = shift("20T00:00", "20T04:00", "А", "Б", rest = true)
        val middle = shift("20T08:00", "20T12:00", "Б", "В", rest = true)
        val inbound = shift("20T16:00", "20T20:00", "В", "А")
        val doubled = calculate(listOf(outbound, middle, inbound)).single()
        assertEquals(2, doubled.multiplier)
        assertEquals(middle.basicData.id, doubled.paymentRouteId)

        inbound.trains.single().servicePhase = ServicePhase(departureStation = "В", arrivalStation = "Б", distance = 100)
        assertEquals(1, calculate(listOf(outbound, middle, inbound)).single().multiplier)
    }

    @Test
    fun usesRecordedArrivalAtHomeWhenReturnShiftHasNoSurrenderTime() {
        val outbound = shift("30T09:00", "30T17:00", "А", "Б", rest = true)
        val returnStart = Instant.parse("2026-12-01T04:00:00Z").toEpochMilliseconds()
        val arrival = Instant.parse("2026-12-01T11:00:00Z").toEpochMilliseconds()
        val inbound = Route(
            basicData = BasicData(timeStartWork = returnStart),
            trains = mutableListOf(Train(number = "2605", stations = mutableListOf(
                Station(stationName = "Б", timeDeparture = returnStart),
                Station(stationName = "А", timeArrival = arrival),
            ))),
        )
        assertTrue(calculateTravelCompensations(
            listOf(outbound, inbound), TimeZone.UTC, emptySet(), completedBy = arrival - 1,
        ).isEmpty())
        val compensation = calculate(listOf(outbound, inbound)).single()
        assertEquals(LocalDate(2026, 11, 30), compensation.departureDate)
        assertEquals(inbound.basicData.id, compensation.paymentRouteId)
    }

    @Test
    fun skipsUnfinishedIneligibleShortAndBusinessTrips() {
        val outbound = shift("25T09:00", "25T12:00", "А", "Б", rest = true)
        val inbound = shift("25T16:00", "25T20:00", "Б", "А")
        assertTrue(calculate(listOf(outbound)).isEmpty())
        assertTrue(calculateTravelCompensations(
            listOf(outbound, inbound), TimeZone.UTC, setOf(LocalDate(2026, 11, 25)),
        ).isEmpty())

        inbound.basicData.timeEndWork = at("25T19:59")
        assertTrue(calculate(listOf(outbound, inbound)).isEmpty())
        inbound.basicData.timeEndWork = at("25T20:00")
        outbound.trains.single().number = "3502"
        inbound.trains.single().number = "3604"
        assertTrue(calculate(listOf(outbound, inbound)).isEmpty())
    }

    private fun calculate(routes: List<Route>) = calculateTravelCompensations(routes, TimeZone.UTC, emptySet())

    private fun at(time: String) = Instant.parse("2026-11-${time}:00Z").toEpochMilliseconds()

    private fun basic(start: String, end: String, rest: Boolean = false) = BasicData(
        timeStartWork = at(start), timeEndWork = at(end), restPointOfTurnover = rest,
    )

    private fun shift(start: String, end: String, from: String, to: String, rest: Boolean = false) = Route(
        basicData = basic(start, end, rest), trains = mutableListOf(train(from, to, start)),
    )

    private fun train(from: String, to: String, start: String) = Train(
        number = "2604",
        stations = mutableListOf(Station(stationName = from, timeDeparture = at(start)), Station(stationName = to)),
        servicePhase = ServicePhase(departureStation = from, arrivalStation = to, distance = 100),
    )
}
