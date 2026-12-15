package com.z_company.route.component.servicephase

import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.ServicePhasePoint
import com.z_company.domain.entities.setting.ServicePhaseStation
import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.FlatMetric
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SectionStation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Участок на карте без плеча (11.12.2026): на перегоне несколько участков с общими концами - «Лужская — СПбСМ» через Веймарн
 * и берегом (мимо Веймарна); у пользователя плечи «Лужская — СПбСМ» и обратное идут через Веймарн.
 */
class SectionChoiceTest {
    private val along = section(ALONG, detour = false)
    private val detour = section(DETOUR, detour = true)
    private val forward = leg("leg-forward", "Лужская", "СПбСМ")
    private val back = leg("leg-back", "СПбСМ", "Лужская")
    private val notDetermined = forward.copy(id = "leg-new", departurePoint = null, arrivalPoint = null, intermediateStations = emptyList())

    @Test fun legThatGoesAlongTheSectionBecomesItsOptionAndTheReverseLegToo() {
        val options = sectionOptions(listOf(choice(along) to along, choice(detour) to detour), listOf(forward, back, notDetermined))
        assertEquals(
            listOf(ALONG to "leg-forward", ALONG to "leg-back", DETOUR to null),
            options.map { it.section.id to it.leg?.id },
        )
    }

    @Test fun sectionTheLegDoesNotFollowIsOfferedWithoutIt() {
        // Участок берегом назван теми же станциями, но ось проходит в 3 км от Веймарна: плечо через Веймарн по нему не идёт.
        val options = sectionOptions(listOf(choice(detour) to detour), listOf(forward))
        assertEquals(listOf(DETOUR to null), options.map { it.section.id to it.leg?.id })
    }

    @Test fun undeterminedLegIsNotTiedToAnySection() {
        // У плеча без координат станций неизвестен путь: оно не вариант ни одного из участков с теми же концами.
        val options = sectionOptions(listOf(choice(along) to along, choice(detour) to detour), listOf(notDetermined))
        assertEquals(listOf(ALONG to null, DETOUR to null), options.map { it.section.id to it.leg?.id })
    }

    @Test fun sectionWithoutLegsGivesOneOptionEach() {
        val options = sectionOptions(listOf(choice(along) to along, choice(detour) to detour), emptyList())
        assertEquals(listOf(ALONG, DETOUR), options.map { it.section.id })
        assertEquals(null, options.first().leg)
    }

    @Test fun legForSectionIsTakenOnlyWhenExactlyOneGoesAlongIt() {
        assertSame(forward, legForSection(along, listOf(forward, notDetermined)))
        // Туда и обратно идут по одному участку: какое плечо показать, решает пользователь в списке.
        assertNull(legForSection(along, listOf(forward, back)))
        assertNull(legForSection(detour, listOf(forward)))
        assertNull(legForSection(along, emptyList()))
    }

    @Test fun rememberedLegIsRestoredWhileTheTrainIsWithinIt() {
        val restore = bareMapRestore(forward, legWithin = true, legSectionId = ALONG, sectionId = DETOUR, sectionWithin = true, sectionLeg = null)
        val leg = assertIs<BareMapRestore.Leg>(restore)
        assertSame(forward, leg.phase)
        assertEquals(ALONG, leg.sectionId)
    }

    @Test fun outsideTheRememberedLegTheRememberedSectionIsRestoredInstead() {
        val restore = bareMapRestore(forward, legWithin = false, legSectionId = ALONG, sectionId = ALONG, sectionWithin = true, sectionLeg = back)
        val section = assertIs<BareMapRestore.Section>(restore)
        assertEquals(ALONG, section.sectionId)
        assertSame(back, section.leg)
    }

    @Test fun outsideBothMemoriesTheMapOffersToChoose() {
        assertEquals(
            BareMapRestore.Nothing,
            bareMapRestore(forward, legWithin = false, legSectionId = null, sectionId = ALONG, sectionWithin = false, sectionLeg = forward),
        )
        // Запомнен только участок, а поезда в нём нет.
        assertEquals(BareMapRestore.Nothing, bareMapRestore(null, null, null, ALONG, sectionWithin = false, sectionLeg = forward))
        // Положения нет - неизвестно, в пределах ли участок: он не открывается.
        assertEquals(BareMapRestore.Nothing, bareMapRestore(null, null, null, ALONG, sectionWithin = null, sectionLeg = forward))
        assertEquals(BareMapRestore.Nothing, bareMapRestore(null, null, null, null, null, null))
    }

    @Test fun legIsRestoredWhenItsLimitsAreUnknown() {
        // Положения нет или участок плеча не загрузился: плечо открывается, как раньше (до 11.12.2026 - всегда).
        assertIs<BareMapRestore.Leg>(bareMapRestore(forward, legWithin = null, legSectionId = null, sectionId = null, sectionWithin = null, sectionLeg = null))
    }

    @Test fun chosenSectionWithoutALegIsRestoredOnItsOwn() {
        val section = assertIs<BareMapRestore.Section>(
            bareMapRestore(null, legWithin = null, legSectionId = null, sectionId = DETOUR, sectionWithin = true, sectionLeg = null),
        )
        assertEquals(DETOUR, section.sectionId)
        assertNull(section.leg)
    }

    @Test fun chosenSectionIsKeptWhenNothingIsNearbyEvenOutsideIt() {
        // «Дома» (14.12.2026): выбранный вручную участок держится и вне пределов, когда рядом участков нет.
        val section = assertIs<BareMapRestore.Section>(
            bareMapRestore(null, legWithin = null, legSectionId = null, sectionId = DETOUR, sectionWithin = false, sectionLeg = null, sectionsNearby = false),
        )
        assertEquals(DETOUR, section.sectionId)
        // Рядом есть участки (на рельсах) или неизвестно - прежнее правило: только в пределах.
        assertEquals(
            BareMapRestore.Nothing,
            bareMapRestore(null, null, null, DETOUR, sectionWithin = false, sectionLeg = null, sectionsNearby = true),
        )
        assertEquals(
            BareMapRestore.Nothing,
            bareMapRestore(null, null, null, DETOUR, sectionWithin = false, sectionLeg = null, sectionsNearby = null),
        )
    }

    @Test fun sectionsNearbyIsDecidedBySummaryBoxes() {
        val near = listOf(summary(box = com.z_company.domain.track.SectionBox(55.0, 36.0, 56.0, 37.0)))
        val far = listOf(summary(box = com.z_company.domain.track.SectionBox(50.0, 40.0, 51.0, 41.0)))
        assertEquals(true, sectionsNearby(near, 55.5, 36.5))
        assertEquals(true, sectionsNearby(far + near, 55.5, 36.5))
        assertEquals(false, sectionsNearby(far, 55.5, 36.5))
        // Нет положения или списка — решать нечем; габарита нет — участок не рядом.
        assertNull(sectionsNearby(near, null, 36.5))
        assertNull(sectionsNearby(emptyList(), 55.5, 36.5))
        assertEquals(false, sectionsNearby(listOf(summary(box = null)), 55.5, 36.5))
    }

    @Test fun stretchChoicePrefersCurrentThenChosenThenTheOnlyOne() {
        val nearest = located(DETOUR, 3.0)
        val other = located(ALONG, 5.0)
        // Текущий участок не меняется сам - даже если раньше выбрали другой.
        assertEquals(DETOUR, (factSectionChoice(listOf(nearest, other), ALONG, DETOUR) as FactChoice.Show).section.match.sectionId)
        assertEquals(ALONG, (factSectionChoice(listOf(nearest, other), ALONG, null) as FactChoice.Show).section.match.sectionId)
        assertEquals(DETOUR, (factSectionChoice(listOf(nearest, other), null, DETOUR) as FactChoice.Show).section.match.sectionId)
        val ask = factSectionChoice(listOf(nearest, other), "other-city", null) as FactChoice.Ask
        assertEquals(listOf(DETOUR, ALONG), ask.candidates.map { it.match.sectionId })
    }

    @Test fun byTheOldFixTheChosenSectionIsNotTakenAndSeveralSectionsAreNotOffered() {
        // Карта только открылась, живого положения ещё нет - точка осталась на перегоне, где участок когда-то выбрали.
        val near = listOf(located(DETOUR, 3.0), located(ALONG, 5.0))
        assertNull(factChoiceForFix(near, preferredId = ALONG, currentId = null, oldFix = true))
        // По живому фиксу выбранный участок показывается.
        assertEquals(ALONG, (factChoiceForFix(near, ALONG, null, oldFix = false) as FactChoice.Show).section.match.sectionId)
    }

    @Test fun arrivalPlanKeyFollowsTheTrainThenTheShownSection() {
        // Цель хранится по поезду; без поезда — по показанному участку («участок = плечо»): переживает переоткрытия карты.
        assertEquals("t1", arrivalPlanKey(trainId = "t1", sectionId = "s9"))
        assertEquals("section:s9", arrivalPlanKey(trainId = null, sectionId = "s9"))
        assertNull(arrivalPlanKey(trainId = null, sectionId = null))
    }

    @Test fun byTheOldFixTheStripStillShowsAPreviewImmediately() {
        // Полоса не ждёт живого фикса в «Загружаем профили участков…» (карта поезда из раздела «Поезд», 15.12.2026):
        // предпросмотр - выбранный раньше участок перегона, без выбранного - ближайший, нечего показать - ничего.
        val near = listOf(located(DETOUR, 3.0), located(ALONG, 5.0))
        assertEquals(ALONG, oldFixPreviewSection(near, preferredId = ALONG))
        assertEquals(DETOUR, oldFixPreviewSection(near, preferredId = null))
        assertNull(oldFixPreviewSection(emptyList(), preferredId = ALONG))
    }

    @Test fun byTheOldFixTheCurrentOrTheOnlySectionIsStillShown() {
        val both = listOf(located(DETOUR, 3.0), located(ALONG, 5.0))
        assertEquals(DETOUR, (factChoiceForFix(both, ALONG, DETOUR, oldFix = true) as FactChoice.Show).section.match.sectionId)
        assertEquals(DETOUR, (factChoiceForFix(listOf(located(DETOUR, 3.0)), ALONG, null, oldFix = true) as FactChoice.Show).section.match.sectionId)
    }

    @Test fun sectionsOfTheStretchAreListedByName() {
        val sections = listOf(
            "s-c" to "Лужская — СПбСМ (через Кобралово и Купчинскую)",
            "s-a" to "Лужская — Будогощь",
            "s-b" to "лужская — Волховстрой",
        )
        assertEquals(listOf("s-a", "s-b", "s-c"), sectionsByName(sections) { it.second }.map { it.first })
    }

    @Test fun shownSectionRowGivesTheHighlightToTheLeglessRowWhenExpanded() {
        // Участок без плеч пользователя: строка участка подсвечена всегда, когда он показан.
        assertEquals(true, sectionRowShown(sectionShown = true, withLegs = false, legShown = false, expanded = false))
        assertEquals(false, sectionRowShown(sectionShown = false, withLegs = false, legShown = false, expanded = false))
        // С плечами: показан без плеча - подсвечена строка участка, пока свернута, и строка «Без плеча», когда раскрыта.
        assertEquals(true, sectionRowShown(sectionShown = true, withLegs = true, legShown = false, expanded = false))
        assertEquals(false, sectionRowShown(sectionShown = true, withLegs = true, legShown = false, expanded = true))
        // Показано плечо под участком - подсвечено оно.
        assertEquals(false, sectionRowShown(sectionShown = true, withLegs = true, legShown = true, expanded = true))
    }

    private fun choice(s: SectionProfile) = SectionChoice(s.id, s.name)

    private fun summary(box: com.z_company.domain.track.SectionBox?) = com.z_company.domain.track.SectionSummary(
        id = "sum", name = "Сводный", fromStation = "А", toStation = "В", lengthKm = 10.0, hasProfile = true, updatedAt = 1L, box = box,
    )

    private fun located(id: String, distanceM: Double): LocatedSection {
        val axis = SectionAxis(id, id, listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(40.0, 55.4, 37.0)))
        return LocatedSection(com.z_company.domain.track.SectionMatch(id, distanceM, 20.0), axis, updatedAt = 100L)
    }

    /** Плечо через Веймарн: крайние станции и промежуточная — на оси прямого участка. */
    private fun leg(id: String, from: String, to: String): ServicePhase {
        val reverse = from != "Лужская"
        val a = if (reverse) 100.0 else 0.0
        val b = if (reverse) 0.0 else 100.0
        return ServicePhase(
            id = id,
            departureStation = from,
            arrivalStation = to,
            distance = 100,
            departurePoint = ServicePhasePoint(latAt(a), LON),
            intermediateStations = listOf(ServicePhaseStation(name = "Веймарн", latitude = latAt(40.0), longitude = LON)),
            arrivalPoint = ServicePhasePoint(latAt(b), LON),
        )
    }

    /** Участок по оси вдоль меридиана: Лужская на 0 км, Веймарн на 40, СПбСМ на 100; [detour] - ось обходит Веймарн в 3 км. */
    private fun section(id: String, detour: Boolean): SectionProfile {
        val lengthKm = 100
        val points = (0..lengthKm).map { km ->
            val lat = latAt(km.toDouble())
            val lon = if (detour && km in 38..42) LON + 3_000.0 / FlatMetric.kx(lat) else LON
            AxisPoint(km.toDouble(), lat, lon)
        }
        return SectionProfile(
            id = id, name = "Лужская — СПбСМ ($id)", fromStation = "Лужская", toStation = "СПбСМ", lengthKm = lengthKm.toDouble(),
            axisHash = "hash-$id", axis = SectionAxis(id, "hash-$id", points),
            elements = listOf(ProfileElement(0.0, lengthKm.toDouble())), kmMarks = listOf(KmMark(0.0, 100.0)),
            stations = listOf(SectionStation(0.0, "Лужская"), SectionStation(40.0, "Веймарн"), SectionStation(100.0, "СПбСМ")),
        )
    }

    private companion object {
        const val ALONG = "s-along"
        const val DETOUR = "s-detour"
        const val LAT = 60.0
        const val LON = 30.0
        fun latAt(km: Double): Double = LAT - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
    }
}
