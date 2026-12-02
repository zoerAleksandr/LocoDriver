package com.z_company.domain.brake

import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnaroundCompositionHistoryTest {
    private val front = BrakeCertificateInput(
        category = checkNotNull(BrakeNorms.category("FREIGHT_LOADED")),
        compositionWeight = 3000.0,
        rows = listOf(AxleRow(5.0, 200)),
        declaredAxles = 200,
        compositeShare = CompositeShare.P100,
    )
    private val detachment = TurnaroundEntry(
        id = TurnaroundEntry.COMPOSITION_NOTE_PREFIX + "1",
        newWeight = "2800",
        newAxles = "180",
        newRequired = "924",
        newActual = "900",
        changes = listOf(WagonChange("row1", pressureText = "5", axlesText = "20")),
    )

    @Test
    fun newestSavedCompositionSuppliesItsOwnSpeed() {
        val saved = assertNotNull(TurnaroundCompositionHistory.resolve(front, true, listOf(detachment)))
        val result = assertNotNull(saved.result)
        assertEquals(2800.0, result.totalWeight)
        assertEquals(900.0, result.actualPressure)
        assertEquals(180, result.totalAxles)
        assertEquals(75, assertIs<SpeedLimit.Allowed>(result.speed).kmh)
        assertTrue(saved.rowsMode)

        val attachment = detachment.copy(
            id = TurnaroundEntry.COMPOSITION_NOTE_PREFIX + "2",
            newWeight = "2900",
            newAxles = "190",
            newRequired = "957",
            newActual = "970",
            changes = listOf(WagonChange("row2", attached = true, pressureText = "7", axlesText = "10")),
        )
        val latest = assertNotNull(TurnaroundCompositionHistory.resolve(front, true, listOf(detachment, attachment, TurnaroundEntry("density"))))
        assertEquals(listOf(AxleRow(5.0, 180), AxleRow(7.0, 10)), latest.input?.rows)
        assertEquals(80, assertIs<SpeedLimit.Allowed>(latest.result?.speed).kmh)
        val cutout = assertIs<TurnaroundBrakeCutout.Result.Calculated>(
            TurnaroundBrakeCutout.calculate(latest.input, listOf(AxleRowData("7", "4")), latest.rowsMode)
        )
        assertEquals(942.0, cutout.brakes.actualPressure)
        assertEquals(2900.0, cutout.brakes.totalWeight)
    }

    @Test
    fun incompleteLegacyRecordSuppressesObsoleteSpeed() {
        val legacy = detachment.copy(id = "m-old", newActual = "")
        val latest = assertNotNull(TurnaroundCompositionHistory.resolve(front, true, listOf(detachment, legacy)))
        assertNull(latest.result)
        assertNull(latest.input)
        assertNull(TurnaroundCompositionHistory.resolve(front, true, listOf(TurnaroundEntry("density"))))
    }

    @Test
    fun blankSpeedUsesTheLatestOperationOnlyWhenItDefinesASpeed() {
        val face = BrakeCertificateData(weight = "3000", totalAxles = "200", avgPressure = "5")
        val saved = face.copy(turnaround = listOf(detachment))
        assertEquals(80, BrakeCertificateEngine.blankSpeedKmh(face))
        assertEquals(75, BrakeCertificateEngine.blankSpeedKmh(saved))
        assertNull(BrakeCertificateEngine.blankSpeedKmh(face.copy(avgPressure = "")))
        assertNull(BrakeCertificateEngine.blankSpeedKmh(saved.copy(turnaround = listOf(
            detachment, detachment.copy(id = TurnaroundEntry.COMPOSITION_NOTE_PREFIX + "2", newActual = "0")
        ))))
    }

    @Test
    fun manualActualPressureIsPreservedWithoutInventingAnAxleBreakdown() {
        val legacy = detachment.copy(id = "m-old", newActual = "835,5")
        val saved = assertNotNull(TurnaroundCompositionHistory.resolve(front, true, listOf(legacy)))
        assertEquals(835.5, saved.result?.actualPressure)
        assertFalse(saved.rowsMode)
        assertEquals(180, saved.input?.rows?.single()?.axles)
    }

    @Test
    fun standaloneChangeReusesStoredFieldsAndNeverReceivesDensity() {
        val encoded = Json.encodeToString(detachment)
        assertFalse("isCompositionNote" in encoded)
        val restored = Json.decodeFromString<TurnaroundEntry>(encoded)
        assertEquals(detachment, restored)
        assertTrue(restored.isCompositionNote)
        assertEquals(TurnaroundPick.CreateNew, TurnaroundTarget.pick(listOf(restored), restored.id, 0, true))
    }

    @Test
    fun successiveCutoutsKeepPhysicalAxlesAndUseTheRemainingBrakes() {
        for (rowsMode in listOf(true, false)) {
            val disabled = listOf(AxleRowData("5", "20"))
            val first = assertIs<TurnaroundBrakeCutout.Result.Calculated>(TurnaroundBrakeCutout.calculate(front, disabled, rowsMode))
            val entry = TurnaroundBrakeCutout.record(
                TurnaroundEntry(
                    id = TurnaroundEntry.BRAKE_CUTOUT_PREFIX + "1",
                    stationName = "Станция",
                    densitySec = 52.0,
                    testKind = TurnaroundEntry.KIND_SHORT,
                ),
                front, disabled, first,
            )
            val restored = Json.decodeFromString<TurnaroundEntry>(Json.encodeToString(entry))
            assertEquals("Отключение тормозов", restored.changeTitle)
            assertEquals("Станция", restored.stationName)
            assertEquals(52.0, restored.densitySec)
            assertEquals("СП", restored.testKindShort)
            assertEquals(TurnaroundPick.Existing(restored.id), TurnaroundTarget.pick(listOf(restored), restored.id, 0, true))

            val state = assertNotNull(TurnaroundCompositionHistory.resolve(front, rowsMode, listOf(restored)))
            val base = assertNotNull(state.input)
            assertEquals(listOf(AxleRow(5.0, 180), AxleRow(0.0, 20)), base.rows)
            assertEquals(900.0, state.result?.actualPressure)
            assertEquals(200, state.result?.totalAxles)
            assertEquals(70, assertIs<SpeedLimit.Allowed>(state.result?.speed).kmh)

            val next = assertIs<TurnaroundBrakeCutout.Result.Calculated>(TurnaroundBrakeCutout.calculate(base, disabled, state.rowsMode))
            assertEquals(160, next.remainingBrakedAxles)
            assertEquals(800.0, next.brakes.actualPressure)
            assertEquals(200, next.brakes.totalAxles)
            assertEquals(SpeedLimit.Kind.BELOW_MIN, assertIs<SpeedLimit.NotDetermined>(next.brakes.speed).kind)
        }
    }

    @Test
    fun detachingPreviouslyDisabledAxlesRemovesNoPressure() {
        val cutout = detachment.copy(id = TurnaroundEntry.BRAKE_CUTOUT_PREFIX + "1", newWeight = "3000", newAxles = "200")
        val detached = detachment.copy(
            id = TurnaroundEntry.COMPOSITION_NOTE_PREFIX + "2",
            changes = listOf(WagonChange("r", pressureText = "0", axlesText = "20")),
        )
        val saved = assertNotNull(TurnaroundCompositionHistory.resolve(front, true, listOf(cutout, detached)))
        assertTrue(saved.rowsMode)
        assertEquals(listOf(AxleRow(5.0, 180)), saved.input?.rows)
        assertEquals(900.0, saved.result?.actualPressure)
        assertEquals("Отцепка", detached.changeTitle)
        val attached = detached.changes.single().copy(attached = true, pressureText = "5")
        assertEquals("Прицепка", detached.copy(changes = listOf(attached)).changeTitle)
        assertEquals("Отцепка / прицепка", detached.copy(changes = detached.changes + attached).changeTitle)
    }
}
