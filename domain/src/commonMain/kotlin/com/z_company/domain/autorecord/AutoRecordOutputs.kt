package com.z_company.domain.autorecord

/** Two independent outputs of one recording session. GPS recording still requires live consent. */
data class AutoRecordOutputs(val saveTrack: Boolean, val recordStations: Boolean) {
    fun track(hasConsent: Boolean): Boolean = saveTrack && hasConsent
    fun stations(hasTrain: Boolean): Boolean = recordStations && hasTrain
}
