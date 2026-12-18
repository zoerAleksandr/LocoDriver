package com.z_company.route.component.servicephase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Du61ArchiveTracksTest {
    @Test fun warningOfferUsesTheRouteShownOnMapRatherThanTheProfileName() {
        assertEquals("Луга - Веймарн", du61MapOfferLocation(null, "Луга → Веймарн", "Лужская — Луга"))
        assertEquals("Лужская - Луга", du61MapOfferLocation("Лужская — Луга", "Луга → Веймарн", "Лужская — Волховстрой"))
        assertEquals("Лужская - Луга", du61MapOfferLocation(null, " ", "Лужская — Луга"))
    }

    @Test fun archiveTitlesUseHyphenWithoutTouchingStationName() {
        assertEquals("Арзамас-II - Сергач", du61SectionTitle("Арзамас-II — Сергач"))
        assertEquals("Вековка - Муром", du61SectionTitle("Вековка→Муром"))
    }

    @Test fun tracksAreTakenFromInventoryAndSortedNumerically() {
        assertEquals(listOf("1", "2", "3", "12"), orderedDu61Paths(listOf("3", "12", "2", "1", "2", "")))
        assertEquals(listOf("2"), orderedDu61Paths(listOf("2", "2")))
    }

    @Test fun generalActiveWarningIsNotFilteredOnMapBySelectedPath() {
        for (path in listOf(null, "1", "2", "3")) {
            assertTrue(du61AppliesToMapPath(null, path))
        }
        assertTrue(du61AppliesToMapPath("2", "2"))
        assertFalse(du61AppliesToMapPath("2", "1"))
        assertFalse(du61AppliesToMapPath("2", null))
    }

    @Test fun matchingRequiresBothTheWarningLabelAndTheSourceSection() {
        assertTrue(du61MatchesPath("3", "3", listOf("1", "2", "3")))
        assertFalse(du61MatchesPath("2", "3", listOf("1", "2", "3")))
        assertFalse(du61MatchesPath(null, "3", listOf("1", "2", "3")))
        assertFalse(du61MatchesPath("3", "3", listOf("1", "2")))
    }
}
