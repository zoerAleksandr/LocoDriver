package com.z_company.route.component.servicephase

import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.ServicePhasePoint
import com.z_company.domain.entities.setting.ServicePhaseStation
import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SectionStation
import com.z_company.domain.util.TrainMapStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestrictionPlacesRegressionTest {
    // Синтетическая ось и координаты; имена нужны для воспроизведения пользовательских сценариев.
    private fun section(stations: List<SectionStation>) = SectionProfile(
        id = "test", name = "test", fromStation = "A", toStation = "B", lengthKm = 20.0, axisHash = "test",
        axis = SectionAxis("test", "test", listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(20.0, 55.18, 37.0))),
        elements = emptyList(), kmMarks = emptyList(), stations = stations,
    )

    @Test fun noRepeatDeterminationForEitherDirectionWithReadyProfilePlaces() {
        val s = section(listOf(SectionStation(0.0, "Златоуст"), SectionStation(20.0, "Челябинск")))
        val oldPhase = ServicePhase(departureStation = "Златоуст", arrivalStation = "Челябинск", distance = 20)
        assertTrue(shouldOfferLegDetermination(oldPhase))
        listOf(false, true).forEach { reversed ->
            val places = warningPlaces(s, reversed, emptyList(), sectionPicked = false)
            assertFalse(shouldOfferLegDetermination(oldPhase, profileAllowsLegDetermination(false, places)))
            assertEquals(if (reversed) "Челябинск" else "Златоуст", places.first().title)
            assertEquals(0.0, places[1].startKm)
            assertEquals(20.0, places[1].endKm)
        }
        assertFalse(profileAllowsLegDetermination(true, emptyList()))
        assertTrue(profileAllowsLegDetermination(false, emptyList()))
    }

    @Test fun stationsFromMapAreKeptWhenSectionHasNoStationList() {
        val s = section(emptyList())
        val stops = listOf(
            TrainMapStop("Белогорск", 55.0, 37.0), TrainMapStop("Бурея", 55.09, 37.0),
            TrainMapStop("Другая ветка", 55.09, 37.1), TrainMapStop("Архара", 55.18, 37.0),
        )
        val list = warningPlaces(s, false, stops, sectionPicked = true)
        assertEquals(listOf("Белогорск", "Белогорск — Бурея", "Бурея", "Бурея — Архара", "Архара"), list.map { it.title })
        assertEquals("Архара — Бурея", warningPlaces(s, true, stops)[1].title)
        assertFalse(profileAllowsLegDetermination(false, list))
    }

    @Test fun sectionAndMapStationsAreMergedWithoutDuplicatesOrOutOfScopeStations() {
        val s = section(listOf(
            SectionStation(0.0, "До плеча"), SectionStation(4.0, "Отправление"),
            SectionStation(12.0, "Станция профиля"), SectionStation(16.0, "Прибытие"), SectionStation(20.0, "За плечом"),
        ))
        val selectedStops = listOf(
            TrainMapStop("Отправление", 55.036, 37.0), TrainMapStop("Станция карты", 55.072, 37.0),
            TrainMapStop("Прибытие", 55.144, 37.0),
        )
        assertEquals(listOf("Отправление", "Станция карты", "Станция профиля", "Прибытие"),
            warningPlaces(s, false, selectedStops).filter { it.isStation }.map { it.title })
    }

    @Test fun staleMeasurementDoesNotHideKnownStationsOrRequestDetermination() {
        val old = ServicePhase(
            departureStation = "Белогорск", arrivalStation = "Архара", distance = 20,
            departurePoint = ServicePhasePoint(55.0, 37.0), arrivalPoint = ServicePhasePoint(55.18, 37.0),
        )
        val withStation = old.copy(
            measuredSignature = old.measuredSignatureFor(old.distance),
            intermediateStations = listOf(ServicePhaseStation(name = "Бурея", latitude = 55.09, longitude = 37.0)),
        )
        assertFalse(withStation.isMapVerified)
        assertFalse(shouldOfferLegDetermination(withStation))
        assertEquals(listOf("Белогорск", "Белогорск — Бурея", "Бурея", "Бурея — Архара", "Архара"),
            legPlaces(emptyList(), "Белогорск", "Архара", withStation))
    }
}
