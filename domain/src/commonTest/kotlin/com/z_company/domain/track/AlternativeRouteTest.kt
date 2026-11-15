package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AlternativeRouteTest {
    private fun section(id: String, length: Double, grade: Double) = SectionProfile(
        id, id, "", "", length, id,
        SectionAxis(id, id, listOf(AxisPoint(0.0, 55.0, 30.0), AxisPoint(length, 55.1, 30.1))),
        listOf(ProfileElement(0.0, length, grade)), listOf(KmMark(0.0, 100.0)), emptyList(),
    )

    @Test
    fun different_length_and_mileage_in_both_directions() {
        val base = section("base", 10.0, 1.0)
        val track = section("3", 3.0, 5.0)
        val alternative = AlternativeRoute("divergence", 2.0, 4.0, track)
        val forward = assertNotNull(AlternativeRouteComposer.compose(base, alternative, false))
        assertEquals(11.0, forward.lengthKm, 1e-9)
        assertEquals(100.0, KmMarks.toAbs(forward.kmMarks, 2.0)!!, 1e-9)
        assertEquals(104.0, KmMarks.toAbs(forward.kmMarks, 5.0)!!, 1e-9)
        val reverse = assertNotNull(AlternativeRouteComposer.compose(base, alternative, true))
        assertEquals(11.0, reverse.lengthKm, 1e-9)
        assertEquals(103.0, KmMarks.toAbs(reverse.kmMarks, 6.0)!!, 1e-9)
        assertEquals(-5.0, reverse.elements.first { it.startKm == 6.0 }.gradePermille, 1e-9)
    }

    @Test
    fun virtual_section_keeps_divergence_and_reverses_rules() {
        val track = section("3", 3.0, 5.0)
        val choice = TrackChoice("3", "3", setOf(TrainParity.ODD))
        val forward = TrackChoiceRules(listOf(choice), mapOf(TrainParity.ODD to "3"))
        val reverse = TrackChoiceRules(emptyList())
        val div = SectionTrackDivergence("d", 2.0, 4.0,
            mapOf("3" to AlternativeRoute("3", 2.0, 4.0, track)), forward, reverse)
        val base = section("base", 10.0, 1.0).copy(trackDivergences = listOf(div))
        val edge = GraphEdge("edge", base.id, 0.0, 10.0, "a", "b", 10.0)
        val result = assertNotNull(VirtualSection.compose(listOf(EdgeTraversal(edge, 10.0, 0.0)), mapOf(base.id to base)))
        val mapped = result.trackDivergences.single()
        assertEquals(6.0, mapped.fromKm, 1e-9)
        assertEquals(8.0, mapped.toKm, 1e-9)
        assertEquals(reverse, mapped.forward)
        assertEquals(forward, mapped.reverse)
        assertEquals(-5.0, mapped.tracks.getValue("3").profile.elements.single().gradePermille, 1e-9)
        assertNull(VirtualSection.compose(listOf(EdgeTraversal(edge, 3.0, 10.0)), mapOf(base.id to base)))
    }
}
