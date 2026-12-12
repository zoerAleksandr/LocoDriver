package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IosCompositeLegTest {
    private val first = EdgeTraversal(GraphEdge("a", "one", 0.0, 1.0, "from", "join", 1.0), 0.0, 1.0)
    private val second = EdgeTraversal(GraphEdge("b", "two", 0.0, 1.0, "to", "join", 1.0), 1.0, 0.0)

    private fun owner(id: String, from: String, lat0: Double, lat1: Double) = IosCompositeLeg.owner(
        id, id, 1.0, listOf(AxisPoint(0.0, lat0, 30.0), AxisPoint(1.0, lat1, 30.0)),
        listOf(ProfileElement(0.0, 1.0, gradePermille = 3.0)),
        listOf(SectionStation(0.0, from), SectionStation(1.0, "Стык")),
        listOf(TrackSignal(0.5, "Ч1", SignalTrack.EVEN, SignalKind.STATION, 1)), emptyList(), emptyList(),
    )
    private val one = owner("one", "Начало", 60.0, 60.009)
    private val two = owner("two", "Конец", 60.018, 60.009)
    private val leg = TrainLeg("Начало", "Конец")

    @Test fun joinsPublishedOwnersAndReversesSecondAxis() {
        val profile = assertNotNull(IosCompositeLeg.compose(listOf(first, second), listOf(one, two), leg))
        assertEquals(2.0, profile.lengthKm)
        assertEquals(listOf(3.0, -3.0), profile.elements.map { it.gradePermille })
        assertEquals(listOf(1, -1), profile.signals.map { it.facing })
        assertEquals(listOf("Начало", "Стык", "Конец"), profile.stations.map { it.name })
    }

    @Test fun refusesMissingOwnerOrDifferentSeamNode() {
        assertNull(IosCompositeLeg.compose(listOf(first, second), listOf(one), leg))
        val wrong = second.copy(edge = second.edge.copy(toNode = "other"))
        assertNull(IosCompositeLeg.compose(listOf(first, wrong), listOf(one, two), leg))
    }

    @Test fun refusesDisconnectedGeometryEvenForSameSeamNode() {
        val disconnected = owner("two", "Конец", 60.030, 60.020)
        assertNull(IosCompositeLeg.compose(listOf(first, second), listOf(one, disconnected), leg))
    }

    @Test fun refusesAlternateShoulderWithoutScheduledViaStation() {
        val wrong = leg.copy(stops = listOf(TrainMapStop("Другая станция", 60.009, 30.04)))
        assertNull(IosCompositeLeg.compose(listOf(first, second), listOf(one, two), wrong))
    }

    @Test fun doesNotExtrapolateTruncatedSurveyAxis() {
        val short = one.copy(axis = SectionAxis("one", "", listOf(
            AxisPoint(0.1, 60.001, 30.0), AxisPoint(1.0, 60.009, 30.0),
        )))
        assertNull(IosCompositeLeg.compose(listOf(first, second), listOf(short, two), leg))
    }

    @Test fun refusesOutOfBoundsAndUnmatchedEndpoints() {
        assertNull(IosCompositeLeg.compose(listOf(first, second.copy(endKm = -0.01)), listOf(one, two), leg))
        assertNull(IosCompositeLeg.compose(listOf(first, second), listOf(one, two), leg.copy(to = "Другая станция")))
    }
}
