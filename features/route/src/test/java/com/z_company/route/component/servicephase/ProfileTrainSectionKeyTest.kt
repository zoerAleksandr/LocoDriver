package com.z_company.route.component.servicephase

import org.junit.Assert.*
import org.junit.Test

class ProfileTrainSectionKeyTest {
    @Test fun lookupUsesSameTrainAndOrderedShoulderAcrossEntryPoints() {
        val ends = "Лужская" to "Луга"
        val chosen = profileTrainSectionKey("train-a", ends)
        assertNotNull(chosen)
        assertEquals(chosen, profileTrainSectionKey("train-a", " лужская " to "ЛУГА"))
        assertNotEquals(chosen, profileTrainSectionKey("train-a", "Луга" to "Лужская"))
        assertNotEquals(chosen, profileTrainSectionKey("train-a", "Лужская" to "Волховстрой"))
        assertNotEquals(chosen, profileTrainSectionKey("train-b", ends))
        assertNotEquals(chosen, profileTrainSectionKey("train-a", null))
        assertNull(profileTrainSectionKey(null, ends))
    }
}
