package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosProfileLegTest {
    private val stops = listOf(SectionStation(2.0, "Альфа"), SectionStation(8.0, "Бета"))

    @Test fun exactFirstThenMostRecentlyPublishedWithProfile() {
        val leg = TrainLeg("Бета", "Альфа")
        val exact = IosProfileLeg.summary("x", "Альфа — Бета", "Альфа", "Бета", 10.0, 1, 10.0, null)
        val newer = IosProfileLeg.summary("n", "Альфа — Бета — Гамма", "Альфа", "Гамма", 12.0, 1, 20.0, null)
        val older = newer.copy(id = "o", updatedAt = 5)
        val unpublished = exact.copy(id = "u", hasProfile = false, updatedAt = 40)
        assertEquals(listOf("x", "n", "o"), IosProfileLeg.ordered(listOf(older, newer, unpublished, exact), leg).map { it.id })
    }

    @Test fun reverseInnerLegAndWarnWhenAnEndIsMissing() {
        val summary = IosProfileLeg.summary("x", "Участок", "Север", "Юг", 10.0, 1, 10.0, null)
        val fit = IosProfileLeg.evaluate(summary, stops, emptyList(), TrainLeg("Бета", "Альфа"))
        assertTrue(fit.matches)
        assertTrue(fit.reversed)
        assertEquals(2.0, fit.lowerKm)
        assertEquals(8.0, fit.upperKm)
        assertTrue(fit.complete)
        val mismatch = IosProfileLeg.evaluate(summary, stops, emptyList(), TrainLeg("Бета", "Гамма"))
        assertFalse(mismatch.matches)
        assertFalse(IosProfileLeg.preferred(mismatch, fit))
    }

    @Test fun stationWithoutNameOnSectionUsesItsDirectoryCoordinates() {
        val geometry = (0..10).map { AxisPoint(it.toDouble(), 59.0, 30.0 + it * 0.015) }
        val published = IosProfileLeg.summary("x", "Иной заголовок", "Север", "Юг", 10.0, 1, 10.0,
            listOf(59.0, 30.0, 59.0, 30.15))
        val leg = TrainLeg("Альфа", "Бета",
            listOf(TrainMapStop("Альфа", 59.0, 30.03), TrainMapStop("Бета", 59.0, 30.12)))
        assertEquals("x", IosProfileLeg.ordered(listOf(published), leg).single().id)
        val fit = IosProfileLeg.evaluate(published, emptyList(), geometry, leg)
        assertTrue(fit.matches)
        assertFalse(fit.reversed)
        assertEquals(2.0, fit.lowerKm, 1e-6)
        assertEquals(8.0, fit.upperKm, 1e-6)
    }
}
