package com.z_company.repository.remote_rest.tracks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProfileNoteSyncWireTest {
    @Test
    fun iosBodyAndTombstoneMatchAndroidCodec() {
        val id = "70378b0d-5983-4f34-978a-0b4480d47120"
        val fromIos = ProfileNoteSyncOperation.decode(
            """{"id":"$id","note":{"text":"заметка","axisKm":23,"axisHash":"v1","railKm":132.27,"sectionVersion":5,"segmentName":"Лужская — Луга"}}""",
        )
        assertEquals(id, fromIos.id)
        assertEquals("заметка", fromIos.note?.text)
        assertEquals(5, fromIos.note?.sectionVersion)
        assertEquals(132.27, fromIos.note?.railKm)
        assertEquals(fromIos, ProfileNoteSyncOperation.decode(fromIos.encode()))
        assertNull(ProfileNoteSyncOperation.decode("""{"id":"$id","note":null}""").note)
        val tombstone = ProfileNoteSyncOperation(id)
        assertEquals(tombstone, ProfileNoteSyncOperation.decode(tombstone.encode()))
    }
}
