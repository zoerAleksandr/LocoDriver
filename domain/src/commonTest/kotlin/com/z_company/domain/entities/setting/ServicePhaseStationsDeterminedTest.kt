package com.z_company.domain.entities.setting

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** «Станции плеча определены на карте» — условие, по которому карта поезда сама определяет плечо. */
class ServicePhaseStationsDeterminedTest {
    private fun phase() = ServicePhase(
        departureStation = "А", arrivalStation = "В", distance = 120,
        intermediateStations = listOf(ServicePhaseStation(name = "Б", latitude = 59.5, longitude = 30.25, kmFromStart = 60.0)),
        departurePoint = ServicePhasePoint(59.0, 30.0), arrivalPoint = ServicePhasePoint(60.123456, -30.5),
    )

    @Test fun stationsWithCoordinatesAreDeterminedEvenWhenDistanceIsEdited() {
        val p = phase()
        // Станции и координаты есть, расстояние не измерено (или поправлено вручную): определять заново не нужно.
        assertTrue(p.isStationsDetermined)
        assertTrue(p.copy(distance = 130, measuredSignature = p.measuredSignatureFor(120)).isStationsDetermined)
        assertTrue(p.copy(measuredSignature = p.measuredSignatureFor(120)).isStationsDetermined)
    }

    @Test fun notDeterminedWithoutEndsOrStationCoordinates() {
        val p = phase()
        assertFalse(p.copy(departurePoint = null).isStationsDetermined)
        assertFalse(p.copy(arrivalPoint = null).isStationsDetermined)
        assertFalse(
            p.copy(
                intermediateStations = listOf(
                    ServicePhaseStation(name = "Б"),
                    ServicePhaseStation(name = "Г", latitude = 59.6, longitude = 30.5),
                ),
            ).isStationsDetermined,
        )
        // Промежуточных станций нет, и по карте плечо не измерялось: станции ещё не искали.
        assertFalse(p.copy(intermediateStations = emptyList()).isStationsDetermined)
    }

    @Test fun measuredLegWithoutIntermediateStationsIsDetermined() {
        // Плечо измерено по карте, станций между крайними не оказалось (соседние станции): повторять поиск не нужно.
        val p = phase().copy(intermediateStations = emptyList())
        assertTrue(p.copy(measuredSignature = p.measuredSignatureFor(120)).isStationsDetermined)
        // Но «проверенным» (isMapVerified: нужны промежуточные станции) оно от этого не становится.
        assertFalse(p.copy(measuredSignature = p.measuredSignatureFor(120)).isMapVerified)
    }

    @Test fun verifiedLegIsAlwaysDetermined() {
        val p = phase()
        assertFalse(p.isMapVerified)
        val verified = p.copy(measuredSignature = p.measuredSignatureFor(120))
        assertTrue(verified.isMapVerified)
        assertTrue(verified.isStationsDetermined)
    }
}
