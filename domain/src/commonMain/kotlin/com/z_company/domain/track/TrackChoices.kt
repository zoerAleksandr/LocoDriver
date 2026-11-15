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

    fun available(parity: TrainParity): List<TrackChoice> = choices.filter { parity in it.allowedParities }

    /** Явный выбор имеет приоритет; при неоднозначности без настройки возвращается null. */
    fun select(parity: TrainParity, selectedId: String? = null): TrackChoice? {
        val available = available(parity)
        if (selectedId != null) return available.firstOrNull { it.id == selectedId }
        if (available.size == 1) return available.single()
        return available.firstOrNull { it.id == defaults[parity] }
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
