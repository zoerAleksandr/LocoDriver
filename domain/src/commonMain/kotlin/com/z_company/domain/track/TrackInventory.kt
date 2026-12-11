package com.z_company.domain.track

/** Physical presence does not imply that the track's geometry or profile is available. */
data class TrackInventoryChoice(val labels: List<String>, val selected: String?, val hasBaseProfile: Boolean)

/** An explicitly shared profile may be used without claiming that the other track's axis is known. */
fun TrackInventoryChoice.profileAvailable(insideMatchingAlternative: Boolean): Boolean =
    selected != null && (hasBaseProfile || insideMatchingAlternative)

fun resolveTrackInventory(
    range: SectionTrackInventoryRange,
    reversed: Boolean,
    parity: TrainParity?,
    selected: String? = null,
    directionKnown: Boolean = false,
): TrackInventoryChoice {
    val defaults = if (reversed) range.reverseDefaults else range.forwardDefaults
    val key = when (parity) { TrainParity.EVEN -> "even"; TrainParity.ODD -> "odd"; null -> null }
    val selectedLabel = when {
        range.labels.size == 1 -> range.labels.single()
        selected != null -> selected.takeIf { it in range.labels }
        // Направление/чётность не определены (нет плеча, позиция неизвестна) - показываем базовый путь
        // основной оси: у него полные данные, экран не остаётся пустым. Ручной выбор перекрывает это.
        else -> key?.let(defaults::get)?.takeIf { it in range.labels }
            ?: defaults.values.distinct().singleOrNull()?.takeIf { directionKnown && it in range.labels }
            ?: range.baseTrack?.takeIf { it in range.labels }
    }
    return TrackInventoryChoice(range.labels, selectedLabel, selectedLabel != null && (range.sharedProfile || selectedLabel == range.baseTrack))
}

// Backport into the older iOS integration branch; on Android the same enum lives in TrackChoices.kt.
enum class TrainParity { EVEN, ODD }
