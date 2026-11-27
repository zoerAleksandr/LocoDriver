package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Плечо «Лужская — Волосово» на участке «Лужская — Луга»: станции Волосово в участке нет, ось через неё проходит. */
class LegMatchPointsTest {
    private val section = SectionProfile(
        id = "luga", name = "Лужская — Луга", fromStation = "Лужская", toStation = "Луга", lengthKm = 100.0, axisHash = "h",
        axis = SectionAxis("luga", "h", (0..100).map { AxisPoint(it.toDouble(), lat(it.toDouble()), LON) }),
        elements = listOf(ProfileElement(0.0, 100.0)), kmMarks = emptyList(),
        stations = listOf(SectionStation(0.0, "Лужская"), SectionStation(12.693, "Котлы-2"), SectionStation(100.0, "Луга")),
    )
    private val volosovo = lat(80.0) to LON

    @Test fun stationMissingFromTheSectionIsFoundByItsPoint() {
        assertFalse(LegMatch.fits(section, listOf("Лужская", "Волосово")) == true)
        assertEquals(80.0, LegMatch.endKm(section, "Волосово", volosovo)!!.toDouble(), 1e-6)
        // Станция из списка участка берётся по названию, даже если координаты плеча чуть отличаются.
        assertEquals(12.693, LegMatch.endKm(section, "Котлы-2", lat(12.9) to LON)!!.toDouble(), 1e-6)
    }

    @Test fun pointFarFromTheAxisDoesNotMakeTheLeg() {
        assertNull(LegMatch.endKm(section, "Волосово", lat(80.0) to (LON + 0.1)))
        assertFalse(LegMatch.fits(section, "Лужская", "Волосово", lat(0.0) to LON, lat(80.0) to (LON + 0.1)))
        assertNull(LegMatch.endKm(section, "Волосово", null))
    }

    @Test fun legOnTheSectionByPointsHasDirectionAndCrop() {
        val names = listOf("Лужская", "Волосово")
        val from = lat(0.0) to LON
        assertTrue(LegMatch.fits(section, "Лужская", "Волосово", from, volosovo))
        assertEquals(false, LegMatch.reversed(section, names, from, volosovo))
        assertEquals(true, LegMatch.reversed(section, names.reversed(), volosovo, from))
        val range = assertNotNull(LegMatch.axisRange(section, names, from, volosovo))
        assertEquals(0.0, range.start, 1e-6)
        assertEquals(80.0, range.endInclusive, 1e-6)
        // Плечо занимает почти весь участок - показ не обрезается и по координатам.
        assertNull(LegMatch.axisRange(section, names, from, lat(99.9) to LON))
    }

    @Test fun withoutPointsEverythingIsAsBefore() {
        val names = listOf("Лужская", "Волосово")
        assertNull(LegMatch.reversed(section, names))
        assertNull(LegMatch.axisRange(section, names))
        assertNull(LegMatch.reversed(section, names, fromPoint = null, toPoint = null))
    }

    private companion object {
        const val LON = 28.0
        fun lat(km: Double) = 60.0 - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
    }
}
