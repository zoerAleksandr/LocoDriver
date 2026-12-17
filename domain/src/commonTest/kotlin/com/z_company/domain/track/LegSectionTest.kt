package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Плечо «Веймарн — Лужская» лежит в нескольких участках с общей головой (как на сервере: Лужская — Котлы-2 — Веймарн). */
class LegSectionTest {
    private val leg = TrainLeg(
        "Веймарн", "Лужская",
        listOf(stop("Веймарн", VEYMARN_KM), stop("Котлы-2", KOTLY_KM), stop("Лужская", 0.0)),
    )

    @Test fun strictFitCountsLegStationsOnAxis() {
        val fit = LegSection.fit(section("a", "Лужская — Будогощь", "Лужская", "Будогощь"), leg)
        assertEquals(LegFit.EndFit.STRICT, fit.ends)
        assertEquals(3, fit.stopsOnAxis)
        assertTrue(fit.complete)
    }

    @Test fun endsNamedDifferentlyFitRelaxedWhileAxisPassesBoth() {
        val fit = LegSection.fit(section("c", "Лужская — Волховстрой", "Лужская Северный парк", "Волховстрой I"), leg)
        assertEquals(LegFit.EndFit.RELAXED, fit.ends)
        assertFalse(fit.complete)
    }

    @Test fun sectionElsewhereDoesNotFit() {
        assertEquals(LegFit.NONE, LegSection.fit(section("d", "Киров — Котлас", "Киров", "Котлас", lat0 = 58.0, lon0 = 49.0), leg))
    }

    @Test fun lineFitWhenMostLegStopsLieOnAxisWhileEndsStandAside() {
        // Плечо «златоуст — челябинск»: отправление у начала оси, прибытие определилось станцией в ~10 км
        // за концевой участка, а линия маршрута (станции плеча) лежит на оси - подходит как LINE.
        val s = section("z", "Златоуст — Челябинск", "Златоуст", "Челябинск-Главный")
        val kx = FlatMetric.kx(LAT)
        val lineLeg = TrainLeg(
            "златоуст", "челябинск",
            listOf(
                stop("златоуст", 0.0),                                     // на оси
                stop("м1", 20.0), stop("м2", 40.0), stop("м3", 60.0), stop("м4", 80.0),
                TrainMapStop("челябинск", latAt(95.0) + 10_000.0 / FlatMetric.M_PER_DEG_LAT, LON + 10_000.0 / kx),
            ),
        )
        val fit = LegSection.fit(s, lineLeg)
        assertEquals(LegFit.EndFit.LINE, fit.ends)
        assertEquals(5, fit.stopsOnAxis)
        assertFalse(fit.complete)
    }

    @Test fun lineFitRequiresMoreThanTwoThirdsOfStops() {
        // Плечо на Дивногорск против оси на Уяр: на оси только общая станция и ещё одна - меньше 2/3, не подходит.
        val s = section("u", "Красноярск — Уяр — Иланская", "Красноярск", "Иланская")
        val kx = FlatMetric.kx(LAT)
        val wrongDirection = TrainLeg(
            "красноярск", "дивногорск",
            listOf(
                stop("красноярск", 0.0),                                   // общий конец
                stop("ст2", 15.0),                                          // случайно на оси
                TrainMapStop("ст3", latAt(30.0) + 3_000.0 / FlatMetric.M_PER_DEG_LAT, LON - 3_000.0 / kx),
                TrainMapStop("дивногорск", latAt(45.0) - 25_000.0 / FlatMetric.M_PER_DEG_LAT, LON - 25_000.0 / kx),
            ),
        )
        assertEquals(LegFit.NONE, LegSection.fit(s, wrongDirection))
    }

    @Test fun candidatesIncludeSectionCoveringTheRouteLineButNotTheFarEnd() {
        // Точка прибытия вне габарита участка, но линия плеча (большинство станций) внутри - участок-кандидат.
        val summaries = listOf(summary("z", "Златоуст — Челябинск", "Златоуст", "Челябинск"))
        val kx = FlatMetric.kx(LAT)
        val lineLeg = TrainLeg(
            "златоуст", "челябинск",
            listOf(
                stop("златоуст", 0.0), stop("м1", 20.0), stop("м2", 40.0), stop("м3", 60.0), stop("м4", 80.0),
                TrainMapStop("челябинск", latAt(95.0) + 10_000.0 / FlatMetric.M_PER_DEG_LAT, LON + 10_000.0 / kx),
            ),
        )
        assertEquals(listOf("z"), LegSection.candidates(summaries, lineLeg).map { it.id })
    }

    @Test fun routeVariantIsCompleteOnlyWhenEveryLegStationLiesOnItsAxis() {
        val variant = section("v", "Лужская — СПбСМ (через Александровскую)", "Лужская", "СПбСМ", detourAt = KOTLY_KM)
        val fit = LegSection.fit(variant, leg)
        assertEquals(LegFit.EndFit.STRICT, fit.ends)
        assertEquals(2, fit.stopsOnAxis)
        assertFalse(fit.complete)
    }

    @Test fun candidatesByBoundingBoxKeepServerOrder() {
        val summaries = listOf(
            summary("d", "Киров — Котлас", "Киров", "Котлас", lat0 = 58.0, lon0 = 49.0),
            summary("c", "Лужская — Волховстрой", "Лужская Северный парк", "Волховстрой I"),
            summary("a", "Лужская — Будогощь", "Лужская", "Будогощь"),
            summary("x", "Без профиля", "Лужская", "Веймарн", hasProfile = false),
        )
        assertEquals(listOf("c", "a"), LegSection.candidates(summaries, leg).map { it.id })
    }

    @Test fun candidatesWithoutCoordinatesAreSectionsNamingBothEnds() {
        val byNames = TrainLeg("Веймарн", "Лужская")
        val summaries = listOf(
            summary("w", "Веймарн — Лужская", "Веймарн", "Лужская"), summary("a", "Лужская — Будогощь", "Лужская", "Будогощь"),
        )
        assertEquals(listOf("w"), LegSection.candidates(summaries, byNames).map { it.id })
        assertEquals("w", LegSection.exact(summaries, byNames)?.id)
        assertNull(LegSection.exact(summaries, TrainLeg("Котлы-2", "Лужская")))
    }

    @Test fun exactSectionIsTheMostRecentlySavedOne() {
        val byNames = TrainLeg("Веймарн", "Лужская")
        val summaries = listOf(
            summary("w-old", "Лужская — Веймарн", "Лужская", "Веймарн", updatedAt = 5L),
            summary("w-new", "Веймарн — Лужская", "Веймарн", "Лужская", updatedAt = 9L),
            summary("a", "Лужская — Будогощь", "Лужская", "Будогощь", updatedAt = 20L),
        )
        assertEquals("w-new", LegSection.exact(summaries, byNames)?.id)
    }

    @Test fun freshestFirstOrdersBySaveDateAndKeepsServerOrderOnTies() {
        val summaries = listOf(
            summary("a", "Лужская — Будогощь", "Лужская", "Будогощь", updatedAt = 7L),
            summary("b", "Лужская — Луга", "Лужская", "Луга", updatedAt = 9L),
            summary("c", "Лужская — Волховстрой", "Лужская", "Волховстрой I", updatedAt = 7L),
            summary("d", "Лужская — СПбСМ", "Лужская", "СПбСМ", updatedAt = 9L),
        )
        assertEquals(listOf("b", "d", "a", "c"), LegSection.freshestFirst(summaries).map { it.id })
    }

    @Test fun bestPrefersStationsOnAxisThenNamedEndsThenServerOrder() {
        val a = section("a", "Лужская — Будогощь", "Лужская", "Будогощь")
        val b = section("b", "Лужская — Луга", "Лужская", "Луга")
        val c = section("c", "Лужская — Волховстрой", "Лужская Северный парк", "Волховстрой I")
        val variant = section("v", "Лужская — СПбСМ (через Александровскую)", "Лужская", "СПбСМ", detourAt = KOTLY_KM)
        fun fit(s: SectionProfile) = s to LegSection.fit(s, leg)
        // Вариант маршрута назван точно, но проходит мимо Котлов: участок с той же линией лучше.
        assertEquals("c", LegSection.best(listOf(fit(variant), fit(c)))?.id)
        assertEquals("b", LegSection.best(listOf(fit(variant), fit(b), fit(a)))?.id)
        // Равные - первый в списке.
        assertEquals("a", LegSection.best(listOf(fit(a), fit(b)))?.id)
        assertNull(LegSection.best(emptyList()))
    }

    @Test fun placeIsWithinSectionWhileNearItsAxis() {
        val s = section("a", "Лужская — Будогощь", "Лужская", "Будогощь")
        // На оси и рядом (до 2 км), в любом месте участка.
        assertTrue(LegSection.contains(s, latAt(50.0), LON))
        assertTrue(LegSection.contains(s, latAt(50.0), LON + 1_500.0 / FlatMetric.kx(latAt(50.0))))
        assertTrue(LegSection.contains(s, latAt(0.5), LON))
        // Дальше 2 км сбоку и дальше 2 км за краем оси - вне участка.
        assertFalse(LegSection.contains(s, latAt(50.0), LON + 2_500.0 / FlatMetric.kx(latAt(50.0))))
        assertFalse(LegSection.contains(s, latAt(-5.0), LON))
        assertFalse(LegSection.contains(s, latAt(103.0), LON))
        // Чуть за краем - ещё в пределах.
        assertTrue(LegSection.contains(s, latAt(101.0), LON))
    }

    @Test fun placeIsWithinLegOnlyBetweenItsEndStations() {
        val s = section("a", "Лужская — Будогощь", "Лужская", "Будогощь")
        // Плечо Веймарн — Лужская занимает 0–39,7 км оси: между его крайними станциями место в его пределах.
        assertTrue(LegSection.contains(s, leg, latAt(20.0), LON))
        // За крайними станциями - запас 2 км, дальше (к Будогощу) плечо кончилось, хотя участок тот же.
        assertTrue(LegSection.contains(s, leg, latAt(41.0), LON))
        assertFalse(LegSection.contains(s, leg, latAt(45.0), LON))
        // Сбоку от оси дальше 2 км - вне плеча.
        assertFalse(LegSection.contains(s, leg, latAt(20.0), LON + 3_000.0 / FlatMetric.kx(latAt(20.0))))
    }

    @Test fun legEndsUnknownOnAxisMeanTheWholeSection() {
        val s = section("a", "Лужская — Будогощь", "Лужская", "Будогощь")
        // Обе крайней станции плеча на оси не названы и координат нет: в пределах считается весь участок.
        val unnamed = TrainLeg("Чудово", "Санкт-Петербург")
        assertTrue(LegSection.contains(s, unnamed, latAt(90.0), LON))
        assertFalse(LegSection.contains(s, unnamed, latAt(-5.0), LON))
    }

    private fun stop(name: String, km: Double) = TrainMapStop(name, latAt(km), LON)

    /** Участок по прямой оси вдоль меридиана от [lat0] на юг. [detourAt] - станция плеча, мимо которой ось проходит в 3 км стороной. */
    private fun section(
        id: String, name: String, from: String, to: String,
        lat0: Double = LAT, lon0: Double = LON, detourAt: Double? = null,
    ): SectionProfile {
        val lengthKm = 100
        val points = (0..lengthKm).map { km ->
            val lat = lat0 - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
            val lon = if (detourAt != null && abs(km - detourAt) < 3.0) lon0 + 3_000.0 / FlatMetric.kx(lat) else lon0
            AxisPoint(km.toDouble(), lat, lon)
        }
        return SectionProfile(
            id = id, name = name, fromStation = from, toStation = to, lengthKm = lengthKm.toDouble(), axisHash = "hash-$id",
            axis = SectionAxis(id, "hash-$id", points),
            elements = listOf(ProfileElement(0.0, lengthKm.toDouble())),
            kmMarks = listOf(KmMark(0.0, 100.0)),
            stations = listOf(
                SectionStation(0.0, from), SectionStation(KOTLY_KM, "Котлы-2"), SectionStation(VEYMARN_KM, "Веймарн"),
                SectionStation(lengthKm.toDouble(), to),
            ),
        )
    }

    private fun summary(
        id: String, name: String, from: String, to: String, lat0: Double = LAT, lon0: Double = LON, hasProfile: Boolean = true,
        updatedAt: Long = 1L,
    ) = SectionSummary(
        id, name, from, to, 100.0, hasProfile, updatedAt,
        SectionBox(lat0 - 100_000.0 / FlatMetric.M_PER_DEG_LAT, lon0, lat0, lon0),
    )

    private companion object {
        const val LAT = 60.0
        const val LON = 28.0
        const val VEYMARN_KM = 39.696
        const val KOTLY_KM = 12.693
        fun latAt(km: Double) = LAT - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
    }
}
