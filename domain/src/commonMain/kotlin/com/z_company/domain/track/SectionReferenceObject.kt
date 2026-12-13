package com.z_company.domain.track

/** Справочная точка на оси профиля. Не участвует в предупреждениях и расчетах. */
data class SectionReferenceObject(
    val km: Double,
    val kind: SectionReferenceKind,
    val label: String? = null,
    val direction: SectionReferenceDirection = SectionReferenceDirection.BOTH,
    val trackLabel: String? = null,
) {
    /** Stems never attach to a synthetic height in a no-data zone or unsurveyed gap. */
    fun hasSurveyedGrade(elements: List<ProfileElement>, axisDirection: Int): Boolean {
        if (axisDirection == 0) return false
        return elements.singleOrNull { element ->
            if (axisDirection > 0) km >= element.startKm && km < element.endKm
            else km > element.startKm && km <= element.endKm
        }?.let { !it.noData } ?: false
    }

    fun isVisibleOn(section: SectionProfile, axisDirection: Int, manualTrack: String?): Boolean {
        if (!direction.showsIn(axisDirection)) return false
        val required = trackLabel ?: return true
        // At an unresolved branch the base axis does not prove which geometry is selected.
        if (section.trackDivergences.any { km >= it.fromKm && km <= it.toKm }) return false
        val inventory = section.trackRanges.singleOrNull {
            km >= it.fromKm && (km < it.toKm || km == it.toKm && km == section.lengthKm)
        } ?: return false
        // A manually selected track must exist in the marker's own inventory. An
        // untouched default/parity or a label on another segment proves nothing.
        val known = inventory.labels.singleOrNull() ?: manualTrack
        return required == known && required in inventory.labels
    }
}

enum class SectionReferenceKind(val title: String) {
    KTSM("КТСМ"),
    NEUTRAL_SECTION("Нейтр. вставка"),
}

enum class SectionReferenceDirection {
    FORWARD, REVERSE, BOTH;

    fun showsIn(axisDirection: Int): Boolean = when (this) {
        FORWARD -> axisDirection > 0
        REVERSE -> axisDirection < 0
        BOTH -> true
    }

    fun reversed(): SectionReferenceDirection = when (this) {
        FORWARD -> REVERSE
        REVERSE -> FORWARD
        BOTH -> BOTH
    }
}
