package com.z_company.domain.track

data class TrackChoiceDecision(
    val active: ActiveTrackChoice?,
    val divergence: SectionTrackDivergence?,
    val distanceKm: Double,
    val choices: List<TrackChoice>,
    val directionKnown: Boolean,
    val unresolvedInside: Boolean,
)

/** Решение по одной позиции GPS; прежний выбор сохраняется до подтверждённого выхода. */
object TrackChoiceCoordinator {
    fun update(
        section: SectionProfile,
        latitude: Double,
        longitude: Double,
        accuracyM: Double?,
        reversed: Boolean,
        directionKnown: Boolean,
        parity: TrainParity?,
        trainId: String?,
        trainNumber: String?,
        previous: ActiveTrackChoice?,
    ): TrackChoiceDecision {
        if (!latitude.isFinite() || !longitude.isFinite() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0 ||
            (accuracyM != null && (!accuracyM.isFinite() || accuracyM < 0))) {
            return TrackChoiceDecision(previous, null, 0.0, emptyList(), directionKnown, previous == null && section.trackDivergences.isNotEmpty())
        }
        val projection = section.axis.locator.project(latitude, longitude)
        var active = previous
        if (active != null) {
            val d = section.trackDivergences.firstOrNull { it.id == active.divergenceId }
            val rules = d?.let { section.trackChoiceRules(it, reversed) }
            if (active.sectionId != section.id || active.reversed != reversed || active.trainId != trainId ||
                active.trainNumber != trainNumber || d == null ||
                rules?.available(parity)?.none { it.id == active.trackId } != false ||
                hasExitedTrackDivergence(active, section, projection?.kmM?.div(1000), projection?.offsetM, accuracyM)
            ) active = null
        }
        if (active != null) {
            val divergence = section.trackDivergences.first { it.id == active.divergenceId }
            val rules = section.trackChoiceRules(divergence, reversed)
            val distance = if (projection == null) 0.0 else (if (reversed) projection.kmM / 1000.0 - divergence.toKm
                else divergence.fromKm - projection.kmM / 1000.0).coerceAtLeast(0.0)
            return TrackChoiceDecision(active, divergence, distance, rules.available(parity), true, false)
        }
        val validFix = projection != null && projection.offsetM <= 100.0 && (accuracyM == null || accuracyM <= 50.0)
        val upcoming = if (directionKnown && validFix) upcomingTrackChoice(section, projection!!.kmM / 1000.0, reversed, parity) else null
        val insideOnBase = if (validFix) section.trackDivergences.firstOrNull {
            projection!!.kmM / 1000.0 > it.fromKm && projection.kmM / 1000.0 < it.toKm
        } else null
        val insideAlternatives = if (accuracyM == null || accuracyM <= 25.0) section.trackDivergences.filter { divergence ->
            section.trackChoiceRules(divergence, reversed).available(parity).any { choice ->
                val route = divergence.tracks[choice.id] ?: return@any false
                val axis = route.profile.axis
                val latPad = 30.0 / FlatMetric.M_PER_DEG_LAT
                val lonPad = 30.0 / kotlin.math.abs(FlatMetric.kx(latitude)).coerceAtLeast(1.0)
                if (latitude !in (axis.minLat - latPad)..(axis.maxLat + latPad) ||
                    longitude !in (axis.minLon - lonPad)..(axis.maxLon + lonPad)) return@any false
                val hit = axis.locator.project(latitude, longitude)
                hit != null && hit.offsetM <= 30.0 && hit.kmM > 100 && hit.kmM < route.profile.lengthKm * 1000 - 100
            }
        } else emptyList()
        // Если GPS одинаково близок к нескольким расхождениям, не выбираем профиль автоматически.
        val ambiguous = insideOnBase == null && insideAlternatives.size > 1
        val inside = insideOnBase ?: insideAlternatives.singleOrNull()
        if ((!directionKnown && inside != null) || ambiguous) {
            return TrackChoiceDecision(null, inside, 0.0, emptyList(), false, true)
        }
        val defaultChoice = upcoming?.selected
        if (active == null && inside == null && upcoming != null && upcoming.distanceKm <= 10.0 && defaultChoice != null) {
            active = ActiveTrackChoice(section.id, upcoming.divergence.id, defaultChoice.id, reversed, trainId, trainNumber)
        }
        val divergence = active?.let { choice -> section.trackDivergences.firstOrNull { it.id == choice.divergenceId } }
            ?: inside ?: upcoming?.takeIf { it.distanceKm <= 10.0 }?.divergence
        if (divergence == null) return TrackChoiceDecision(active, null, 0.0, emptyList(), directionKnown, false)
        val rules = section.trackChoiceRules(divergence, reversed)
        val distance = if (projection == null) 0.0 else (if (reversed) projection.kmM / 1000.0 - divergence.toKm
                                                        else divergence.fromKm - projection.kmM / 1000.0).coerceAtLeast(0.0)
        return TrackChoiceDecision(active, divergence, distance, rules.available(parity), directionKnown, active == null && inside != null)
    }
}
