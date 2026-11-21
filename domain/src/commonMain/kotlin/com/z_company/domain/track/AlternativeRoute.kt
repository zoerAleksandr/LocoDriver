package com.z_company.domain.track

/** Фрагмент другой оси между точками основной оси; длина осей может различаться. */
data class AlternativeRoute(
    val id: String,
    val fromKm: Double,
    val toKm: Double,
    val profile: SectionProfile,
)

data class SectionTrackDivergence(
    val id: String,
    val fromKm: Double,
    val toKm: Double,
    val tracks: Map<String, AlternativeRoute>,
    val forward: TrackChoiceRules,
    val reverse: TrackChoiceRules,
)

/** Собирает ось по выбранному пути с сохранением его собственного километража. */
object AlternativeRouteComposer {
    private const val MAX_JOIN_DISTANCE_M = 75.0

    private fun joinDistance(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dy = (a.first - b.first) * FlatMetric.M_PER_DEG_LAT
        val dx = (a.second - b.second) * FlatMetric.kx((a.first + b.first) / 2)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    fun compose(base: SectionProfile, alternative: AlternativeRoute, reversed: Boolean): SectionProfile? {
        val start = alternative.fromKm
        val end = alternative.toKm
        val branch = alternative.profile
        if (alternative.id.isBlank() || !start.isFinite() || !end.isFinite() ||
            start < 0 || end <= start || end > base.lengthKm || branch.lengthKm <= 0 ||
            branch.id == base.id || base.axis.points.size < 2 || branch.axis.points.size < 2
        ) return null
        val baseStart = base.axis.latLonAt(start) ?: return null
        val baseEnd = base.axis.latLonAt(end) ?: return null
        val branchStart = branch.axis.latLonAt(0.0) ?: return null
        val branchEnd = branch.axis.latLonAt(branch.lengthKm) ?: return null
        if (joinDistance(baseStart, branchStart) > MAX_JOIN_DISTANCE_M ||
            joinDistance(baseEnd, branchEnd) > MAX_JOIN_DISTANCE_M) return null

        fun traversal(owner: SectionProfile, from: Double, to: Double, suffix: String, absKmShift: Double = 0.0): EdgeTraversal {
            val edge = GraphEdge("${alternative.id}:$suffix", owner.id, minOf(from, to), maxOf(from, to),
                "${alternative.id}:$suffix:a", "${alternative.id}:$suffix:b", kotlin.math.abs(to - from))
            return EdgeTraversal(edge, from, to, absKmShift)
        }
        // Стык документного километража на слиянии: док линии пути на выходе из зоны не равен доку
        // базовой оси в этой точке (своя нумерация пути + калибровка базы). Километраж базы после зоны
        // сдвигается на эту разницу — номера продолжаются по пути (756.09 → 756.1, 756.2...), а не
        // прыгают назад на «разницу длин» осей.
        val branchExitAbs = KmMarks.toAbs(branch.kmMarks, branch.lengthKm)
        val baseExitAbs = KmMarks.toAbs(base.kmMarks, end)
        val exitShift = if (branchExitAbs == null || baseExitAbs == null) 0.0 else branchExitAbs - baseExitAbs
        val parts = buildList {
            if (!reversed) {
                if (start > 0) add(traversal(base, 0.0, start, "before"))
                add(traversal(branch, 0.0, branch.lengthKm, "track"))
                if (end < base.lengthKm) add(traversal(base, end, base.lengthKm, "after", exitShift))
            } else {
                if (end < base.lengthKm) add(traversal(base, base.lengthKm, end, "after", exitShift))
                add(traversal(branch, branch.lengthKm, 0.0, "track"))
                if (start > 0) add(traversal(base, start, 0.0, "before"))
            }
        }
        return VirtualSection.compose(parts, mapOf(base.id to base, branch.id to branch), base.name)
    }
}
