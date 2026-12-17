package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KmGridTicksCalibrationTest {
    @Test
    fun nextMarkNeverChangesPicketLength() {
        for (dir in listOf(1, -1)) {
            for (strict in listOf(false, true)) {
                val marks = listOf(KmMark(0.0, 500.0, dir, strict = strict), KmMark(3.0, 500.0 + dir * 2.7, dir))
                val ticks = KmGrid.ticks(marks, 0.0, 3.0)
                assertEquals(31, ticks.size)
                ticks.forEachIndexed { index, tick ->
                    assertEquals(index / 10.0, tick.axisKm, 1e-9)
                    assertEquals(tick.absKm, KmMarks.toAbs(marks, tick.axisKm)!!, 1e-9)
                }
                assertEquals(500.0 + dir * 2.9, ticks[29].absKm, 1e-9)
                assertEquals(500.0 + dir * 2.7, ticks.last().absKm, 1e-9)
                val candidates = KmMarks.candidates(marks, 500.0 + dir * 2.8)
                assertEquals(2, candidates.size)
                assertEquals(2.8, candidates.first(), 1e-9)
                assertEquals(3.1, candidates.last(), 1e-9)
            }
        }
    }

    @Test
    fun cellsAtFractionalJointNeverStretch() {
        val marks = listOf(KmMark(0.0, 500.0), KmMark(3.0, 503.05))
        val cells = KmGrid.cells(marks, 0.01, 4.0)
        assertEquals((1..10).toList(), cells.take(10).map { it.picket })
        assertTrue(cells.any { it.fromAxisKm > 3.0 })
        cells.forEach { assertEquals(0.1, it.toAxisKm - it.fromAxisKm, 1e-9) }
    }
}
