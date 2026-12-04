package com.z_company.route.util

import com.z_company.repository.remote_rest.response.OsmStationCandidate
import com.z_company.route.viewmodel.StationDataType
import com.z_company.route.viewmodel.StationField
import com.z_company.route.viewmodel.StationFieldDate
import com.z_company.route.viewmodel.StationFormState
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class TrainRailMileageTest {
    @Test
    fun usesOnlyFirstAndLastNamedStations() {
        val route = trainRailMileageRoute(listOf(stop(" "), stop(" Б "), stop("А"), stop("В"), stop("")))
        assertEquals(listOf("Б", "В"), route.stops.map { it.name })
    }

    @Test
    fun includesLastStationWithoutArrivalEvenWhenAnEarlierStationIsMarkedFinal() {
        val route = trainRailMileageRoute(listOf(stop("Лужская"), stop("Веймарн", arrival = 100, final = true), stop("Волосово")))
        assertEquals(listOf("Лужская", "Волосово"), route.stops.map { it.name })
    }

    @Test
    fun reportsOnlyOneStationWhenOtherRowsAreBlank() {
        val route = trainRailMileageRoute(listOf(stop("Лужская"), stop(" ")))
        assertEquals(listOf("Лужская"), route.stops.map { it.name })
    }

    @Test
    fun onlyAUniqueExactCandidateCanBeUsedWithoutAsking() {
        val station = OsmStationCandidate(name = "Луга-1", latitude = 58.73, longitude = 29.85)
        val namesake = station.copy(latitude = 60.0)
        val similar = station.copy(name = "Луга", approximate = true)
        assertEquals(station, listOf(station, similar).singleExactMileageStation("луга 1"))
        assertNull(listOf(station, namesake).singleExactMileageStation("Луга-1"))
        assertNull(listOf(similar).singleExactMileageStation("Луга"))
        assertNull(listOf(station).singleExactMileageStation("Луга"))
    }

    private fun stop(name: String, arrival: Long? = null, departure: Long? = null, final: Boolean = false) =
        StationFormState(
            id = name,
            station = StationField(name, StationDataType.NAME),
            arrival = StationFieldDate(arrival, StationDataType.ARRIVAL),
            departure = StationFieldDate(departure, StationDataType.DEPARTURE),
            isFinalStation = final,
        )
}
