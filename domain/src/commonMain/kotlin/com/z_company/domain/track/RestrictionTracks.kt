package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop

data class RestrictionTrackOptions(val labels: List<String>, val defaultLabel: String?)

fun restrictionPlaceWithTrack(place: String, trackLabel: String?): String =
    if (trackLabel == null) place else listOf(place, "Путь $trackLabel").filter { it.isNotBlank() }.joinToString(" · ")

data class RestrictionTrackZone(
    val profile: SectionProfile,
    val warning: ResolvedWarning,
    val baseFromKm: Double,
    val baseToKm: Double,
    val alternative: AlternativeRoute? = null,
)

object RestrictionTracks {
    private const val EPS_KM = 1e-6

    fun options(
        ranges: List<SectionTrackInventoryRange>,
        fromKm: Double,
        toKm: Double,
        reversed: Boolean,
        parity: TrainParity?,
        directionKnown: Boolean,
    ): RestrictionTrackOptions? {
        val atPlace = rangesAt(ranges, fromKm, toKm, reversed).filter { it.labels.size > 1 }
        if (atPlace.isEmpty()) return null
        val labels = atPlace.flatMap { it.labels }.distinct()
        val defaults = atPlace.map { range ->
            resolveTrackInventory(range, reversed, parity.takeIf { directionKnown }, directionKnown = directionKnown).selected
        }
        return RestrictionTrackOptions(labels, defaults.distinct().singleOrNull())
    }

    fun rangesAt(
        ranges: List<SectionTrackInventoryRange>,
        fromKm: Double,
        toKm: Double,
        reversed: Boolean,
    ): List<SectionTrackInventoryRange> {
        val start = minOf(fromKm, toKm)
        val end = maxOf(fromKm, toKm)
        if (!start.isFinite() || !end.isFinite()) return emptyList()
        if (end - start > EPS_KM) return ranges.filter { it.fromKm < end && it.toKm > start }
        val touching = ranges.filter { start >= it.fromKm - EPS_KM && start <= it.toKm + EPS_KM }
        val ahead = if (reversed) touching.filter { it.fromKm < start - EPS_KM }
        else touching.filter { it.toKm > start + EPS_KM }
        return ahead.ifEmpty { touching }
    }

    fun covers(
        ranges: List<SectionTrackInventoryRange>,
        fromKm: Double,
        toKm: Double,
        label: String,
    ): Boolean {
        val start = minOf(fromKm, toKm)
        val end = maxOf(fromKm, toKm)
        if (!start.isFinite() || !end.isFinite()) return false
        val onTrack = ranges.filter { label in it.labels && it.toKm >= start && it.fromKm <= end }.sortedBy { it.fromKm }
        if (end - start <= EPS_KM) return onTrack.isNotEmpty()
        var covered = start
        for (range in onTrack) {
            if (range.fromKm > covered + EPS_KM) return false
            covered = maxOf(covered, range.toKm)
            if (covered >= end - EPS_KM) return true
        }
        return false
    }

    fun resolve(section: SectionProfile, warning: TrackWarning, stops: List<TrainMapStop> = emptyList()): RestrictionTrackZone? {
        if (warning.sectionId != section.id) return null
        val label = warning.trackLabel
        if (label == null) {
            val zone = TrackWarnings.resolve(section, warning, stops) ?: return null
            if (TrackWarnings.placementIssue(section, zone) != null) return null
            return RestrictionTrackZone(section, zone, zone.fromKm, zone.toKm)
        }
        val routes = section.trackDivergences.flatMap { divergence ->
            (divergence.forward.choices + divergence.reverse.choices).filter { it.label == label }
                .mapNotNull { divergence.tracks[it.id] }
        }.distinctBy { Triple(it.id, it.fromKm, it.toKm) }
        val nearPlace = routes.filter { it.fromKm <= warning.endRelKm && it.toKm >= warning.startRelKm }
        val alternatives = nearPlace.mapNotNull { route ->
            val local = warning.copy(
                sectionId = route.profile.id,
                startRelKm = route.toLocalKm(warning.startRelKm).coerceAtLeast(0.0),
                endRelKm = route.toLocalKm(warning.endRelKm).coerceAtMost(route.profile.lengthKm),
            )
            if (warning.startAbsKm != null && route.profile.kmMarks.isEmpty()) return@mapNotNull null
            val zone = TrackWarnings.resolve(route.profile, local, stops) ?: return@mapNotNull null
            if (zone.fromKm < -EPS_KM || zone.toKm > route.profile.lengthKm + EPS_KM ||
                TrackWarnings.placementIssue(route.profile, zone) != null) return@mapNotNull null
            val from = route.toBaseKm(zone.fromKm)
            val to = route.toBaseKm(zone.toKm)
            if (!covers(section.trackRanges, from, to, label)) return@mapNotNull null
            RestrictionTrackZone(route.profile, zone.copy(warning = warning), from, to, route)
        }
        if (alternatives.isNotEmpty()) return alternatives.singleOrNull()
        val zone = TrackWarnings.resolve(section, warning, stops) ?: return null
        if (warning.startAbsKm != null && section.kmMarks.isEmpty() ||
            routes.any { it.fromKm < zone.toKm && it.toKm > zone.fromKm } ||
            !covers(section.trackRanges, zone.fromKm, zone.toKm, label) ||
            rangesAt(section.trackRanges, zone.fromKm, zone.toKm, false).any { !it.sharedProfile && it.baseTrack != label } ||
            TrackWarnings.placementIssue(section, zone) != null) return null
        return RestrictionTrackZone(section, zone, zone.fromKm, zone.toKm)
    }

    fun toComposedKm(route: AlternativeRoute, baseKm: Double): Double = when {
        baseKm <= route.fromKm -> baseKm
        baseKm >= route.toKm -> baseKm + route.profile.lengthKm - (route.toKm - route.fromKm)
        else -> route.fromKm + route.toLocalKm(baseKm)
    }

    fun fromComposedKm(route: AlternativeRoute, km: Double): Double = when {
        km <= route.fromKm -> km
        km >= route.fromKm + route.profile.lengthKm -> km - route.profile.lengthKm + (route.toKm - route.fromKm)
        else -> route.toBaseKm(km - route.fromKm)
    }

    private fun AlternativeRoute.toLocalKm(km: Double): Double = (km - fromKm) * profile.lengthKm / (toKm - fromKm)

    private fun AlternativeRoute.toBaseKm(km: Double): Double = fromKm + km * (toKm - fromKm) / profile.lengthKm
}
