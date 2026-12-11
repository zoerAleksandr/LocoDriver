package com.z_company.domain.trip

import platform.Foundation.NSRecursiveLock

internal actual class TripJournalLock actual constructor() {
    private val lock = NSRecursiveLock()
    actual fun <T> withLock(block: () -> T): T {
        lock.lock()
        return try { block() } finally { lock.unlock() }
    }
}
