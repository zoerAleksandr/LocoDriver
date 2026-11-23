package com.z_company.route.autorecord

import com.z_company.domain.track.RestrictionTrackSelection

internal object RestrictionTrackConfirmation {
    private data class Confirmation(
        val trainId: String, val sectionId: String, val selection: RestrictionTrackSelection, val atMs: Long,
    )

    @Volatile
    private var current: Confirmation? = null

    fun update(trainId: String, sectionId: String, selection: RestrictionTrackSelection?, atMs: Long) {
        current = selection?.let { Confirmation(trainId, sectionId, it, atMs) }
    }

    fun selection(trainId: String, sectionId: String, nowMs: Long): RestrictionTrackSelection? =
        current?.takeIf { it.trainId == trainId && it.sectionId == sectionId && nowMs - it.atMs in 0L..12_000L }?.selection
}
