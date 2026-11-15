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
    fun compose(base: SectionProfile, alternative: AlternativeRoute, reversed: Boolean): SectionProfile? {
        val start = alternative.fromKm
        val end = alternative.toKm
        val branch = alternative.profile
        if (alternative.id.isBlank() || !start.isFinite() || !end.isFinite() ||
            start < 0 || end <= start || end > base.lengthKm || branch.lengthKm <= 0 ||
            branch.id == base.id || base.axis.points.size < 2 || branch.axis.points.size < 2
        ) return null

        fun traversal(owner: SectionProfile, from: Double, to: Double, suffix: String): EdgeTraversal {
            val edge = GraphEdge("${alternative.id}:$suffix", owner.id, minOf(from, to), maxOf(from, to),
                "${alternative.id}:$suffix:a", "${alternative.id}:$suffix:b", kotlin.math.abs(to - from))
            return EdgeTraversal(edge, from, to)
        }
        val parts = buildList {
            if (!reversed) {
                if (start > 0) add(traversal(base, 0.0, start, "before"))
                add(traversal(branch, 0.0, branch.lengthKm, "track"))
                if (end < base.lengthKm) add(traversal(base, end, base.lengthKm, "after"))
            } else {
                if (end < base.lengthKm) add(traversal(base, base.lengthKm, end, "after"))
                add(traversal(branch, branch.lengthKm, 0.0, "track"))
                if (start > 0) add(traversal(base, start, 0.0, "before"))
            }
        }
        return VirtualSection.compose(parts, mapOf(base.id to base, branch.id to branch), base.name)
    }
}
