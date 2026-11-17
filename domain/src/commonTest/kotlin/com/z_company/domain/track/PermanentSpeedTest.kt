package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PermanentSpeedTest {
    private val ranges = listOf(
        PermanentSpeedRange("3", 0.0, 1.0, 80, 70, 100),
        PermanentSpeedRange("3", 1.0, 2.0, 60, null, 90),
        PermanentSpeedRange("4", 0.0, 2.0, 50, 40, 80),
    )

    @Test fun `path category and whole train are respected`() {
        assertEquals(60, permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT, 0.9, 1.1))
        assertEquals(40, permanentSpeedForOccupiedRange(ranges, "4", PermanentSpeedCategory.FREIGHT_EMPTY, 0.9, 1.1))
        assertNull(permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT_EMPTY, 0.9, 1.1))
        assertNull(permanentSpeedForOccupiedRange(ranges, "3", null, 0.0, 0.1))
    }

    @Test fun `gaps overlaps and unknown path are not guessed`() {
        assertNull(permanentSpeedForOccupiedRange(ranges, "2", PermanentSpeedCategory.FREIGHT, 0.0, 0.1))
        assertNull(permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT, 1.9, 2.1))
        assertNull(permanentSpeedForOccupiedRange(ranges + ranges[0], "3", PermanentSpeedCategory.FREIGHT, 0.1, 0.2))
        assertEquals(60, permanentSpeedForOccupiedRange(ranges, "3", PermanentSpeedCategory.FREIGHT, 1.0, 1.0))
    }
}

class PermanentSpeedCategoryTest {
    @Test fun `numbers and certificate determine defaults without guessing missing values`() {
        val empty = com.z_company.domain.brake.BrakeCertificateData(rowsMode = true,
            rows = listOf(com.z_company.domain.brake.AxleRowData("3,5", "4")))
        assertEquals(PermanentSpeedCategory.PASSENGER, defaultPermanentSpeedCategory("№ 6002", empty))
        assertEquals(PermanentSpeedCategory.PASSENGER, defaultPermanentSpeedCategory("101А", null))
        assertEquals(PermanentSpeedCategory.FREIGHT_EMPTY, defaultPermanentSpeedCategory("9301", null))
        assertEquals(PermanentSpeedCategory.FREIGHT_EMPTY, defaultPermanentSpeedCategory("9002", null))
        assertEquals(PermanentSpeedCategory.FREIGHT_EMPTY, defaultPermanentSpeedCategory("2602", empty))
        assertEquals(PermanentSpeedCategory.FREIGHT, defaultPermanentSpeedCategory("2602", empty.copy(rows = listOf(com.z_company.domain.brake.AxleRowData("4,5", "4")))))
        assertEquals(PermanentSpeedCategory.FREIGHT, defaultPermanentSpeedCategory("2602", empty.copy(rows = listOf(com.z_company.domain.brake.AxleRowData("3,5", "")))))
        assertEquals(PermanentSpeedCategory.FREIGHT, defaultPermanentSpeedCategory(null, null))
    }
}
