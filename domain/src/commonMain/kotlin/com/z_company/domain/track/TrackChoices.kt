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

    /** Один и тот же путь задан для чётных и нечётных поездов. */
    fun directionDefaultId(): String? = defaults[TrainParity.EVEN]?.takeIf { it == defaults[TrainParity.ODD] }

    /** Явный выбор имеет приоритет; при неоднозначности без настройки возвращается null. */
    fun select(parity: TrainParity?, selectedId: String? = null): TrackChoice? {
        val available = available(parity)
        if (selectedId != null) return available.firstOrNull { it.id == selectedId }
        if (available.size == 1) return available.single()
        val defaultId = if (parity == null) directionDefaultId() else defaults[parity]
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

/** Номер основной оси известен, только если разметка покрывает всё расхождение. */
fun SectionProfile.inventoryFor(divergence: SectionTrackDivergence): SectionTrackInventoryRange? =
    trackRanges.firstOrNull { it.fromKm <= divergence.fromKm && it.toKm >= divergence.toKm }

/**
 * Основная ось участвует в выборе под номером физического пути. Её профиль уже есть
 * в участке, поэтому старая отдельная запись с таким же номером не нужна для выбора.
 */
fun SectionProfile.trackChoiceRules(divergence: SectionTrackDivergence, reversed: Boolean): TrackChoiceRules {
    val rules = if (reversed) divergence.reverse else divergence.forward
    val range = inventoryFor(divergence) ?: return rules
    val baseLabel = range.baseTrack ?: return rules
    val baseId = generateSequence("__base") { "_$it" }.first { it !in divergence.tracks }
    val baseChoice = TrackChoice(baseId, baseLabel, TrainParity.entries.toSet())
    val choices = listOf(baseChoice) + rules.choices.filterNot { it.label == baseLabel }
    val inventoryDefaults = if (reversed) range.reverseDefaults else range.forwardDefaults
    val defaults = TrainParity.entries.mapNotNull { parity ->
        val configured = rules.defaults[parity]?.let { id -> rules.choices.firstOrNull { it.id == id } }
        val label = configured?.label ?: inventoryDefaults[if (parity == TrainParity.EVEN) "even" else "odd"]
        choices.firstOrNull { it.label == label && parity in it.allowedParities }?.let { parity to it.id }
    }.toMap()
    return TrackChoiceRules(choices, defaults)
}

/** Ветки, назначенные для всех поездов в этом направлении. */
fun SectionTrackDivergence.directionPreferredRoute(reversed: Boolean): AlternativeRoute? {
    val rules = if (reversed) reverse else forward
    return rules.directionDefaultId()?.let(tracks::get)
}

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
        val rules = section.trackChoiceRules(divergence, reversed)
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
