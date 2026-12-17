package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop
import kotlin.math.hypot

/*
 * Частичный профиль плеча: весь путь по графу стыков не нашёлся, но части линии плеча лежат на осях участков
 * справочника. Профиль собирается на ВСЮ длину плеча: покрытые части - ось и элементы участков-владельцев,
 * непокрытые - «серые зоны» (прямая между станциями, без элементов профиля). Чистая логика KMP.
 */

/** Виртуальный профиль плеча с серыми зонами: покрытое - из [owners], порядок - по ходу плеча. */
object PartialLegProfile {

    /**
     * Профиль плеча на всю длину (первая → последняя станция плеча): покрытые цепочки станций склеиваются в порядке
     * следования (не пересекаясь - жадно от самой длинной), промежутки между ними и по краям - серые зоны.
     * null - ни одной покрытой цепочки (меньше двух станций плеча подряд нигде на осях владельцев).
     */
    fun compose(leg: TrainLeg, owners: List<SectionProfile>, name: String = "Плечо: ${leg.from} — ${leg.to}"): SectionProfile? {
        if (leg.stops.size < 2) return null
        val runs = owners.flatMap { LegSection.coverageRuns(it, leg) }
            .sortedByDescending { it.stops }
        val taken = BooleanArray(leg.stops.size)
        val chosen = ArrayList<LegSection.LegCoverage>()
        for (r in runs) {
            var free = true
            for (i in r.firstStop..r.lastStop) if (taken[i]) { free = false; break }
            if (!free) continue
            for (i in r.firstStop..r.lastStop) taken[i] = true
            chosen += r
        }
        if (chosen.isEmpty()) return null
        chosen.sortBy { it.firstStop }

        val byId = HashMap<String, SectionProfile>()
        val traversals = ArrayList<EdgeTraversal>()
        val ownersById = owners.associateBy { it.id }
        var nextGap = 0
        fun grayGap(untilStop: Int) {
            if (untilStop <= nextGap) return
            val a = leg.stops[nextGap]
            val b = leg.stops[untilStop]
            val len = distanceKm(a, b)
            if (len <= 1e-6) { nextGap = untilStop; return }
            val id = "gray:$nextGap:$untilStop"
            byId[id] = SectionProfile(
                id = id, name = name, fromStation = a.name, toStation = b.name, lengthKm = len, axisHash = id,
                axis = SectionAxis(id, id, listOf(AxisPoint(0.0, a.latitude, a.longitude), AxisPoint(len, b.latitude, b.longitude))),
                // Серая зона - родной механизм профиля: элемент noData (высота не меняется, данных нет).
                elements = listOf(ProfileElement(0.0, len, noData = true)), kmMarks = emptyList(), stations = emptyList(),
            )
            traversals += EdgeTraversal(GraphEdge(id, id, 0.0, len, "a", "b", len), 0.0, len)
            nextGap = untilStop
        }

        for (r in chosen) {
            grayGap(r.firstStop)
            val owner = ownersById[r.sectionId] ?: continue
            byId[owner.id] = owner
            traversals += EdgeTraversal(
                GraphEdge("partial:${owner.id}:${r.firstStop}", owner.id, 0.0, owner.lengthKm, "a", "b", owner.lengthKm),
                r.fromKm, r.toKm,
            )
            nextGap = r.lastStop
        }
        grayGap(leg.stops.lastIndex)

        // Развилка на границе куска ломает сборку целиком - тогда хотя бы самая длинная покрытая часть.
        return VirtualSection.compose(traversals, byId, name = name)
            ?: chosen.sortedByDescending { it.stops }.firstOrNull()?.let { longest ->
                val owner = ownersById[longest.sectionId] ?: return null
                VirtualSection.compose(
                    listOf(EdgeTraversal(GraphEdge("partial:${owner.id}", owner.id, 0.0, owner.lengthKm, "a", "b", owner.lengthKm), longest.fromKm, longest.toKm)),
                    mapOf(owner.id to owner), name = name,
                )
            }
    }

    private fun distanceKm(a: TrainMapStop, b: TrainMapStop): Double {
        val dy = (b.latitude - a.latitude) * FlatMetric.M_PER_DEG_LAT
        val dx = (b.longitude - a.longitude) * FlatMetric.kx((a.latitude + b.latitude) / 2.0)
        return hypot(dx, dy) / 1000.0
    }
}
