package com.z_company.route.autorecord

import com.z_company.domain.trip.TripPointSample
import com.z_company.domain.trip.TripSessionData
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripFilesTest {
    private fun tmp(): File = kotlin.io.path.createTempDirectory("trips").toFile()

    private fun session(id: String) = TripSessionData(
        id = id, startedAtMs = 1_000, endedAtMs = 3_000,
        points = listOf(
            TripPointSample(1_000, 56.1, 47.2, 40.0, 100.0, null, 3.0),
            TripPointSample(2_000, 56.1001, 47.2001, 41.0, 100.5, 99.0, 3.5),
        ),
    )

    @Test
    fun storeRoundTripsAndDeletes() {
        val dir = tmp()
        val store = FileTripStore(File(dir, "s"))
        val s = session("abc-123")
        store.save(s)
        assertEquals(listOf("abc-123"), store.pendingIds())
        assertEquals(s, store.load("abc-123"))
        store.delete("abc-123")
        assertTrue(store.pendingIds().isEmpty())
        assertNull(store.load("abc-123"))
        // Небезопасный id (путь) игнорируется.
        assertNull(store.load("../x"))
    }

    @Test
    fun tooShortSessionIsNotSaved() {
        val store = FileTripStore(tmp())
        store.save(TripSessionData(id = "short", startedAtMs = 1, points = listOf(TripPointSample(1, 56.1, 47.2))))
        assertTrue(store.pendingIds().isEmpty(), "одна точка — не поездка, файл не создаётся")
    }

    @Test
    fun clearRemovesEverything() {
        val store = FileTripStore(tmp())
        store.save(session("a"))
        store.save(session("b"))
        store.clear()
        assertTrue(store.pendingIds().isEmpty())
    }
}
