package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Частичный профиль плеча: покрытые части - данными участков, непокрытые - серые зоны на всю длину плеча. */
class PartialLegProfileTest {

    @Test fun coverageRunsAreConsecutiveStopsOnAxis() {
        val s = section("u", "Участок")
        val leg = TrainLeg("a", "b", listOf(stop(0.0), stop(10.0), stop(20.0), offAxis(30.0), offAxis(40.0)))
        val runs = LegSection.coverageRuns(s, leg)
        assertEquals(1, runs.size)
        assertEquals(0, runs.first().firstStop)
        assertEquals(2, runs.first().lastStop)
        assertEquals(20.0, runs.first().toKm - runs.first().fromKm, 1e-6)
    }

    @Test fun singleStationEverywhereGivesNoRuns() {
        val s = section("u", "Участок")
        val leg = TrainLeg("a", "b", listOf(stop(10.0), offAxis(30.0), offAxis(40.0)))
        assertTrue(LegSection.coverageRuns(s, leg).isEmpty())
        assertEquals(null, PartialLegProfile.compose(leg, listOf(s)))
    }

    @Test fun profileSpansWholeLegWithGrayZonesAtTheEdges() {
        val s = section("u", "Участок")
        // Первая станция - за началом оси, последняя - за её концом (колинеарно, дальше допуска): голова 20 км, хвост 85 км.
        val leg = TrainLeg("a", "b", listOf(farStop(-10.0), stop(10.0), stop(20.0), stop(30.0), farStop(115.0)))
        val p = assertNotNull(PartialLegProfile.compose(leg, listOf(s)))
        // Голова 20 км + покрыто 20 км + хвост 85 км = вся длина плеча.
        assertEquals(125.0, p.lengthKm, 0.2)
        // Серая зона головы (noData) + покрытая часть + серая зона хвоста.
        assertEquals(3, p.elements.size)
        assertTrue(p.elements[0].noData)
        assertEquals(0.0, p.elements[0].startKm, 0.2)
        assertEquals(20.0, p.elements[0].endKm, 0.2)
        assertTrue(!p.elements[1].noData)
        assertEquals(20.0, p.elements[1].startKm, 0.2)
        assertEquals(40.0, p.elements[1].endKm, 0.2)
        assertTrue(p.elements[2].noData)
        assertEquals(40.0, p.elements[2].startKm, 0.2)
        assertEquals(125.0, p.elements[2].endKm, 0.2)
        // Ось начинается и кончается станциями плеча (серые зоны).
        assertEquals(leg.stops.first().latitude, p.axis.points.first().lat, 1e-6)
        assertEquals(leg.stops.last().latitude, p.axis.points.last().lat, 1e-6)
    }

    @Test fun twoOwnersAreGluedWithGrayGapBetween() {
        val a = section("a", "Первый", lengthKm = 30.0)
        val b = section("b", "Второй", lat0 = latAt(50.0))
        // Плечо: 2 станции на первом участке, серый разрыв 50 км, 2 станции на втором.
        val leg = TrainLeg("a", "b", listOf(stop(10.0), stop(20.0), stop(70.0), stop(80.0)))
        val p = assertNotNull(PartialLegProfile.compose(leg, listOf(a, b)))
        assertEquals(70.0, p.lengthKm, 0.3)
        // Км профиля - от первой станции плеча: покрытый кусок 0..10, серый разрыв, покрытый кусок.
        assertEquals(3, p.elements.size)
        assertTrue(!p.elements[0].noData)
        assertEquals(0.0, p.elements[0].startKm, 0.2)
        assertEquals(10.0, p.elements[0].endKm, 0.2)
        assertTrue(p.elements[1].noData)
        assertEquals(10.0, p.elements[1].startKm, 0.2)
        assertEquals(60.0, p.elements[1].endKm, 0.2)
        assertTrue(!p.elements[2].noData)
        assertEquals(60.0, p.elements[2].startKm, 0.2)
        assertEquals(70.0, p.elements[2].endKm, 0.2)
    }

    private fun stop(km: Double) = TrainMapStop("ст$km", latAt(km), LON)

    /** Станция за краем оси по той же линии (дальше допуска привязки - не на оси). */
    private fun farStop(km: Double) = TrainMapStop("за$km", latAt(km), LON)

    /** Станция в 3 км сбоку от оси - не на ней. */
    private fun offAxis(km: Double) = TrainMapStop("вне$km", latAt(km), LON + 3_000.0 / FlatMetric.kx(LAT))

    /** Прямая ось вдоль меридиана от [lat0] на юг, [lengthKm] км, элементы по всей длине. */
    private fun section(id: String, name: String, lat0: Double = LAT, lengthKm: Double = 100.0): SectionProfile {
        val points = (0..lengthKm.toInt()).map { km ->
            AxisPoint(km.toDouble(), lat0 - km * 1000.0 / FlatMetric.M_PER_DEG_LAT, LON)
        }
        return SectionProfile(
            id = id, name = name, fromStation = "A", toStation = "B", lengthKm = lengthKm, axisHash = "hash-$id",
            axis = SectionAxis(id, "hash-$id", points),
            elements = listOf(ProfileElement(0.0, lengthKm)),
            kmMarks = listOf(KmMark(0.0, 100.0)),
            stations = listOf(SectionStation(0.0, "A"), SectionStation(lengthKm, "B")),
        )
    }

    private companion object {
        const val LAT = 60.0
        const val LON = 28.0
        fun latAt(km: Double) = LAT - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
    }
}
