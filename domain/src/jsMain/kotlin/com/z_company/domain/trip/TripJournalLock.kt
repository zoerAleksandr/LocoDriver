package com.z_company.domain.trip

internal actual class TripJournalLock actual constructor() {
    // JS callbacks execute serially and the block does not suspend.
    actual fun <T> withLock(block: () -> T): T = block()
}
