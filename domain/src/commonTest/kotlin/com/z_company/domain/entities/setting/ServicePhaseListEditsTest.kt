package com.z_company.domain.entities.setting

import kotlin.test.Test
import kotlin.test.assertEquals

class ServicePhaseListEditsTest {
    private val phaseA = ServicePhase(id = "a", departureStation = "Москва", arrivalStation = "Тула", distance = 194)
    private val phaseB = ServicePhase(id = "b", departureStation = "Тула", arrivalStation = "Орёл", distance = 250)

    @Test
    fun addingNewPhaseAppendsItAndKeepsExistingPhases() {
        assertEquals(listOf(phaseA, phaseB), listOf(phaseA).upsertServicePhase(phaseB))
        assertEquals(listOf(phaseA, phaseB), listOf(phaseA).appendOrReplaceServicePhase(phaseB))
    }

    @Test
    fun editingPhaseReplacesMatchingIdWithoutCreatingDuplicate() {
        val edited = phaseA.copy(arrivalStation = "Калуга", distance = 188)

        assertEquals(listOf(edited, phaseB), listOf(phaseA, phaseB).upsertServicePhase(edited))
        assertEquals(listOf(edited, phaseB), listOf(phaseA, phaseB).appendOrReplaceServicePhase(edited, index = 0))
    }

    @Test
    fun deletingPhaseRemovesOnlyMatchingIdAndKeepsOrder() {
        assertEquals(listOf(phaseB), listOf(phaseA, phaseB).removeServicePhase(phaseA.id))
    }

    @Test
    fun deletingUnknownIdLeavesListUntouched() {
        assertEquals(listOf(phaseA, phaseB), listOf(phaseA, phaseB).removeServicePhase("missing"))
    }
}
