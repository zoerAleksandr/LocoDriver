package com.z_company.route.util

import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.Station
import com.z_company.domain.entities.route.Train
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.repository.remote_rest.ShareRouteManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class ShareLinkDataTest {
    @Test
    fun singleUsesSelectedShoulderBeforeStationList() {
        val route = Route(trains = mutableListOf(Train(
            servicePhase = ServicePhase(departureStation = "Лужская", arrivalStation = "Луга", distance = 123),
            stations = mutableListOf(Station(stationName = "А"), Station(stationName = "Б", orderIndex = 1)),
        )))
        val url = ShareRouteManager.buildShareUrl("syntheticA")
        val data = ShareLinkData.fromRoute(route, url)
        assertTrue("Маршрутов: 1\nПлечо: Лужская — Луга" in data.text)
        assertEquals(url, data.text.lineSequence().last())
    }

    @Test
    fun groupUsesDistinctShouldersAndKeepsEverySuccessfullySharedRoute() {
        fun route(from: String, to: String) = Route(trains = mutableListOf(Train(stations = mutableListOf(
            Station(stationName = to, orderIndex = 2), Station(stationName = from, orderIndex = 1),
        ))))
        val data = ShareLinkData.fromRoutes(listOf(
            route("А", "Б") to ShareRouteManager.buildShareUrl("syntheticA"),
            route("А", "Б") to ShareRouteManager.buildShareUrl("syntheticB"),
            route("Б", "А") to ShareRouteManager.buildShareUrl("syntheticC"),
            route("В", "Г") to "",
        ))
        assertTrue("Маршрутов: 3\nПлечи: А — Б; Б — А" in data.text)
        assertFalse("В — Г" in data.text)
        val url = data.text.lineSequence().last()
        assertTrue("%2C" in url)
        assertEquals(listOf("syntheticA", "syntheticB", "syntheticC"), ShareRouteManager.parseShareIds(url))
    }
}
