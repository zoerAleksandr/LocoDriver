package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestrictionTracksTest {
    private val ranges = listOf(
        SectionTrackInventoryRange(0.0, 3.0, listOf("I", "II"), "I",
            forwardDefaults = mapOf("even" to "II", "odd" to "I"),
            reverseDefaults = mapOf("even" to "I", "odd" to "II")),
        SectionTrackInventoryRange(3.0, 6.0, listOf("III", "IV"), "III",
            forwardDefaults = mapOf("even" to "III", "odd" to "IV"),
            reverseDefaults = mapOf("even" to "IV", "odd" to "III")),
        SectionTrackInventoryRange(6.0, 8.0, listOf("IV"), "IV"),
    )

    @Test
    fun optionsOnlyIncludeTracksOnTheChosenSegment() {
        assertEquals(RestrictionTrackOptions(listOf("III", "IV"), "III"), options(3.0, 6.0))
        assertEquals(RestrictionTrackOptions(listOf("I", "II"), "II"), options(0.0, 3.0))
    }

    @Test
    fun defaultFollowsDirectionAndTrainParity() {
        assertEquals("IV", options(3.0, 6.0, parity = TrainParity.ODD)?.defaultLabel)
        assertEquals("IV", options(3.0, 6.0, reversed = true)?.defaultLabel)
        assertEquals("III", options(3.0, 6.0, reversed = true, parity = TrainParity.ODD)?.defaultLabel)
    }

    @Test
    fun stationAtTrackBoundaryUsesTheInventoryAhead() {
        assertEquals(listOf("III", "IV"), options(3.0, 3.0)?.labels)
        assertEquals(listOf("I", "II"), options(3.0, 3.0, reversed = true)?.labels)
    }

    @Test
    fun singleTrackAndUndigitizedPlacesDoNotOfferAChoice() {
        assertNull(options(6.0, 8.0))
        assertNull(options(8.1, 9.0))
    }

    @Test
    fun conflictingDefaultsAcrossPlaceRequireAnExplicitChoice() {
        assertEquals(RestrictionTrackOptions(listOf("I", "II", "III", "IV"), null), options(2.0, 4.0))
    }

    @Test
    fun selectedTrackMustCoverTheWholeWarningZone() {
        assertTrue(RestrictionTracks.covers(ranges, 5.0, 7.0, "IV"))
        assertFalse(RestrictionTracks.covers(ranges, 5.0, 7.0, "III"))
        assertFalse(RestrictionTracks.covers(ranges, 5.0, 8.1, "IV"))
    }

    private fun options(
        fromKm: Double, toKm: Double, reversed: Boolean = false, parity: TrainParity = TrainParity.EVEN,
    ) = RestrictionTracks.options(ranges, fromKm, toKm, reversed, parity, directionKnown = true)
}
