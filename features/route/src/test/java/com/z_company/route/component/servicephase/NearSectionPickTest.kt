package com.z_company.route.component.servicephase

import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionMatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Два участка с общей осью под одним местом («Лужская — Луга» с путями и «Лужская — Будогощь» без). */
class NearSectionPickTest {
    private val luga = located(LUGA, 5.0)
    private val budogoshch = located(BUDOGOSHCH, 3.0)
    private val lugaSecond = luga.copy(match = luga.match.copy(distanceM = 4.0))

    @Test fun legSectionWinsOverTheCurrentOneWhenTheLegIsKnownOnlyByCoordinates() {
        // Сценарий с эмулятора: GPS уже показал «Лужская — Будогощь», затем определился участок плеча - «Лужская — Луга».
        assertEquals(LUGA, pickNearSection(listOf(budogoshch, lugaSecond), emptySet(), LUGA, BUDOGOSHCH, null)?.sectionId)
    }

    @Test fun legSectionIsTakenFromTheStart() {
        assertEquals(LUGA, pickNearSection(listOf(budogoshch, lugaSecond), emptySet(), LUGA, null, null)?.sectionId)
        // Участок плеча вне досягаемости - берётся лучший из названных, а не текущий.
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(budogoshch), setOf(BUDOGOSHCH), LUGA, "old", null)?.sectionId)
    }

    @Test fun accuracyBeatsTheLegSection() {
        // Оба подходят плечу (Будогощь - по названию станций), ось участка плеча далеко от поезда.
        val farLuga = luga.copy(match = luga.match.copy(distanceM = 900.0))
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(budogoshch, farLuga), setOf(BUDOGOSHCH), LUGA, LUGA, null)?.sectionId)
    }

    @Test fun withoutLegSectionKeepTheCurrentOneToAvoidFlicker() {
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(luga, budogoshch), emptySet(), null, BUDOGOSHCH, null)?.sectionId)
        // Текущего рядом нет, а участков на перегоне несколько: карта сама не выбирает (см. factRouteAsks…).
        assertNull(pickNearSection(listOf(luga, budogoshch), emptySet(), null, "left-behind", null))
        // Участок по названным станциям плеча важнее текущего.
        assertEquals(LUGA, pickNearSection(listOf(budogoshch, lugaSecond), setOf(LUGA), null, BUDOGOSHCH, null)?.sectionId)
        assertEquals("branch", pickNearSection(listOf(luga, located("branch", 9.0)), emptySet(), null, "old", "branch")?.sectionId)
    }

    @Test fun factRouteAsksWhichSectionWhenTheStretchHasSeveral() {
        val older = budogoshch.copy(updatedAt = 100L)
        val newer = luga.copy(updatedAt = 200L)
        val nearby = listOf(older, newer)
        // До 11.12.2026 без плеча брался самый свежий (Луга) молча; теперь список уходит тому, кто предложит выбор.
        var offered: List<LocatedSection>? = null
        assertNull(pickNearSection(nearby, emptySet(), null, null, null, onAsk = { offered = it }))
        assertEquals(listOf(BUDOGOSHCH, LUGA), offered?.map { it.match.sectionId })
        // Предложить некому - всё равно не выбирает.
        assertNull(pickNearSection(nearby, emptySet(), null, null, null))
    }

    @Test fun factRouteKeepsTheCurrentSectionInsteadOfSwitchingToTheNewest() {
        val older = budogoshch.copy(updatedAt = 100L)
        val newer = luga.copy(updatedAt = 200L)
        val nearby = listOf(older, newer)
        // Показан более старый участок, рядом оказался свежий с той же осью: сам не перескакивает - пользователь видит тот же участок.
        assertEquals(BUDOGOSHCH, pickNearSection(nearby, emptySet(), null, BUDOGOSHCH, null)?.sectionId)
        assertEquals(BUDOGOSHCH, pickNearSection(nearby, emptySet(), null, BUDOGOSHCH, null, keepCurrentTrack = true)?.sectionId)
    }

    @Test fun factRouteTakesTheSectionChosenEarlier() {
        val older = budogoshch.copy(updatedAt = 100L)
        val newer = luga.copy(updatedAt = 200L)
        val nearby = listOf(older, newer)
        // Участок, выбранный раньше на этом месте, открывается снова - даже если свежий другой.
        assertEquals(BUDOGOSHCH, pickNearSection(nearby, emptySet(), null, null, null, preferredId = BUDOGOSHCH)?.sectionId)
        assertEquals(LUGA, pickNearSection(nearby, emptySet(), null, null, null, preferredId = LUGA)?.sectionId)
        // Выбранный раньше участок здесь не лежит - снова выбирать пользователю.
        assertNull(pickNearSection(nearby, emptySet(), null, null, null, preferredId = "another-city"))
    }

    @Test fun theOnlySectionOfTheStretchIsTakenByItself() {
        // Один участок с профилем - выбирать не из чего.
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(budogoshch), emptySet(), null, null, null)?.sectionId)
        // Второй - тот же путь без профиля: в предложение он не идёт, и без выбора берётся участок с профилем.
        val noProfile = luga.copy(hasProfile = false)
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(noProfile, budogoshch), emptySet(), null, null, null)?.sectionId)
        // Профиля нет ни у одного - как раньше, ближний.
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(budogoshch.copy(hasProfile = false)), emptySet(), null, null, null)?.sectionId)
    }

    @Test fun whereNobodyCanChooseTheNewestSectionIsTakenAsBefore() {
        val older = budogoshch.copy(updatedAt = 100L)
        val newer = luga.copy(updatedAt = 200L)
        // Просмотр трека: выбрать участок на этом экране нечем - берётся самый свежий на общей оси.
        assertEquals(LUGA, pickNearSection(listOf(older, newer), emptySet(), null, null, null, ask = false)?.sectionId)
        assertEquals(LUGA, pickNearSection(listOf(older, newer), emptySet(), null, BUDOGOSHCH, null, ask = false)?.sectionId)
    }

    @Test fun freshnessDoesNotSwitchAtAnAxisCrossing() {
        val crossing = luga.copy(
            axis = SectionAxis(LUGA, "crossing", listOf(AxisPoint(0.0, 55.2, 36.7), AxisPoint(40.0, 55.2, 37.3))),
            updatedAt = 200L,
        )
        val current = budogoshch.copy(updatedAt = 100L)
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(current, crossing), emptySet(), null, BUDOGOSHCH, null)?.sectionId)
    }

    @Test fun crossingAxisIsNotASectionOfThisStretch() {
        // Ось второго участка лишь пересекает первую: под поездом участок один, и он берётся сам.
        val crossing = luga.copy(
            axis = SectionAxis(LUGA, "crossing", listOf(AxisPoint(0.0, 55.2, 36.7), AxisPoint(40.0, 55.2, 37.3))),
            updatedAt = 200L,
        )
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(budogoshch, crossing), emptySet(), null, null, null)?.sectionId)
        assertEquals(listOf(BUDOGOSHCH), sectionsAtStretch(listOf(budogoshch, crossing)).map { it.match.sectionId })
    }

    @Test fun nothingNearGivesNothing() {
        assertNull(pickNearSection(emptyList(), emptySet(), LUGA, BUDOGOSHCH, null))
        assertEquals(FactChoice.None, factSectionChoice(emptyList(), LUGA, null))
    }

    private fun located(id: String, distanceM: Double, hasProfile: Boolean = true): LocatedSection {
        val axis = SectionAxis(id, id, listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(40.0, 55.4, 37.0)))
        return LocatedSection(SectionMatch(id, distanceM, 20.0), axis, updatedAt = 100L, hasProfile = hasProfile)
    }

    private companion object {
        const val LUGA = "luga"
        const val BUDOGOSHCH = "b4d0"
    }
}
