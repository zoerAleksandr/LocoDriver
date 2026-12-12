package com.z_company.domain.track

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Read-only iOS adapter for Android's shared VirtualSection. No synthetic live lock or limits. */
object IosCompositeLeg {
    fun owner(
        id: String, name: String, lengthKm: Double, geometry: List<AxisPoint>,
        elements: List<ProfileElement>, stations: List<SectionStation>,
        signals: List<TrackSignal>, crossings: List<SectionCrossing>, brakeTests: List<SectionBrakeTest>,
    ): SectionProfile = SectionProfile(
        id, name, "", "", lengthKm, "", SectionAxis(id, "", geometry),
        elements, emptyList(), stations, signals, crossings, brakeTests,
    )

    fun signal(km: Double, label: String, track: String?, facing: Int): TrackSignal? {
        val parity = when (track?.uppercase()) {
            "E", "EVEN", "Ч" -> SignalTrack.EVEN
            "O", "ODD", "Н" -> SignalTrack.ODD
            else -> return null
        }
        return TrackSignal(km, label, parity, SignalKind.PASS, facing)
    }

    fun crossing(km: Double, label: String, track: String?) = SectionCrossing(
        km, label, track = when (track?.uppercase()) {
            "E", "EVEN", "Ч" -> CrossingTrack.EVEN
            "O", "ODD", "Н" -> CrossingTrack.ODD
            else -> CrossingTrack.ALL
        },
    )

    fun brakeTest(km: Double, label: String, direction: Int) = SectionBrakeTest(
        km, label, direction = when (direction) {
            1 -> BrakeTestDirection.FORWARD
            -1 -> BrakeTestDirection.REVERSE
            else -> BrakeTestDirection.UNASSIGNED
        },
    )

    @Throws(Exception::class)
    fun compose(traversals: List<EdgeTraversal>, owners: List<SectionProfile>, leg: TrainLeg): SectionProfile? {
        val byId = owners.associateBy { it.id }
        if (byId.size !in 2..8 || traversals.size !in 2..192 ||
            byId.size != owners.size || traversals.map { it.edge.sectionId }.toSet() != byId.keys ||
            owners.sumOf { it.axis.points.size } > 100_000) return null
        var lastCoordinate: Pair<Double, Double>? = null
        var lastTraversal: EdgeTraversal? = null
        for (t in traversals) {
            val owner = byId[t.edge.sectionId] ?: return null
            val lo = min(t.startKm, t.endKm)
            val hi = max(t.startKm, t.endKm)
            if (!lo.isFinite() || !hi.isFinite() || lo < 0 || hi > owner.lengthKm || hi - lo < 0.000001 ||
                !t.edge.fromKm.isFinite() || !t.edge.toKm.isFinite() || lo < t.edge.fromKm - 0.000001 ||
                hi > t.edge.toKm + 0.000001) return null
            val axisStart = owner.axis.points.firstOrNull()?.km ?: return null
            val axisEnd = owner.axis.points.lastOrNull()?.km ?: return null
            if (lo < axisStart - 0.000001 || hi > axisEnd + 0.000001) return null
            val start = owner.axis.latLonAt(t.startKm) ?: return null
            val previous = lastTraversal
            if (previous != null && previous.edge.sectionId == t.edge.sectionId &&
                abs(previous.endKm - t.startKm) > 0.001) return null
            if (previous != null && previous.edge.sectionId != t.edge.sectionId) {
                val priorNode = boundaryNode(previous.edge, previous.endKm) ?: return null
                val nextNode = boundaryNode(t.edge, t.startKm) ?: return null
                if (priorNode != nextNode) return null
            }
            lastCoordinate?.let { end ->
                if (TrackAnalysis.distanceM(end.first, end.second, start.first, start.second) > 100.0) return null
            }
            lastCoordinate = owner.axis.latLonAt(t.endKm) ?: return null
            lastTraversal = t
        }
        val result = VirtualSection.compose(traversals, byId, "${leg.from} — ${leg.to}") ?: return null
        if (!result.hasProfile || result.lengthKm !in 0.001..2_000.0) return null
        var previousKm = 0.0
        // Endpoints and intervening stops must agree with the planned shoulder in travel order.
        for (stop in leg.stops) {
            val hit = result.axis.locator.project(stop.latitude, stop.longitude)
                ?.takeIf { abs(it.offsetM) <= TrackWarnings.STATION_MAX_OFFSET_M } ?: return null
            val km = hit.kmM / 1_000.0
            if (km < previousKm - 0.05 ||
                (SectionPicker.sameStation(stop.name, leg.from) && km > 0.50) ||
                (SectionPicker.sameStation(stop.name, leg.to) && result.lengthKm - km > 0.50)) return null
            previousKm = max(previousKm, km)
        }
        if (leg.pointOf(leg.from) == null &&
            result.stations.none { it.km in -0.05..0.05 && SectionPicker.sameStation(it.name, leg.from) }) return null
        if (leg.pointOf(leg.to) == null &&
            result.stations.none { abs(it.km - result.lengthKm) <= 0.05 && SectionPicker.sameStation(it.name, leg.to) }) return null
        return result
    }

    private fun boundaryNode(edge: GraphEdge, km: Double): String? = when {
        abs(km - edge.fromKm) <= 0.001 -> edge.fromNode.takeIf(String::isNotBlank)
        abs(km - edge.toKm) <= 0.001 -> edge.toNode.takeIf(String::isNotBlank)
        else -> null
    }
}
