package com.z_company.route.component.servicephase

import com.z_company.domain.track.SectionMatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Два участка с общей осью под одним местом («Лужская — Луга» с путями и «Лужская — Будогощь» без). */
class NearSectionPickTest {
    private val luga = SectionMatch(LUGA, 5.0, 20.0)
    private val budogoshch = SectionMatch(BUDOGOSHCH, 3.0, 20.0)
    private val lugaSecond = luga.copy(distanceM = 4.0)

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
        val farLuga = luga.copy(distanceM = 900.0)
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(budogoshch, farLuga), setOf(BUDOGOSHCH), LUGA, LUGA, null)?.sectionId)
    }

    @Test fun withoutLegSectionKeepTheCurrentOneToAvoidFlicker() {
        assertEquals(BUDOGOSHCH, pickNearSection(listOf(luga, budogoshch), emptySet(), null, BUDOGOSHCH, null)?.sectionId)
        assertEquals(LUGA, pickNearSection(listOf(luga, budogoshch), emptySet(), null, "left-behind", null)?.sectionId)
        // Участок по названным станциям плеча важнее текущего.
        assertEquals(LUGA, pickNearSection(listOf(budogoshch, lugaSecond), setOf(LUGA), null, BUDOGOSHCH, null)?.sectionId)
        assertEquals("branch", pickNearSection(listOf(luga, SectionMatch("branch", 9.0, 1.0)), emptySet(), null, "old", "branch")?.sectionId)
    }

    @Test fun nothingNearGivesNothing() {
        assertNull(pickNearSection(emptyList(), emptySet(), LUGA, BUDOGOSHCH, null))
    }

    private companion object {
        const val LUGA = "luga"
        const val BUDOGOSHCH = "b4d0"
    }
}
