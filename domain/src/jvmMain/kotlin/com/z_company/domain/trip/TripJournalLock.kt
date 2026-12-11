package com.z_company.domain.trip

internal actual class TripJournalLock actual constructor() {
    private val monitor = Any()
    actual fun <T> withLock(block: () -> T): T = synchronized(monitor, block)
}
