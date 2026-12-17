package com.z_company.domain.track

import com.z_company.domain.entities.setting.ServicePhaseStationKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * «Участок = плечо» (14.12.2026): станции участка как маршрут карты ([SectionStops]) и направление по цели
 * ([LegMatch.directionByGoal] — плечо через несколько участков, концы не на оси показанного).
 */
class SectionStopsTest {

    @Test fun sectionStopsGoFromFirstToLastStationAlongTheAxis() {
        val stops = SectionStops.from(section())
        assertEquals(listOf("Лужская", "Котлы-2", "Веймарн", "Будогощь"), stops.map { it.name })
        // Крайние — terminal (без типа, как станции плеча), промежуточные — станции.
        assertEquals(
            listOf(null, ServicePhaseStationKind.STATION, ServicePhaseStationKind.STATION, null),
            stops.map { it.kind },
        )
        // Координаты — точка оси на километре станции.
        assertTrue(abs(stops[1].latitude - latAt(KOTLY_KM)) < 1e-9)
        assertTrue(abs(stops[1].longitude - LON) < 1e-9)
    }

    @Test fun ownStationCoordinatesWinOverTheAxisPoint() {
        val s = section().run {
            copy(stations = stations.mapIndexed { i, st -> if (i == 1) st.copy(lat = LAT - 0.5, lon = LON + 0.3) else st })
        }
        val stop = SectionStops.from(s)[1]
        assertEquals(LAT - 0.5, stop.latitude)
        assertEquals(LON + 0.3, stop.longitude)
    }

    @Test fun sectionWithOneStationGivesNoRoute() {
        val s = section().copy(stations = listOf(SectionStation(0.0, "Лужская")))
        assertTrue(SectionStops.from(s).isEmpty())
    }

    @Test fun goalAheadOfThePositionMeansForwardAndBehindMeansReversed() {
        val s = section()
        // Ось идёт на юг (км растёт к югу): цель южнее позиции — по ходу оси.
        assertEquals(false, LegMatch.directionByGoal(s, kmAxis = 20.0, goal = latAt(80.0) to LON))
        assertEquals(true, LegMatch.directionByGoal(s, kmAxis = 20.0, goal = latAt(5.0) to LON))
    }

    @Test fun reversedByStopsUsesIntermediateStationsOnTheAxis() {
        val s = section()
        // Плечо через несколько участков: крайняя «Гатчина ТБ» вне оси, промежуточные «Котлы-2» и «Веймарн» — на ней:
        // их порядок по ходу плеча и задаёт направление (у узла маршрут мог повернуть — прямой вектор до цели не решает).
        val stops = listOf(
            "Гатчина ТБ" to null,
            "Котлы-2" to (latAt(KOTLY_KM) to LON),
            "Веймарн" to (latAt(VEYMARN_KM) to LON),
            "Станция вне оси" to (LAT + 1.0 to LON + 5.0),
        )
        assertEquals(false, LegMatch.reversedByStops(s, stops))
        assertEquals(true, LegMatch.reversedByStops(s, stops.asReversed()))
        // Меньше двух станций на оси — направление не решаемо.
        assertNull(LegMatch.reversedByStops(s, listOf("Гатчина ТБ" to null, "Котлы-2" to (latAt(KOTLY_KM) to LON))))
        // Названные станции оси считаются и без координат.
        assertEquals(false, LegMatch.reversedByStops(s, listOf("Веймарн" to null, "Будогощь" to null)))
    }

    @Test fun goalToTheSideOrAtThePositionGivesNoDirection() {
        val s = section()
        // Цель сбоку от оси (на восток, вдоль параллели) — направление не решаемо.
        assertNull(LegMatch.directionByGoal(s, kmAxis = 20.0, goal = latAt(20.0) to (LON + 0.5)))
        // Цель на месте поезда — ни о чём не говорит.
        assertNull(LegMatch.directionByGoal(s, kmAxis = 20.0, goal = latAt(20.0) to LON))
        // Нет позиции или цели — не решаемо.
        assertNull(LegMatch.directionByGoal(s, kmAxis = null, goal = latAt(80.0) to LON))
        assertNull(LegMatch.directionByGoal(s, kmAxis = 20.0, goal = null))
    }

    @Test fun windowFromStartsAtTheSectionBeginningRegardlessOfPosition() {
        // Дальний участок (15.12.2026): окно профиля — от начала участка, положение не участвует.
        val live = LiveProfile(section(), reversed = false)
        live.onFix(0L, latAt(20.0), LON, 60.0, 5f)
        assertEquals(0.0, live.windowFrom(6.0).fromX)
        assertEquals(6.0, live.windowFrom(6.0).toX)
        // Шире участка — весь участок.
        assertEquals(0.0, live.windowFrom(500.0).fromX)
        assertEquals(100.0, live.windowFrom(500.0).toX)
        // В развороте — тоже от показанного начала (координаты вида уже перевёрнуты).
        val flipped = LiveProfile(section(), reversed = true)
        assertEquals(0.0, flipped.windowFrom(6.0).fromX)
    }

    /** Участок по прямой оси вдоль меридиана: Лужская на 0 км, Веймарн на 40, Будогощь на 100. */
    private fun section(): SectionProfile {
        val lengthKm = 100
        val points = (0..lengthKm).map { km -> AxisPoint(km.toDouble(), latAt(km.toDouble()), LON) }
        return SectionProfile(
            id = "s", name = "Лужская — Будогощь", fromStation = "Лужская", toStation = "Будогощь",
            lengthKm = lengthKm.toDouble(), axisHash = "hash-s", axis = SectionAxis("s", "hash-s", points),
            elements = listOf(ProfileElement(0.0, lengthKm.toDouble())), kmMarks = listOf(KmMark(0.0, 100.0)),
            stations = listOf(
                SectionStation(0.0, "Лужская"), SectionStation(KOTLY_KM, "Котлы-2"),
                SectionStation(VEYMARN_KM, "Веймарн"), SectionStation(lengthKm.toDouble(), "Будогощь"),
            ),
        )
    }

    private companion object {
        const val LAT = 60.0
        const val LON = 28.0
        const val VEYMARN_KM = 39.696
        const val KOTLY_KM = 12.693
        fun latAt(km: Double) = LAT - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
    }
}
