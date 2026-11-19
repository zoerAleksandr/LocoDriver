package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Привязка переездов к пути: виден на своём литере, «все пути» - на любом; без светофоров привязка не применяется. */
class CrossingTrackTest {

    @Test fun `letters match signal tracks`() {
        assertEquals("Ч", CrossingTrack.EVEN.letter)
        assertEquals("Н", CrossingTrack.ODD.letter)
        assertEquals("все", CrossingTrack.ALL.letter)
        assertEquals(SignalTrack.EVEN, CrossingTrack.EVEN.signalTrack)
        assertEquals(SignalTrack.ODD, CrossingTrack.ODD.signalTrack)
        assertNull(CrossingTrack.ALL.signalTrack)
    }

    @Test fun `bound crossing is visible only on its own track`() {
        assertTrue(SectionCrossing(km = 1.0, track = CrossingTrack.EVEN).visibleFor(SignalTrack.EVEN, sectionHasSignals = true))
        assertFalse(SectionCrossing(km = 1.0, track = CrossingTrack.EVEN).visibleFor(SignalTrack.ODD, sectionHasSignals = true))
        assertTrue(SectionCrossing(km = 1.0, track = CrossingTrack.ODD).visibleFor(SignalTrack.ODD, sectionHasSignals = true))
        assertFalse(SectionCrossing(km = 1.0, track = CrossingTrack.ODD).visibleFor(SignalTrack.EVEN, sectionHasSignals = true))
    }

    @Test fun `unbound crossing is visible on any track`() {
        val crossing = SectionCrossing(km = 1.0)
        assertEquals(CrossingTrack.ALL, crossing.track)
        assertTrue(crossing.visibleFor(SignalTrack.EVEN, sectionHasSignals = true))
        assertTrue(crossing.visibleFor(SignalTrack.ODD, sectionHasSignals = true))
    }

    @Test fun `section without signals shows every crossing`() {
        val bound = SectionCrossing(km = 1.0, track = CrossingTrack.EVEN)
        assertTrue(bound.visibleFor(SignalTrack.ODD, sectionHasSignals = false))
    }
}
