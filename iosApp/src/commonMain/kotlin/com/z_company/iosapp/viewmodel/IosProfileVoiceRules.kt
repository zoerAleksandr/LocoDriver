package com.z_company.iosapp.viewmodel

import com.z_company.domain.track.VoiceTriggers

/** Export the existing cross-platform rule to native Swift, without exporting UI or persistence. */
object IosProfileVoiceRules {
    fun leadOptions(): List<Int> = VoiceTriggers.leadOptions()

    fun repeatOptions(leadMeters: Int): List<Int> = VoiceTriggers.repeatOptions(leadMeters)
}
