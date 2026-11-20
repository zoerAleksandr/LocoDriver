package com.z_company.domain.track

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Пикетная линейка на калиброванных отметках (уточнение ±0.5 км между якорями, |Δ−dir·span| < 0.5):
 * тики обязаны идти по интерполированной шкале, как toAbs. Регресс «вставок»: раньше тики считались
 * по dir — на стыках калиброванных якорей появлялись сдвинутые дубли тиков, и км не начинался с пк 1
 * / не кончался пк 10 (участок Сергач—Юдино, справочная нумерация 0.9–1.05).
 */
class KmGridTicksCalibrationTest {

    private val marks = listOf(
        KmMark(km = 0.0, kmAbs = 500.0),
        // калиброванный сегмент: 3.0 км оси на 2.7 км документа (Δ−span = 0.3 < 0.5 → интерполяция)
        KmMark(km = 3.0, kmAbs = 502.7),
        // второй калиброванный сегмент с другим масштабом (стык на дробном kmAbs — как в реальных данных)
        KmMark(km = 6.5, kmAbs = 505.85),
    )

    @Test
    fun ticksEvenAndMonotonicInsideCalibratedSegment() {
        val t = KmGrid.ticks(marks, 0.0, 6.5)
        // 6.5 оси × 0.9 = 5.85 км документа = 58 пк-интервалов
        assertTrue(t.size >= 58, "ожидалась сплошная линейка, тиков ${t.size}")
        // внутри сегмента шаг ровно 0.09 оси (0.1 км документа / rate 0.9)
        t.zipWithNext().forEach { (a, b) ->
            val step = b.axisKm - a.axisKm
            assertTrue(step > 0.02 && step < 0.25, "шаг тика $step между ${a.absKm} и ${b.absKm}")
        }
    }

    @Test
    fun noShiftedDuplicateTicksAtAnchorSeams() {
        val t = KmGrid.ticks(marks, 0.0, 6.5)
        t.zipWithNext().forEach { (a, b) ->
            assertTrue(
                abs(a.absKm - b.absKm) > 0.05 || abs(a.axisKm - b.axisKm) < 0.005,
                "дублирующийся тик ${a.absKm} на осях ${a.axisKm} и ${b.axisKm}"
            )
        }
    }

    @Test
    fun cellsCountFromPicketOneToTen() {
        val c = KmGrid.cells(marks, 0.05, 6.45)
        assertTrue(c.isNotEmpty())
        c.zipWithNext().forEach { (a, b) ->
            if (a.km == b.km) {
                assertEquals(a.picket + 1, b.picket, "пк должен идти подряд: $a → $b")
            } else {
                assertTrue(a.picket == 10 || a.picket == 1, "км ${a.km} кончается не на 10-м пк: $a")
                assertTrue(b.picket == 1, "км ${b.km} начинается не с 1-го пк: $b")
            }
        }
    }
}
