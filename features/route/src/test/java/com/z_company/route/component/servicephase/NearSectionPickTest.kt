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
        assertEquals(LUGA, pickNearSection(listOf(luga, budogoshch), emptySet(), null, "left-behind", null)?.sectionId)
        // Участок по названным станциям плеча важнее текущего.
        assertEquals(LUGA, pickNearSection(listOf(budogoshch, lugaSecond), setOf(LUGA), null, BUDOGOSHCH, null)?.sectionId)
        assertEquals("branch", pickNearSection(listOf(luga, located("branch", 9.0)), emptySet(), null, "old", "branch")?.sectionId)
    }

    @Test fun factRoutePrefersTheNewestSectionOnTheSameAxis() {
        val older = budogoshch.copy(updatedAt = 100L)
        val newer = luga.copy(updatedAt = 200L)
        val nearby = listOf(older, newer)
        assertEquals(LUGA, pickNearSection(nearby, emptySet(), null, null, null)?.sectionId)
        assertEquals(LUGA, pickNearSection(nearby, emptySet(), null, BUDOGOSHCH, null)?.sectionId)
        assertEquals(BUDOGOSHCH, pickNearSection(nearby, setOf(BUDOGOSHCH), BUDOGOSHCH, LUGA, null)?.sectionId)
        assertEquals(BUDOGOSHCH, pickNearSection(nearby, emptySet(), null, BUDOGOSHCH, null, keepCurrentTrack = true)?.sectionId)
    }

    @Test fun freshnessDoesNotSwitchAtAnAxisCrossing() {
        val crossing = luga.copy(
            axis = SectionAxis(LUGA, "crossing", listOf(AxisPoint(0.0, 55.2, 36.7), AxisPoint(40.0, 55.2, 37.3))),
            updatedAt = 200L,
        )
        val current = budogoshch.copy(updatedAt = 100L)
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(current, crossing), emptySet(), null, BUDOGOSHCH, null)?.sectionId)
    }

    @Test fun nothingNearGivesNothing() {
        assertNull(pickNearSection(emptyList(), emptySet(), LUGA, BUDOGOSHCH, null))
    }

    private fun located(id: String, distanceM: Double): LocatedSection {
        val axis = SectionAxis(id, id, listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(40.0, 55.4, 37.0)))
        return LocatedSection(SectionMatch(id, distanceM, 20.0), axis, updatedAt = 100L)
    }

    private companion object {
        const val LUGA = "luga"
        const val BUDOGOSHCH = "b4d0"
    }
}
