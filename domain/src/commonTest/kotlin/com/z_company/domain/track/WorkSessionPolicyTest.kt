package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkSessionPolicyTest {
    @Test
    fun `active until Moscow entered end time represented as epoch`() {
        val endAt = 1_800_000_000_000L
        assertTrue(WorkSessionPolicy.isActive(endAt, endAt - 1L))
        assertFalse(WorkSessionPolicy.isActive(endAt, endAt))
        assertFalse(WorkSessionPolicy.isActive(endAt, endAt + 60_000L))
    }

    @Test
    fun `route without end time remains active`() {
        assertTrue(WorkSessionPolicy.isActive(null, 1_800_000_000_000L))
    }
}
