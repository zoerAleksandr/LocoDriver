package com.z_company.domain.track

/** Чётность поезда задаётся независимо от номера пути и направления оси. */
enum class TrainParity { EVEN, ODD }

/** Доступный проход развилки. Обозначение пути может быть любым. */
data class TrackChoice(
    val id: String,
    val label: String,
    val allowedParities: Set<TrainParity>,
)

/** Правила относятся к конкретной развилке; отсутствие правила означает отсутствие выбора по умолчанию. */
data class TrackChoiceRules(
    val choices: List<TrackChoice>,
    val defaults: Map<TrainParity, String> = emptyMap(),
) {
    init {
        require(choices.all { it.id.isNotBlank() && it.label.isNotBlank() && it.allowedParities.isNotEmpty() })
        require(choices.map { it.id }.distinct().size == choices.size)
        require(defaults.all { (parity, id) -> choices.any { it.id == id && parity in it.allowedParities } })
    }

    fun available(parity: TrainParity?): List<TrackChoice> = choices.filter { parity == null || parity in it.allowedParities }

    /** Явный выбор имеет приоритет; при неоднозначности без настройки возвращается null. */
    fun select(parity: TrainParity?, selectedId: String? = null): TrackChoice? {
        val available = available(parity)
        if (selectedId != null) return available.firstOrNull { it.id == selectedId }
        if (available.size == 1) return available.single()
        val defaultId = parity?.let { defaults[it] }
        return available.firstOrNull { it.id == defaultId }
    }
}

/** Граница расхождения на основной оси; позиция задаётся в километрах этой оси. */
data class TrackJunction(
    val id: String,
    val axisKm: Double,
    val forwardRules: TrackChoiceRules,
    val reverseRules: TrackChoiceRules,
) {
    init {
        require(id.isNotBlank() && axisKm.isFinite() && axisKm >= 0.0)
    }
}

data class AheadTrackJunction(val junction: TrackJunction, val distanceKm: Double, val rules: TrackChoiceRules)

/** Ближайшая заранее размеченная граница по ходу движения, включая точку текущего положения. */
fun nextTrackJunction(
    junctions: List<TrackJunction>,
    positionKm: Double,
    reversed: Boolean,
): AheadTrackJunction? {
    if (!positionKm.isFinite()) return null
    return junctions.mapNotNull { junction ->
        val distance = if (reversed) positionKm - junction.axisKm else junction.axisKm - positionKm
        if (distance < 0.0) null else AheadTrackJunction(
            junction,
            distance,
            if (reversed) junction.reverseRules else junction.forwardRules,
        )
    }.minByOrNull { it.distanceKm }
}

/** Ближайшее расхождение на текущей оси и доступные при подходе пути. */
data class UpcomingTrackChoice(
    val divergence: SectionTrackDivergence,
    val distanceKm: Double,
    val choices: List<TrackChoice>,
    val selected: TrackChoice?,
)

fun upcomingTrackChoice(
    section: SectionProfile,
    positionKm: Double,
    reversed: Boolean,
    parity: TrainParity?,
    manualSelections: Map<String, String> = emptyMap(),
): UpcomingTrackChoice? {
    if (!positionKm.isFinite()) return null
    return section.trackDivergences.mapNotNull { divergence ->
        val distance = if (reversed) positionKm - divergence.toKm else divergence.fromKm - positionKm
        if (distance < 0) return@mapNotNull null
        val rules = if (reversed) divergence.reverse else divergence.forward
        val choices = rules.available(parity)
        UpcomingTrackChoice(divergence, distance, choices, rules.select(parity, manualSelections[divergence.id]))
    }.minByOrNull { it.distanceKm }
}

/** Выбор сохраняется при движении по выбранной оси до подтверждённого выхода из расхождения. */
data class ActiveTrackChoice(
    val sectionId: String,
    val divergenceId: String,
    val trackId: String,
    val reversed: Boolean,
    val trainId: String? = null,
    val trainNumber: String? = null,
)

/**
 * Признак выхода требует хорошей привязки к основной оси за границей расхождения.
 * Отсутствие или неточность GPS не снимает выбранный путь.
 */
fun hasExitedTrackDivergence(
    active: ActiveTrackChoice,
    section: SectionProfile,
    basePositionKm: Double?,
    baseOffsetM: Double?,
    fixAccuracyM: Double?,
): Boolean {
    if (active.sectionId != section.id) return false
    val divergence = section.trackDivergences.firstOrNull { it.id == active.divergenceId } ?: return false
    val position = basePositionKm?.takeIf { it.isFinite() } ?: return false
    val offset = baseOffsetM?.takeIf { it.isFinite() && it >= 0 } ?: return false
    val accuracy = fixAccuracyM?.takeIf { it.isFinite() && it >= 0 } ?: return false
    if (offset > 30.0 || accuracy > 25.0) return false
    return if (active.reversed) position < divergence.fromKm - 0.1 else position > divergence.toKm + 0.1
}
