package com.z_company.domain.brake

import com.z_company.domain.util.toFiniteDoubleOrNull
import kotlin.math.abs

/** Отключение тормозов вагонов по данным лицевой стороны ВУ-45. */
object TurnaroundBrakeCutout {
    private const val EPS = 1e-9

    sealed interface Result {
        data class Calculated(val remainingBrakedAxles: Int, val brakes: BrakeCertificateResult) : Result
        data class Invalid(val message: String) : Result
    }

    fun record(entry: TurnaroundEntry, base: BrakeCertificateInput, disabled: List<AxleRowData>, result: Result.Calculated): TurnaroundEntry {
        fun text(value: Double) = value.toString().removeSuffix(".0").replace('.', ',')
        return entry.copy(
            newWeight = text(base.compositionWeight),
            newAxles = (result.brakes.totalAxles - (base.loco?.axles ?: 0)).toString(),
            newRequired = text(result.brakes.requiredPressure),
            newActual = text(result.brakes.actualPressure),
            changes = disabled.mapIndexed { index, row ->
                WagonChange(id = "${entry.id}-$index", pressureText = row.pressure, axlesText = row.axles)
            },
        )
    }

    fun calculate(base: BrakeCertificateInput?, disabled: List<AxleRowData>, rowsMode: Boolean): Result {
        if (base == null || !base.compositionWeight.isFinite() || base.compositionWeight <= 0.0 || base.rows.isEmpty()) {
            return Result.Invalid("Укажите вес, число осей и нажатие на лицевой стороне справки.")
        }
        val wagonAxles = base.rows.sumOf { it.axles.toLong() }
        if (wagonAxles !in 1..(Int.MAX_VALUE - (base.loco?.axles ?: 0)).toLong() ||
            (base.declaredAxles != null && base.declaredAxles.toLong() != wagonAxles)
        ) {
            return Result.Invalid("Сверьте число осей в таблице нажатий с общим числом осей состава.")
        }
        val activeAxles = base.rows.filter { it.pressurePerAxle > 0.0 }.sumOf { it.axles.toLong() }
        if (activeAxles == 0L) return Result.Invalid("В составе уже нет осей с действующими тормозами.")
        if (disabled.isEmpty()) return Result.Invalid("Добавьте оси с отключёнными тормозами.")
        val cutoutRows = disabled.mapIndexed { index, row ->
            val pressure = row.pressure.toFiniteDoubleOrNull()
            val axles = row.axles.trim().toIntOrNull()
            if (pressure == null || pressure <= 0.0 || axles == null || axles <= 0) {
                return Result.Invalid("Строка ${index + 1}. Укажите число осей и нажатие больше нуля.")
            }
            AxleRow(pressure, axles)
        }
        val disabledAxles = cutoutRows.sumOf { it.axles.toLong() }
        if (disabledAxles > activeAxles) {
            return Result.Invalid("Отключённых осей больше, чем осей с действующими тормозами.")
        }
        // При среднем нажатии распределение осей по отдельным значениям неизвестно.
        if (rowsMode) {
            val available = base.rows.groupingBy { it.pressurePerAxle }.fold(0L) { total, row -> total + row.axles }
            val requested = cutoutRows.groupingBy { it.pressurePerAxle }.fold(0L) { total, row -> total + row.axles }
            for ((pressure, axles) in requested) {
                val count = available[pressure] ?: 0L
                if (axles > count) {
                    val label = pressure.toString().removeSuffix(".0").replace('.', ',')
                    return Result.Invalid("В исходном составе осей по $label тс/ось · $count. Введено · $axles.")
                }
            }
        }
        val remainingAxles = (activeAxles - disabledAxles).toInt()
        val wagonPressure = base.rows.sumOf { it.pressurePerAxle * it.axles }
        val remainingPressure = wagonPressure - cutoutRows.sumOf { it.pressurePerAxle * it.axles }
        if (!remainingPressure.isFinite() || remainingPressure < -EPS ||
            (remainingAxles == 0 && abs(remainingPressure) > EPS) ||
            (remainingAxles > 0 && remainingPressure <= EPS)
        ) {
            return Result.Invalid("Суммарное нажатие отключённых осей не согласуется с исходным нажатием.")
        }
        val wagonActual = if (remainingAxles == 0) 0.0 else remainingPressure.coerceAtLeast(0.0)
        val actual = wagonActual + (base.loco?.let { it.pressurePerAxle * it.axles } ?: 0.0)
        // Исключение для композиционных колодок требует включённых автотормозов всех вагонов (п. 4.3ж прил. 2).
        val brakes = BrakeCertificateCalculator.calculateWithActualPressure(base.copy(compositeShare = CompositeShare.NONE), actual)
        return Result.Calculated(remainingAxles, brakes)
    }
}
