package com.z_company.domain.brake

import com.z_company.domain.util.toFiniteDoubleOrNull
import kotlin.math.abs

/** Последнее сохранённое состояние состава для шапки и следующего изменения. */
object TurnaroundCompositionHistory {
    private const val EPS = 1e-9

    data class Saved(
        val input: BrakeCertificateInput?,
        val rowsMode: Boolean,
        val result: BrakeCertificateResult?,
        val entry: TurnaroundEntry,
    )

    fun resolve(front: BrakeCertificateInput, rowsMode: Boolean, entries: List<TurnaroundEntry>): Saved? {
        var saved: Saved? = null
        for (entry in entries) {
            if (!entry.compositionChanged) continue
            // Старые отметки считались от лицевой. Отдельные записи считают изменения от предыдущего состава.
            val previous = if (entry.isBrakeChangeNote) saved else null
            saved = snapshot(front, previous, rowsMode, entry)
        }
        return saved
    }

    private fun snapshot(
        front: BrakeCertificateInput,
        previous: Saved?,
        rowsMode: Boolean,
        entry: TurnaroundEntry,
    ): Saved {
        val unavailable = Saved(null, false, null, entry)
        val weight = entry.newWeight.toFiniteDoubleOrNull()?.takeIf { it > 0.0 } ?: return unavailable
        val axles = entry.newAxles.trim().toIntOrNull()?.takeIf { it > 0 } ?: return unavailable
        val actual = entry.newActual.toFiniteDoubleOrNull()?.takeIf { it >= 0.0 } ?: return unavailable
        val loco = front.loco
        if (axles > Int.MAX_VALUE - (loco?.axles ?: 0)) return unavailable
        val wagonActual = actual - (loco?.let { it.pressurePerAxle * it.axles } ?: 0.0)
        if (wagonActual < -EPS) return unavailable
        val before = if (previous == null) front else previous.input
        val detailed = if (previous == null) rowsMode else previous.rowsMode
        val rows = if (detailed && before != null) adjustRows(before.rows, entry, axles, wagonActual) else null
        val effectiveRows = rows ?: averagedRows(before?.rows.orEmpty(), entry, axles, wagonActual) ?: return unavailable
        val input = front.copy(
            category = BrakeNorms.categoryForAxles(front.category, axles),
            compositionWeight = weight,
            rows = effectiveRows,
            declaredAxles = if (rows != null) axles else null,
            enteredAxles = axles,
            actualManualAxles = null,
            // Доля композиционных колодок с лицевой могла измениться после прицепки или отцепки.
            compositeShare = CompositeShare.NONE,
        )
        return Saved(input, rows != null, BrakeCertificateCalculator.calculateWithActualPressure(input, actual), entry)
    }

    private fun adjustRows(
        before: List<AxleRow>,
        entry: TurnaroundEntry,
        axles: Int,
        actual: Double,
    ): List<AxleRow>? {
        val changes = entry.changes
        if (before.isEmpty() || changes.isEmpty() || changes.any { !it.isValid }) return null
        val counts = before.groupingBy { it.pressurePerAxle }.fold(0L) { total, row -> total + row.axles }.toMutableMap()
        for (change in changes) {
            val pressure = checkNotNull(change.pressure)
            val count = checkNotNull(change.axles)
            counts[pressure] = counts.getOrElse(pressure) { 0L } + if (change.attached) count else -count
            // Отключённые оси остаются в составе с нулевым вкладом в нажатие.
            if (entry.isBrakeCutout) counts[0.0] = counts.getOrElse(0.0) { 0L } + count
        }
        if (counts.values.any { it < 0 } || counts.values.sum() != axles.toLong()) return null
        val rows = counts.entries.filter { it.value > 0 }.map { AxleRow(it.key, it.value.toInt()) }
        return rows.takeIf { abs(it.sumOf { row -> row.pressurePerAxle * row.axles } - actual) <= EPS }
    }

    private fun averagedRows(before: List<AxleRow>, entry: TurnaroundEntry, axles: Int, actual: Double): List<AxleRow>? {
        if (actual <= EPS) return listOf(AxleRow(0.0, axles))
        val previouslyDisabled = before.filter { it.pressurePerAxle == 0.0 }.sumOf { it.axles.toLong() }
        val disabledChange = if (entry.isBrakeCutout) {
            entry.changes.sumOf { it.axles?.toLong() ?: 0L }
        } else {
            -entry.changes.filter { !it.attached && it.pressure == 0.0 }.sumOf { it.axles?.toLong() ?: 0L }
        }
        val disabled = (previouslyDisabled + disabledChange).coerceAtLeast(0)
        if (disabled >= axles) return null
        val active = axles - disabled.toInt()
        return buildList {
            add(AxleRow(actual / active, active))
            if (disabled > 0) add(AxleRow(0.0, disabled.toInt()))
        }
    }
}
