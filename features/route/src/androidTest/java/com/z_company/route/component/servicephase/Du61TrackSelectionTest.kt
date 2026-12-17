package com.z_company.route.component.servicephase

import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.data_local.DatabaseDriverFactory
import com.z_company.data_local.brake.SqlDelightBrakeCertificateRepository
import com.z_company.data_local.brake.db.BrakeCertificateDatabase
import com.z_company.domain.brake.BrakeCertificateData
import com.z_company.domain.brake.TurnaroundEntry
import com.z_company.domain.brake.WagonChange
import com.z_company.domain.brake.storage.BrakeCertificateUseCase
import com.z_company.domain.track.InMemoryRestrictionJournalStore
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.RestrictionTrackOptions
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import com.z_company.domain.util.GeoFix
import com.z_company.repository.remote_rest.RemoteRestClient
import com.z_company.repository.remote_rest.tracks.AdvisorApi
import com.z_company.repository.remote_rest.tracks.AdvisorBrakeTestDto
import com.z_company.repository.remote_rest.tracks.OfflineDownloadResult
import com.z_company.repository.remote_rest.tracks.AdvisorElementDto
import com.z_company.repository.remote_rest.tracks.AdvisorGeoPointDto
import com.z_company.repository.remote_rest.tracks.AdvisorGraphDto
import com.z_company.repository.remote_rest.tracks.AdvisorGraphPathDto
import com.z_company.repository.remote_rest.tracks.AdvisorPermanentSpeedDto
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Du61TrackSelectionTest {

    @Test
    fun refreshedProfileShowsNewTracksAndBrakeTestsWithoutReselectingSection() = runBlocking(Dispatchers.Main) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val oldToken = RemoteRestClient.advisorBearerToken
        RemoteRestClient.advisorBearerToken = { "test" }
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val api = FixtureApi(ready = false)
            val repo = SectionProfileRepository(api, MemoryCache())
            val model = ProfileModel(repo, ProfileCalibrationStore(context), scope)
            model.load()
            model.choose(SECTION_ID)
            withTimeout(5_000) {
                while (model.section == null) delay(10)
            }
            model.toggleDirection()
            assertNull(model.inventoryView)
            assertEquals(0, model.section?.brakeTests?.size)
            assertEquals(emptySet<String>(), model.sectionsWithUpdate.keys)

            api.ready = true
            api.updatedAt = 2.0
            api.brakeTests = listOf(AdvisorBrakeTestDto(4.0, label = "Проба", direction = "reverse"))
            repo.syncAll(downloadedIds = emptySet())
            model.refreshSectionVersions(force = true)
            assertEquals(setOf(SECTION_ID), model.sectionsWithUpdate.keys)
            assertEquals(OfflineDownloadResult.OK, repo.refreshSection(SECTION_ID, { true }, {}))
            model.reloadCachedSection(SECTION_ID)

            assertEquals(emptySet<String>(), model.sectionsWithUpdate.keys)
            assertEquals(SECTION_ID, model.manualId)
            assertEquals(true, model.live?.reversed)
            assertEquals(listOf("III", "IV"), model.inventoryView?.labels)
            assertEquals("Проба", model.section?.brakeTests?.single()?.label)
            assertNull(model.emptyReason)
        } finally {
            scope.cancel()
            RemoteRestClient.advisorBearerToken = oldToken
        }
    }

    @Test
    fun manualSectionShowsBaseProfileWhileGpsCannotResolveTrack() = runBlocking(Dispatchers.Main) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val oldToken = RemoteRestClient.advisorBearerToken
        RemoteRestClient.advisorBearerToken = { "test" }
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val api = FixtureApi(ready = true).apply { firstBaseTrack = null }
            val model = ProfileModel(SectionProfileRepository(api, MemoryCache()), ProfileCalibrationStore(context), scope)
            model.load()
            model.choose(SECTION_ID)
            withTimeout(5_000) {
                while (model.section == null) delay(10)
            }
            model.onFix(GeoFix(55.012, 37.0, 60f), speedKmh = 40.0, timeMs = System.currentTimeMillis())

            assertEquals(SECTION_ID, model.section?.id)
            assertEquals(true, model.viewingBaseWhileChoosingTrack)
            assertNull(model.emptyReason)
            assertNull(model.position)
            assertNull(model.permanentSpeedKmh)
            assertEquals(listOf("I", "II"), model.inventoryView?.labels)

            model.chooseInventoryTrack("II")
            assertEquals("II", model.inventoryView?.selected)
            assertEquals(false, model.viewingBaseWhileChoosingTrack)
            assertNull(model.emptyReason)
        } finally {
            scope.cancel()
            RemoteRestClient.advisorBearerToken = oldToken
        }
    }

    @Test
    fun uncachedSectionShowsProfileWithoutGpsAndUsesDirectionDefaults() = runBlocking(Dispatchers.Main) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val oldToken = RemoteRestClient.advisorBearerToken
        RemoteRestClient.advisorBearerToken = { "test" }
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val repo = SectionProfileRepository(FixtureApi(ready = true), MemoryCache())
            val model = ProfileModel(repo, ProfileCalibrationStore(context), scope)
            model.updateTrain(ProfileTrain("train", "101", null, "route"))
            model.load()
            assertNull(repo.cached(SECTION_ID))

            model.choose(SECTION_ID)
            assertEquals(ProfileEmpty.LOADING, model.emptyReason)
            withTimeout(5_000) {
                while (model.section == null) delay(10)
            }
            assertEquals(SECTION_ID, model.section?.id)
            assertNull(model.emptyReason)
            assertNull(model.position)
            assertEquals("I", model.inventoryView?.selected)

            model.toggleDirection()
            assertEquals("III", model.inventoryView?.selected)
            assertNull(model.emptyReason)
            model.chooseInventoryTrack("IV")
            assertEquals("IV", model.inventoryView?.selected)

            model.onFix(GeoFix(56.0, 38.0, 5f), speedKmh = null, timeMs = System.currentTimeMillis())
            assertEquals(SECTION_ID, model.section?.id)
            assertNull(model.emptyReason)
            assertEquals("IV", model.inventoryView?.selected)
        } finally {
            scope.cancel()
            RemoteRestClient.advisorBearerToken = oldToken
        }
    }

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

    @Test
    fun mapAndProfileFollowOnlyTheSelectedTrainsSavedCertificate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val driver = DatabaseDriverFactory(context).createBrakeCertificateDriver()
        val certificates = BrakeCertificateUseCase(SqlDelightBrakeCertificateRepository(BrakeCertificateDatabase(driver)))
        val routeId = UUID.randomUUID().toString()
        try {
            withProfile(certificates = certificates) { model ->
                val trains = List(3) { ProfileTrain(UUID.randomUUID().toString(), "2601", null, routeId) }
                val (first, second, withoutCertificate) = trains
                val data = BrakeCertificateData(weight = "3000", totalAxles = "200", avgPressure = "5", trainNumber = "2601")
                val disabled = WagonChange("off", pressureText = "5", axlesText = "8")
                val cutout = TurnaroundEntry(
                    id = "${TurnaroundEntry.BRAKE_CUTOUT_PREFIX}first",
                    newWeight = "3000", newAxles = "200", newActual = "960", newRequired = "990",
                    changes = listOf(disabled),
                )
                val saved = certificates.save(data.copy(turnaround = listOf(cutout)), routeId, first.id) { UUID.randomUUID().toString() }
                certificates.save(data.copy(autoblock3 = true), routeId, second.id) { UUID.randomUUID().toString() }
                fun select(train: ProfileTrain) {
                    model.updateTrain(profileTrainForMap(trains, train.id))
                    Snapshot.sendApplyNotifications()
                }
                suspend fun awaitSpeed(speed: Int) {
                    try {
                        withTimeout(5_000) { while (model.permanentSpeedKmh != speed) delay(10) }
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        throw AssertionError(
                            "Expected $speed, seen ${model.permanentSpeedKmh}; certificate ${model.certifiedSpeedKmh}, " +
                                "awaiting ${model.awaitingSpeedCertificate}, track ${model.inventoryView?.selected}, " +
                                "category ${model.permanentSpeedCategory}, km ${model.position?.kmAxis}",
                            e,
                        )
                    }
                }

                select(first)
                awaitSpeed(75)
                assertEquals(75, model.certifiedSpeedKmh)
                assertEquals(60, model.nextPermanentSpeedChange?.first?.after)

                select(second)
                assertNotEquals(75, model.certifiedSpeedKmh)
                awaitSpeed(90)
                assertEquals(second.id, model.train?.id)
                assertEquals(90, model.certifiedSpeedKmh)

                val changed = cutout.copy(newActual = "900", changes = listOf(disabled.copy(axlesText = "20")))
                certificates.save(saved.copy(turnaround = listOf(changed)), routeId, first.id) {
                    error("replacement keeps the id")
                }
                awaitSpeed(90)
                select(first)
                awaitSpeed(70)

                model.onFix(GeoFix(55.024, 37.0, 5f), speedKmh = 45.0, timeMs = System.currentTimeMillis())
                awaitSpeed(60)
                assertEquals(70, model.certifiedSpeedKmh)
                model.onFix(GeoFix(55.012, 37.0, 5f), speedKmh = 45.0, timeMs = System.currentTimeMillis())
                awaitSpeed(70)

                certificates.deleteByIds(listOf(saved.id))
                awaitSpeed(110)
                assertNull(model.certifiedSpeedKmh)
                select(withoutCertificate)
                awaitSpeed(110)
                assertNull(model.certifiedSpeedKmh)
                assertNull(profileTrainForMap(trains, "not-in-the-route"))
            }
        } finally {
            certificates.deleteForRoute(routeId)
            driver.close()
        }
    }

    private fun assertVisible(model: ProfileModel, expected: Set<String>) {
        assertEquals(expected, model.mapWarnings.map { (_, zone) -> zone.warning.id }.toSet())
        assertEquals(expected, model.activeWarnings.map { it.warning.id }.toSet())
    }

    private fun withProfile(
        ready: Boolean = true,
        certificates: BrakeCertificateUseCase? = null,
        check: suspend (ProfileModel) -> Unit,
    ) = runBlocking(Dispatchers.Main) {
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
            val model = ProfileModel(repo, ProfileCalibrationStore(context), scope, warningStore = history, journal = journal, certificates = certificates)
            model.stopNames = listOf("Alpha", "Delta")
            model.updateTrain(ProfileTrain("train", "101", null, "route"))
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

    private class FixtureApi(var ready: Boolean) : AdvisorApi {
        var brakeTests: List<AdvisorBrakeTestDto> = emptyList()
        var updatedAt = 1.0
        var firstBaseTrack: String? = "I"
        override suspend fun sections() = listOf(
            AdvisorSectionSummaryDto(
                id = SECTION_ID, hasGeometry = true, axisHash = "du61-axis", name = "Alpha — Delta",
                fromStation = "Alpha", toStation = "Delta", lengthKm = 9.0, elementsCount = 1, updatedAt = updatedAt,
                bbox = listOf(55.0, 37.0, 55.09, 37.0),
            )
        )

        override suspend fun section(id: String) = AdvisorSectionDto(
            id = id, axisHash = "du61-axis", name = "Alpha — Delta", fromStation = "Alpha", toStation = "Delta",
            lengthKm = 9.0, updatedAt = updatedAt,
            geometry = listOf(AdvisorGeoPointDto(0.0, 55.0, 37.0), AdvisorGeoPointDto(9.0, 55.09, 37.0)),
            stations = listOf(
                AdvisorStationDto(0.0, "Alpha"), AdvisorStationDto(3.0, "Beta"),
                AdvisorStationDto(6.0, "Gamma"), AdvisorStationDto(9.0, "Delta"),
            ),
            elements = listOf(AdvisorElementDto(0.0, 9.0)),
            brakeTests = brakeTests,
            multitrackReady = ready,
            trackRanges = listOf(
                AdvisorTrackInventoryRangeDto(0.0, 3.0, listOf("I", "II"), firstBaseTrack,
                    forwardDefaults = mapOf("odd" to "I", "even" to "II"),
                    reverseDefaults = mapOf("odd" to "II", "even" to "I")),
                AdvisorTrackInventoryRangeDto(3.0, 6.0, listOf("III", "IV"), "III",
                    forwardDefaults = mapOf("odd" to "IV", "even" to "III"),
                    reverseDefaults = mapOf("odd" to "III", "even" to "IV")),
                AdvisorTrackInventoryRangeDto(6.0, 9.0, listOf("V"), "V"),
            ),
            permanentSpeeds = listOf(
                AdvisorPermanentSpeedDto("I", 0.0, 1.0, freight = 100),
                AdvisorPermanentSpeedDto("I", 1.0, 2.0, freight = 110),
                AdvisorPermanentSpeedDto("I", 2.0, 3.0, freight = 60),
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
