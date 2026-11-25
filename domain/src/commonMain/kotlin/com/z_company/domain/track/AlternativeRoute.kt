package com.z_company.domain.track

/** Фрагмент другой оси между точками основной оси; длина осей может различаться. [label] - лейбл пути в инвентаре («1», «2»). */
data class AlternativeRoute(
    val id: String,
    val fromKm: Double,
    val toKm: Double,
    val profile: SectionProfile,
    val label: String = "",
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
        return compose(base, listOf(alternative), reversed)
    }

    /** Continues the selected physical path through all its mapped fragments. */
    fun compose(base: SectionProfile, alternatives: List<AlternativeRoute>, reversed: Boolean): SectionProfile? {
        if (alternatives.isEmpty()) return base
        val owners = mutableMapOf(base.id to base)
        val parts = mutableListOf<EdgeTraversal>()
        var cursor = 0.0

        fun append(owner: SectionProfile, from: Double, to: Double, key: String) {
            if (from >= to) return
            val edge = GraphEdge(key, owner.id, from, to, "$key:a", "$key:b", to - from)
            parts += EdgeTraversal(edge, from, to)
        }

        for (alternative in alternatives.sortedBy { it.fromKm }) {
            if (alternative.fromKm < cursor) return null
            val branch = prepareBranch(base, alternative) ?: return null
            if (owners.put(branch.id, branch) != null) return null
            append(base, cursor, alternative.fromKm, "${alternative.id}:before")
            append(branch, 0.0, branch.lengthKm, "${alternative.id}:track")
            cursor = alternative.toKm
        }
        append(base, cursor, base.lengthKm, "${alternatives.last().id}:after")
        val traversals = if (reversed) parts.asReversed().map {
            EdgeTraversal(it.edge, it.endKm, it.startKm)
        } else parts
        return VirtualSection.compose(traversals, owners, base.name)
    }

    private fun prepareBranch(base: SectionProfile, alternative: AlternativeRoute): SectionProfile? {
        val start = alternative.fromKm
        val end = alternative.toKm
        val branch = alternative.profile
        if (alternative.id.isBlank() || !start.isFinite() || !end.isFinite() ||
            start < 0 || end <= start || end > base.lengthKm || branch.lengthKm <= 0 ||
            branch.id == base.id || base.axis.points.size < 2 || branch.axis.points.size < 2
        ) return null
        // Ответвление без своих постоянных скоростей едет по скоростям основного пути (модель «основной путь +
        // ответвление», как фолбэк предпросмотра в кабинете): интервалы того же лейбла с базовой оси переносятся
        // в зону пропорционально длине между стыками. Оси путей нумерации не разделяют, рельсовый перенос недостоверен.
        val branchWithSpeeds = if (branch.permanentSpeeds.isEmpty() && alternative.label.isNotBlank())
            branch.copy(permanentSpeeds = inheritedZoneSpeeds(base.permanentSpeeds, alternative.label, start, end, branch.lengthKm))
        else branch
        val baseStart = base.axis.latLonAt(start) ?: return null
        val baseEnd = base.axis.latLonAt(end) ?: return null
        val branchStart = branch.axis.latLonAt(0.0) ?: return null
        val branchEnd = branch.axis.latLonAt(branch.lengthKm) ?: return null
        if (joinDistance(baseStart, branchStart) > MAX_JOIN_DISTANCE_M ||
            joinDistance(baseEnd, branchEnd) > MAX_JOIN_DISTANCE_M) return null

        val signalTrack = when (alternative.label.trim()) {
            "1" -> SignalTrack.ODD
            "2" -> SignalTrack.EVEN
            else -> null
        }
        // На отдельной оси могут лежать только уклоны. Светофоры того же пути,
        // размеченные на участке, переносим по физической координате.
        val inheritedSignals = if (signalTrack == null) emptyList() else base.signals.mapNotNull { signal ->
            if (signal.track != signalTrack || signal.km !in start..end) return@mapNotNull null
            val coordinates = base.axis.latLonAt(signal.km) ?: return@mapNotNull null
            val projection = branch.axis.locator.project(coordinates.first, coordinates.second)
                ?.takeIf { it.offsetM <= MAX_JOIN_DISTANCE_M } ?: return@mapNotNull null
            val km = (projection.kmM / 1000.0).coerceIn(0.0, branch.lengthKm)
            if (branch.signals.any { it.track == signal.track && it.label == signal.label &&
                    it.kind == signal.kind && kotlin.math.abs(it.km - km) <= 0.1 }) return@mapNotNull null
            signal.copy(km = km)
        }
        return if (inheritedSignals.isEmpty()) branchWithSpeeds
        else branchWithSpeeds.copy(signals = branch.signals + inheritedSignals)
    }

    /** Скорости пути [label] базовой оси в зоне `[zoneFrom; zoneTo]`, пересчитанные на ось ветки длиной [branchLengthKm]. */
    private fun inheritedZoneSpeeds(
        baseSpeeds: List<PermanentSpeedRange>, label: String, zoneFrom: Double, zoneTo: Double, branchLengthKm: Double,
    ): List<PermanentSpeedRange> =
        baseSpeeds.filter { it.track == label && it.fromKm < zoneTo - 1e-9 && it.toKm > zoneFrom + 1e-9 }.mapNotNull { speed ->
            val from = maxOf(speed.fromKm, zoneFrom)
            val to = minOf(speed.toKm, zoneTo)
            if (to <= from + 1e-9) return@mapNotNull null
            val scale = branchLengthKm / (zoneTo - zoneFrom)
            speed.copy(fromKm = (from - zoneFrom) * scale, toKm = (to - zoneFrom) * scale)
        }.sortedBy { it.fromKm }
}
