package com.z_company.route.component.servicephase

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SectionStation
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfileNotesTest {
    @Test
    fun noteStorageKeepsAccountsAndSectionsSeparate() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-profile-notes-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val note = ProfileNote("one", "axis-a", ProfileNoteLocation(7.235, 144.235),
            ProfileNoteSegment("Beta", "Gamma", 5.0, 10.0), "  Первая строка\nВторая  строка ")
        try {
            val store = ProfileNoteStore(prefs)
            val alternate = note.copy(id = "two", location = ProfileNoteLocation(3.0, null), segment = null)
            val first = async { store.add("account-A", "section-A", note) }
            val second = async { ProfileNoteStore(prefs).add("account-A", "section-A", alternate) }
            assertTrue(first.await())
            assertTrue(second.await())
            assertTrue(store.add("account-B", "section-B", note))

            val reopened = ProfileNoteStore(context.getSharedPreferences(name, Context.MODE_PRIVATE))
            withTimeout(5_000) {
                assertEquals(setOf(note, alternate), reopened.observe("account-A", "section-A").first().toSet())
                assertEquals(emptyList<ProfileNote>(), reopened.observe("account-B", "section-A").first())
                assertEquals(emptyList<ProfileNote>(), reopened.observe("account-A", "section-B").first())
                assertEquals(listOf(note), reopened.observe("account-B", "section-B").first())

                assertTrue(store.add("account-B", "section-A", note))
                assertTrue(store.add("account-A", "section-B", note))
                val observing = CompletableDeferred<Unit>()
                val updatedNotes = async {
                    reopened.observe("account-A", "section-A").onEach { observing.complete(Unit) }
                        .first { it == listOf(alternate) }
                }
                observing.await()
                assertTrue(store.delete("account-A", "section-A", note.id))
                assertEquals(listOf(alternate), updatedNotes.await())
                assertTrue(store.delete("account-A", "section-A", note.id))
                assertEquals(listOf(alternate), reopened.observe("account-A", "section-A").first())
                assertTrue(store.delete("account-A", "section-A", alternate.id))
                assertEquals(emptyList<ProfileNote>(), reopened.observe("account-A", "section-A").first())
                assertEquals(listOf(note), reopened.observe("account-B", "section-A").first())
                assertEquals(listOf(note), reopened.observe("account-A", "section-B").first())
            }
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test
    fun segmentDisambiguatesRepeatedKilometresAndLongPressKeepsExactPosition() {
        val section = section("axis-a", 5.0)
        val segments = profileNoteSegments(section)
        assertEquals(listOf("Alpha — Beta", "Beta — Gamma"), segments.map { it.title(reversed = false) })
        assertEquals("Gamma — Beta", segments.last().title(reversed = true))
        assertEquals(ProfileNotePlacement.Failure.AMBIGUOUS, resolveProfileNotePlacement(section, null, 144, 3, null))
        assertEquals(7.2, (resolveProfileNotePlacement(section, segments.last(), 144, 3, null) as ProfileNotePlacement.Found).location.axisKm, 1e-6)
        val anchor = ProfileNoteLocation(2.235, 144.235)
        assertEquals(ProfileNotePlacement.Found(anchor), resolveProfileNotePlacement(section, segments.first(), 144, 3, anchor))
        assertEquals(ProfileNotePlacement.Failure.INVALID_COORDINATES, resolveProfileNotePlacement(section, segments.first(), 144, 11, anchor))
        val note = ProfileNote("one", section.axisHash, ProfileNoteLocation(7.235, 144.235), segments.last(), "Текст")
        assertEquals(note.location.axisKm, requireNotNull(note.axisKmOn(section, segments)), 1e-6)
        val updated = section("axis-b", 6.0)
        assertEquals(8.235, requireNotNull(note.axisKmOn(updated, profileNoteSegments(updated))), 1e-6)
    }

    private fun section(hash: String, boundary: Double) = SectionProfile(
        id = "section",
        name = "Alpha — Gamma",
        fromStation = "Alpha",
        toStation = "Gamma",
        lengthKm = 10.0,
        axisHash = hash,
        axis = SectionAxis("section", hash, listOf(AxisPoint(0.0, 0.0, 0.0), AxisPoint(10.0, 0.0, 0.1))),
        elements = emptyList(),
        kmMarks = listOf(KmMark(0.0, 142.0, strict = true), KmMark(boundary, 142.0, strict = true)),
        stations = listOf(SectionStation(0.0, "Alpha"), SectionStation(boundary, "Beta"), SectionStation(10.0, "Gamma")),
    )
}
