package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Один и тот же путь оцифрован в двух участках с разными осями и началом отсчёта (Лужская на «a» - 0 км, на «b» - 5 км). */
class WarningTransferTest {
    private val a = section("a", 0.0, kmAbsAtLuzhskaya = 100.0)
    private val b = section("b", 5.0, kmAbsAtLuzhskaya = 100.0)
    private val stops = listOf(TrainMapStop("Лужская", latA(0.0), LON), TrainMapStop("Котлы-2", latA(KOTLY_KM), LON))

    /** Ограничение у Котлов: на участке «a» с 12 км 5 пк по 12 км 6 пк. */
    private fun warning(trackLabel: String? = null, abs: Boolean = true) = TrackWarning(
        id = "w", sectionId = "a", startAbsKm = if (abs) 112.5 else null, endAbsKm = if (abs) 112.6 else null,
        startRelKm = 12.5, endRelKm = 12.6, type = WarningType.SPEED, speedKmh = 40, note = "", place = "Котлы-2", trackLabel = trackLabel,
    )

    @Test fun sameNumberingKeepsRailwayKilometresAndMovesAxisBounds() {
        val moved = WarningTransfer.toSection(a, warning(), b, stops)!!
        assertEquals("b", moved.sectionId)
        assertEquals(17.5, moved.startRelKm, 1e-6)
        assertEquals(17.6, moved.endRelKm, 1e-6)
        assertEquals(112.5, moved.startAbsKm)
        assertEquals(112.6, moved.endAbsKm)
    }

    @Test fun oppositeAxisDirectionKeepsBoundsOrdered() {
        val reversed = section("b", 5.0, kmAbsAtLuzhskaya = 100.0, reversed = true)
        val moved = WarningTransfer.toSection(a, warning(), reversed, stops)!!
        assertEquals(87.4, moved.startRelKm, 1e-6)
        assertEquals(87.5, moved.endRelKm, 1e-6)
        assertEquals(112.5, moved.startAbsKm)
    }

    @Test fun differentNumberingMovesByGeometryWithoutRailwayKilometres() {
        val other = section("b", 5.0, kmAbsAtLuzhskaya = 90.0)
        val moved = WarningTransfer.toSection(a, warning(), other, stops)!!
        assertEquals("b", moved.sectionId)
        assertEquals(17.5, moved.startRelKm, 1e-6)
        assertEquals(17.6, moved.endRelKm, 1e-6)
        assertNull(moved.startAbsKm)
        assertNull(moved.endAbsKm)
        // Для записи, которая сохранится с прежними километрами, расхождение нумерации - препятствие.
        assertNull(WarningTransfer.toSection(a, warning(), other, stops, allowGeometryFallback = false))
    }

    @Test fun withoutRailwayKilometresPlaceMovesByGeometry() {
        val moved = WarningTransfer.toSection(a, warning(abs = false), b, stops)!!
        assertEquals(17.5, moved.startRelKm, 1e-6)
        assertNull(moved.startAbsKm)
    }

    @Test fun warningOfNamedTrackStaysOnItsSection() {
        assertNull(WarningTransfer.toSection(a, warning(trackLabel = "II"), b, stops))
    }

    @Test fun placeOffTheOtherAxisIsNotTransferred() {
        val elsewhere = section("b", 5.0, kmAbsAtLuzhskaya = 100.0, lon = LON + 0.1)
        assertNull(WarningTransfer.toSection(a, warning(), elsewhere, stops))
    }

    @Test fun greyZoneOrEdgeOfTheOtherAxisIsNotTransferred() {
        val grey = section("b", 5.0, kmAbsAtLuzhskaya = 100.0, noData = 17.0..18.0)
        assertNull(WarningTransfer.toSection(a, warning(), grey, stops))
        val short = section("b", 5.0, kmAbsAtLuzhskaya = 100.0, lengthKm = 15.0)
        assertNull(WarningTransfer.toSection(a, warning(), short, stops))
    }

    /** Ось «a» идёт на юг от [latA] с километра 0; ось «b» начинается на [startKm] раньше того же места, либо ([reversed]) навстречу. */
    private fun section(
        id: String, startKm: Double, kmAbsAtLuzhskaya: Double, lengthKm: Double = 105.0, reversed: Boolean = false,
        lon: Double = LON, noData: ClosedFloatingPointRange<Double>? = null,
    ): SectionProfile {
        val last = lengthKm - 1
        val points = (0..last.toInt()).map { km ->
            val kmA = if (reversed) 100.0 - km else km - startKm
            AxisPoint(km.toDouble(), latA(kmA), lon)
        } + AxisPoint(lengthKm, latA(if (reversed) 100.0 - lengthKm else lengthKm - startKm), lon)
        val luzhskaya = if (reversed) 100.0 else startKm
        val mark = KmMark(luzhskaya, kmAbsAtLuzhskaya, if (reversed) -1 else 1)
        val elements = listOf(ProfileElement(0.0, lengthKm)) +
            (noData?.let { listOf(ProfileElement(it.start, it.endInclusive, noData = true)) } ?: emptyList())
        return SectionProfile(
            id = id, name = id, fromStation = "Лужская", toStation = "Веймарн", lengthKm = lengthKm, axisHash = "hash-$id",
            axis = SectionAxis(id, "hash-$id", points), elements = elements, kmMarks = listOf(mark),
            stations = listOf(SectionStation(luzhskaya, "Лужская"), SectionStation(luzhskaya + if (reversed) -KOTLY_KM else KOTLY_KM, "Котлы-2")),
        )
    }

    private companion object {
        const val LAT = 60.0
        const val LON = 28.0
        const val KOTLY_KM = 12.693
        fun latA(km: Double) = LAT - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
    }
}
