package com.z_company.domain.trip

/** Synchronous lock: none of the journal's critical sections can suspend. */
internal expect class TripJournalLock() {
    fun <T> withLock(block: () -> T): T
}
