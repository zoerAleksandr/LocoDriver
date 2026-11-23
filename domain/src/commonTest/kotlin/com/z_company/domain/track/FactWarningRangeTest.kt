package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FactWarningRangeTest {
    @Test
    fun forward_places_end_between_train_and_junction() {
        val range = assertNotNull(FactRoute.forwardRange(12.0, 5.0, reversed = false, junctionKm = 6.0))

        assertTrue(FactRoute.containsAheadEnd(range, 4.0, 5.5, reversed = false))
        assertTrue(FactRoute.containsAheadEnd(range, 6.0, 6.0, reversed = false))
        assertFalse(FactRoute.containsAheadEnd(range, 4.0, 4.0, reversed = false))
        assertFalse(FactRoute.containsAheadEnd(range, 5.5, 6.5, reversed = false))
    }

    @Test
    fun reverse_places_end_between_train_and_junction() {
        val range = assertNotNull(FactRoute.forwardRange(12.0, 7.0, reversed = true, junctionKm = 6.0))

        assertTrue(FactRoute.containsAheadEnd(range, 6.5, 9.0, reversed = true))
        assertTrue(FactRoute.containsAheadEnd(range, 6.0, 6.0, reversed = true))
        assertFalse(FactRoute.containsAheadEnd(range, 8.0, 8.0, reversed = true))
        assertFalse(FactRoute.containsAheadEnd(range, 5.5, 6.5, reversed = true))
    }

    @Test
    fun without_junction_ranges_end_at_section_edges() {
        assertEquals(5.0..12.0, FactRoute.forwardRange(12.0, 5.0, reversed = false, junctionKm = null))
        assertEquals(0.0..5.0, FactRoute.forwardRange(12.0, 5.0, reversed = true, junctionKm = null))
    }

    @Test
    fun a_nearby_junction_is_ahead_until_the_train_reaches_it() {
        assertTrue(FactRoute.isAhead(5.0, 4.98, reversed = false))
        assertTrue(FactRoute.isAhead(5.0, 5.02, reversed = true))
        assertFalse(FactRoute.isAhead(5.0, 5.01, reversed = false))
        assertFalse(FactRoute.isAhead(5.0, 4.99, reversed = true))
    }

    @Test
    fun profile_keeps_the_margin_behind_the_train_without_extending_past_the_junction() {
        val points = listOf(AxisPoint(0.0, 55.0, 30.0), AxisPoint(12.0, 55.12, 30.0))
        val section = SectionProfile(
            id = "section", name = "Section", fromStation = "", toStation = "", lengthKm = 12.0, axisHash = "axis",
            axis = SectionAxis("section", "axis", points), elements = emptyList(), kmMarks = emptyList(), stations = emptyList(),
        )

        assertEquals(3.0..6.0, FactRoute.axisRangeAt(section, 5.0, reversed = false, junctionKm = 6.0))
        assertEquals(6.0..9.0, FactRoute.axisRangeAt(section, 7.0, reversed = true, junctionKm = 6.0))
    }
}
