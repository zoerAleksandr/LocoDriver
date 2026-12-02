package com.z_company.domain.brake

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TurnaroundBrakeCutoutTest {
    private val loaded = BrakeCertificateInput(
        category = checkNotNull(BrakeNorms.category("FREIGHT_LOADED")),
        compositionWeight = 3000.0,
        rows = listOf(AxleRow(5.0, 200)),
    )

    @Test
    fun subtractsPressureOfEachGroupAndUsesOriginalWeightForSpeed() {
        val face = loaded.copy(
            rows = listOf(AxleRow(7.5, 80), AxleRow(5.0, 120)),
            declaredAxles = 200,
            compositeShare = CompositeShare.P100,
        )
        val result = assertIs<TurnaroundBrakeCutout.Result.Calculated>(
            TurnaroundBrakeCutout.calculate(face, listOf(AxleRowData("7,5", "20"), AxleRowData("5", "24")), rowsMode = true)
        )

        assertEquals(156, result.remainingBrakedAxles)
        assertEquals(200, result.brakes.totalAxles)
        assertEquals(3000.0, result.brakes.totalWeight)
        assertEquals(990.0, result.brakes.requiredPressure)
        assertEquals(930.0, result.brakes.actualPressure)
        val speed = assertIs<SpeedLimit.Allowed>(result.brakes.speed)
        assertEquals(75, speed.kmh)
        assertTrue(speed.conditional)
    }

    @Test
    fun cutoutDoesNotChangeTheCategoryOfAnEmptyTrain() {
        val face = loaded.copy(
            category = checkNotNull(BrakeNorms.category("EMPTY_350_400")),
            rows = listOf(AxleRow(4.0, 360)),
        )
        val result = assertIs<TurnaroundBrakeCutout.Result.Calculated>(
            TurnaroundBrakeCutout.calculate(face, listOf(AxleRowData("4", "20")), rowsMode = true)
        )

        assertEquals(340, result.remainingBrakedAxles)
        assertEquals(360, result.brakes.totalAxles)
        assertEquals(1320.0, result.brakes.requiredPressure)
        assertEquals(90, assertIs<SpeedLimit.Allowed>(result.brakes.speed).kmh)
    }

    @Test
    fun acceptsKnownCutoutPressureWhenFaceUsesAnAverage() {
        val result = assertIs<TurnaroundBrakeCutout.Result.Calculated>(
            TurnaroundBrakeCutout.calculate(loaded, listOf(AxleRowData("7", "4")), rowsMode = false)
        )

        assertEquals(972.0, result.brakes.actualPressure)
        assertEquals(75, assertIs<SpeedLimit.Allowed>(result.brakes.speed).kmh)
    }

    @Test
    fun reportsNoTableSpeedWhenAllWagonBrakesAreCutOut() {
        val result = assertIs<TurnaroundBrakeCutout.Result.Calculated>(
            TurnaroundBrakeCutout.calculate(loaded, listOf(AxleRowData("5", "200")), rowsMode = true)
        )

        assertEquals(0, result.remainingBrakedAxles)
        assertEquals(0.0, result.brakes.actualPressure)
        assertEquals(SpeedLimit.Kind.BELOW_MIN, assertIs<SpeedLimit.NotDetermined>(result.brakes.speed).kind)
    }

    @Test
    fun rejectsIncompleteAndConflictingInputs() {
        val mixed = loaded.copy(rows = listOf(AxleRow(7.0, 40), AxleRow(5.0, 160)))
        assertIs<TurnaroundBrakeCutout.Result.Invalid>(
            TurnaroundBrakeCutout.calculate(mixed, listOf(AxleRowData("7", "25"), AxleRowData("7", "20")), rowsMode = true)
        )
        assertIs<TurnaroundBrakeCutout.Result.Invalid>(
            TurnaroundBrakeCutout.calculate(loaded, listOf(AxleRowData("7", "4")), rowsMode = true)
        )
        assertIs<TurnaroundBrakeCutout.Result.Invalid>(
            TurnaroundBrakeCutout.calculate(loaded, listOf(AxleRowData("5", "4"), AxleRowData("7")), rowsMode = true)
        )
        assertIs<TurnaroundBrakeCutout.Result.Invalid>(
            TurnaroundBrakeCutout.calculate(loaded.copy(declaredAxles = 210), listOf(AxleRowData("5", "4")), rowsMode = true)
        )
        assertIs<TurnaroundBrakeCutout.Result.Invalid>(
            TurnaroundBrakeCutout.calculate(loaded, listOf(AxleRowData("6", "201")), rowsMode = false)
        )
        assertIs<TurnaroundBrakeCutout.Result.Invalid>(
            TurnaroundBrakeCutout.calculate(loaded, listOf(AxleRowData("10", "101")), rowsMode = false)
        )
    }
}
