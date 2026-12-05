package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackInventoryTest {
    @Test fun labelsAndDefaultsAreIndependentOfTrackGeometry() {
        val range = SectionTrackInventoryRange(0.0, 10.0, listOf("3", "4"), "4",
            forwardDefaults = mapOf("even" to "4"), reverseDefaults = mapOf("odd" to "3"), sharedProfile = false)
        assertTrue(resolveTrackInventory(range, false, TrainParity.EVEN).hasBaseProfile)
        val unknown = resolveTrackInventory(range, true, TrainParity.ODD)
        assertEquals("3", unknown.selected)
        assertFalse(unknown.hasBaseProfile)
        assertFalse(unknown.profileAvailable(false))
        assertTrue(unknown.profileAvailable(true))
        val baseFallback = resolveTrackInventory(range, false, null)
        assertEquals("4", baseFallback.selected)
        assertTrue(baseFallback.profileAvailable(false))
        val noBase = resolveTrackInventory(range.copy(baseTrack = null), false, null)
        assertEquals(null, noBase.selected)
        assertFalse(noBase.profileAvailable(true))
        assertTrue(resolveTrackInventory(range, true, TrainParity.ODD, "4").hasBaseProfile)
        assertEquals(null, resolveTrackInventory(range, true, TrainParity.ODD, "1").selected)
        assertTrue(resolveTrackInventory(range.copy(sharedProfile = true), true, TrainParity.ODD).profileAvailable(false))
    }

    @Test fun singleTrackDoesNotNeedParity() {
        val range = SectionTrackInventoryRange(0.0, 4.0, listOf("7"), "7")
        assertEquals("7", resolveTrackInventory(range, false, null).selected)
        assertTrue(resolveTrackInventory(range, false, null).hasBaseProfile)
    }
}
