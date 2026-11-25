package com.z_company.route.component.servicephase

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.domain.track.InMemoryRestrictionJournalStore
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.RestrictionTrackOptions
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import com.z_company.domain.util.GeoFix
import com.z_company.repository.remote_rest.tracks.AdvisorApi
import com.z_company.repository.remote_rest.tracks.AdvisorElementDto
import com.z_company.repository.remote_rest.tracks.AdvisorGeoPointDto
import com.z_company.repository.remote_rest.tracks.AdvisorGraphDto
import com.z_company.repository.remote_rest.tracks.AdvisorGraphPathDto
import com.z_company.repository.remote_rest.tracks.AdvisorSectionDto
import com.z_company.repository.remote_rest.tracks.AdvisorSectionSummaryDto
import com.z_company.repository.remote_rest.tracks.AdvisorStationDto
import com.z_company.repository.remote_rest.tracks.AdvisorTrackInventoryRangeDto
import com.z_company.repository.remote_rest.tracks.AltitudeContribRequest
import com.z_company.repository.remote_rest.tracks.SectionProfileCache
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.repository.remote_rest.tracks.TripUploadRequestDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Du61TrackSelectionTest {

    @Test
    fun trainFormFindsInteriorStationsOfLegWithoutCoordinates() = runBlocking {
        val repo = SectionProfileRepository(FixtureApi(ready = true), MemoryCache())
        val located = findRestrictionPlaces(repo, "Beta — Gamma", emptyList(), listOf("Alpha", "Delta")).single()
        assertEquals(SECTION_ID, located.section.id)
        assertEquals(3.0, located.fromKm, 0.0)
        assertEquals(6.0, located.toKm, 0.0)
        assertEquals(false, located.reversed)
    }

    @Test
    fun mapAndProfileShowOnlySelectedTrackAndSharedWarnings() = withProfile { model ->
        assertEquals("I", model.inventoryView?.selected)
        assertVisible(model, setOf("first-track", "shared"))

        model.chooseInventoryTrack("II")
        assertEquals("II", model.inventoryView?.selected)
        assertVisible(model, setOf("second-track", "shared"))

        model.chooseInventoryTrack("IV")
        assertEquals("II", model.inventoryView?.selected)
        assertVisible(model, setOf("second-track", "shared"))

        model.chooseInventoryTrack("I")
        assertVisible(model, setOf("first-track", "shared"))
        assertEquals(setOf("first-track", "second-track", "shared", "unmapped"),
            model.trainRestrictions.map { it.warningId }.toSet())
    }

    @Test
    fun addFormUsesSelectedPlaceRatherThanTrackUnderTrain() = withProfile { model ->
        val section = requireNotNull(model.section)
        model.chooseInventoryTrack("II")

        val (owner, bounds) = model.warningTrackPlacement(section, 3.0, 6.0)
        assertEquals("II", model.inventoryView?.selected)
        assertEquals(RestrictionTrackOptions(listOf("III", "IV"), "IV"),
            model.warningTrackOptions(owner, bounds.first, bounds.second))
        assertEquals(RestrictionTrackOptions(listOf("I", "II"), "I"),
            model.warningTrackOptions(section, 0.0, 3.0))
        assertNull(model.warningTrackOptions(section, 6.0, 9.0))

        model.toggleDirection()
        withTimeout(5_000) { while (!model.reversed) delay(10) }
        assertEquals(RestrictionTrackOptions(listOf("III", "IV"), "III"),
            model.warningTrackOptions(section, 3.0, 6.0))
    }

    @Test
    fun unpublishedTrackInventoryOffersNoPathsAndHidesScopedWarnings() = withProfile(ready = false) { model ->
        val section = requireNotNull(model.section)
        assertNull(model.warningTrackOptions(section, 0.0, 3.0))
        assertVisible(model, setOf("shared"))
    }

    @Test
    fun newlySavedWarningAppearsOnlyWhenItsTrackIsSelected() = withProfile { model ->
        val section = requireNotNull(model.section)
        assertNull(model.saveProfileWarning(section, warning("new-second-track", "II"), editing = false))
        assertEquals("II", model.trainRestrictions.single { it.warningId == "new-second-track" }.trackLabel)
        assertVisible(model, setOf("first-track", "shared"))

        model.chooseInventoryTrack("II")
        assertVisible(model, setOf("second-track", "new-second-track", "shared"))
    }

    private fun assertVisible(model: ProfileModel, expected: Set<String>) {
        assertEquals(expected, model.mapWarnings.map { (_, zone) -> zone.warning.id }.toSet())
        assertEquals(expected, model.activeWarnings.map { it.warning.id }.toSet())
    }

    private fun withProfile(ready: Boolean = true, check: suspend (ProfileModel) -> Unit) = runBlocking(Dispatchers.Main) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val historyName = "test-du61-${UUID.randomUUID()}"
        try {
            val repo = SectionProfileRepository(FixtureApi(ready), MemoryCache())
            repo.summaries()
            val journal = InMemoryRestrictionJournalStore()
            listOf(
                warning("first-track", "I"), warning("second-track", "II"),
                warning("shared", null), warning("unmapped", "IV"),
                warning("removed", "I"),
            ).forEach { warning ->
                journal.upsert(RestrictionPass.planned("train", "route", warning, 1L))
            }
            journal.remove("train", "removed", 2L)
            val history = TrackWarningStore(context.getSharedPreferences(historyName, Context.MODE_PRIVATE))
            val model = ProfileModel(repo, ProfileCalibrationStore(context), scope, warningStore = history, journal = journal)
            model.stopNames = listOf("Alpha", "Delta")
            model.initTrains(listOf(ProfileTrain("train", "101", null, "route")), "train")
            model.choose(SECTION_ID)
            withTimeout(5_000) {
                while (model.section == null || model.trainRestrictions.isEmpty()) delay(10)
            }
            model.onFix(GeoFix(55.012, 37.0, 5f), speedKmh = 40.0, timeMs = System.currentTimeMillis())
            check(model)
        } finally {
            scope.cancel()
            context.deleteSharedPreferences(historyName)
        }
    }

    private fun warning(id: String, label: String?) = TrackWarning(
        id = id, sectionId = SECTION_ID, startAbsKm = null, endAbsKm = null, startRelKm = 1.4, endRelKm = 1.6,
        type = WarningType.SPEED, speedKmh = 40, note = "", place = "Alpha — Beta", trackLabel = label,
    )

    private class FixtureApi(private val ready: Boolean) : AdvisorApi {
        override suspend fun sections() = listOf(
            AdvisorSectionSummaryDto(
                id = SECTION_ID, hasGeometry = true, axisHash = "du61-axis", name = "Alpha — Delta",
                fromStation = "Alpha", toStation = "Delta", lengthKm = 9.0, elementsCount = 1, updatedAt = 1.0,
                bbox = listOf(55.0, 37.0, 55.09, 37.0),
            )
        )

        override suspend fun section(id: String) = AdvisorSectionDto(
            id = id, axisHash = "du61-axis", name = "Alpha — Delta", fromStation = "Alpha", toStation = "Delta",
            lengthKm = 9.0, updatedAt = 1.0,
            geometry = listOf(AdvisorGeoPointDto(0.0, 55.0, 37.0), AdvisorGeoPointDto(9.0, 55.09, 37.0)),
            stations = listOf(
                AdvisorStationDto(0.0, "Alpha"), AdvisorStationDto(3.0, "Beta"),
                AdvisorStationDto(6.0, "Gamma"), AdvisorStationDto(9.0, "Delta"),
            ),
            elements = listOf(AdvisorElementDto(0.0, 9.0)),
            multitrackReady = ready,
            trackRanges = listOf(
                AdvisorTrackInventoryRangeDto(0.0, 3.0, listOf("I", "II"), "I",
                    forwardDefaults = mapOf("odd" to "I", "even" to "II"),
                    reverseDefaults = mapOf("odd" to "II", "even" to "I")),
                AdvisorTrackInventoryRangeDto(3.0, 6.0, listOf("III", "IV"), "III",
                    forwardDefaults = mapOf("odd" to "IV", "even" to "III"),
                    reverseDefaults = mapOf("odd" to "III", "even" to "IV")),
                AdvisorTrackInventoryRangeDto(6.0, 9.0, listOf("V"), "V"),
            ),
        )

        override suspend fun graph() = AdvisorGraphDto()
        override suspend fun graphPath(fromStation: String, toStation: String) = AdvisorGraphPathDto()
        override suspend fun postAltitudeContrib(token: String, body: AltitudeContribRequest) = error("Unused")
        override suspend fun postTrip(token: String, body: TripUploadRequestDto) = error("Unused")
    }

    private class MemoryCache : SectionProfileCache {
        private var index: String? = null
        private val sections = mutableMapOf<String, String>()

        override fun loadIndex() = index
        override fun saveIndex(text: String) { index = text }
        override fun load(sectionId: String) = sections[sectionId]
        override fun save(sectionId: String, text: String) { sections[sectionId] = text }
        override fun retain(keepIds: Set<String>) { sections.keys.retainAll(keepIds) }
    }

    private companion object {
        const val SECTION_ID = "test-du61-multitrack"
    }
}
