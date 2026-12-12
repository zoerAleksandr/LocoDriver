package com.z_company.domain.autorecord

import kotlin.test.Test
import kotlin.test.assertEquals

class AutoRecordOutputsTest {
    @Test
    fun consentAndTrainGateIndependentOutputs() {
        for (track in listOf(false, true)) for (stations in listOf(false, true)) {
            val mode = AutoRecordOutputs(track, stations)
            for (consent in listOf(false, true)) for (train in listOf(false, true)) {
                assertEquals(track && consent, mode.track(consent))
                assertEquals(stations && train, mode.stations(train))
            }
        }
    }
}
