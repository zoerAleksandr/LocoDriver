package com.z_company.repository.remote_rest.tracks

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class SpeedCache : SectionProfileCache {
    var index: String? = null
    val items = mutableMapOf<String, String>()
    override fun loadIndex() = index
    override fun saveIndex(text: String) { index = text }
    override fun load(sectionId: String) = items[sectionId]
    override fun save(sectionId: String, text: String) { items[sectionId] = text }
    override fun retain(keepIds: Set<String>) { items.keys.retainAll(keepIds) }
    override fun remove(sectionId: String) { items.remove(sectionId) }
}

private class SpeedApi : AdvisorApi {
    var updatedAt = 1000.0
    var speed = 80
    var localSpeed = 70
    var online = true
    var failDownload = false
    var downloads = 0
    override suspend fun sections(): List<AdvisorSectionSummaryDto> {
        check(online)
        return listOf(AdvisorSectionSummaryDto(id = "section", hasGeometry = true, axisHash = "hash", updatedAt = updatedAt))
    }
    override suspend fun section(id: String): AdvisorSectionDto {
        check(online)
        downloads++
        check(!failDownload)
        val points = listOf(AdvisorGeoPointDto(0.0, 55.0, 48.0), AdvisorGeoPointDto(1.0, 55.01, 48.01))
        val track = AdvisorAlternativeTrackDto("path3", "3", points,
            listOf(AdvisorElementDto(0.0, 1.0, 4.0)),
            permanentSpeeds = listOf(AdvisorTrackLocalSpeedDto(0.0, 1.0, freight = localSpeed)))
        return AdvisorSectionDto(id = id, axisHash = "hash", geometry = points, lengthKm = 1.0, updatedAt = updatedAt,
            trackRanges = listOf(AdvisorTrackInventoryRangeDto(0.0, 1.0, listOf("3", "4"), "4")),
            trackDivergences = listOf(AdvisorTrackDivergenceDto("fork", 0.0, 1.0, listOf(track),
                AdvisorTrackDirectionDto(listOf("path3")), AdvisorTrackDirectionDto(listOf("path3")))),
            permanentSpeeds = listOf(AdvisorPermanentSpeedDto("4", 0.0, 1.0, freight = speed)),
            multitrackReady = true)
    }
    override suspend fun graph(): AdvisorGraphDto = error("not needed")
    override suspend fun graphPath(fromStation: String, toStation: String): AdvisorGraphPathDto = error("not needed")
    override suspend fun postAltitudeContrib(token: String, body: AltitudeContribRequest): AltitudeContribResponse = error("not needed")
    override suspend fun postTrip(token: String, body: TripUploadRequestDto): TripUploadResponseDto = error("not needed")

}

class PermanentSpeedSyncTest {
    @Test fun failed_update_hides_known_stale_speeds_even_after_offline_restart() = runBlocking {
        val api = SpeedApi()
        val cache = SpeedCache()
        val repo = SectionProfileRepository(api, cache)
        assertEquals(OfflineDownloadResult.OK, repo.downloadForOffline("section"))
        api.updatedAt = 2000.0
        api.speed = 60
        api.failDownload = true
        assertTrue(repo.syncAll()) // index was received, but this section failed to download
        val stale = assertNotNull(repo.cached("section"))
        assertTrue(stale.permanentSpeeds.isEmpty())
        assertTrue(stale.trackDivergences.single().tracks.getValue("path3").profile.permanentSpeeds.isEmpty())
        api.online = false
        val restarted = SectionProfileRepository(api, cache)
        assertTrue(assertNotNull(restarted.cached("section")).permanentSpeeds.isEmpty())
        api.online = true
        api.failDownload = false
        assertEquals(OfflineDownloadResult.OK, restarted.downloadForOffline("section"))
        assertEquals(60, assertNotNull(restarted.cached("section")).permanentSpeeds.single().freight)
    }

    @Test fun published_speed_changes_redownload_the_saved_section_and_survive_offline_restart() = runBlocking {
        val api = SpeedApi()
        val cache = SpeedCache()
        val repo = SectionProfileRepository(api, cache)
        assertEquals(OfflineDownloadResult.OK, repo.downloadForOffline("section"))
        assertEquals(80, assertNotNull(repo.cached("section")).permanentSpeeds.single().freight)
        assertEquals(1, api.downloads)
        assertTrue(repo.syncAll())
        assertEquals(1, api.downloads)
        api.updatedAt = 2000.0
        api.speed = 60
        api.localSpeed = 50
        assertTrue(repo.syncAll())
        assertEquals(2, api.downloads)
        val updated = assertNotNull(repo.cached("section"))
        assertEquals(60, updated.permanentSpeeds.single().freight)
        assertEquals(50, updated.trackDivergences.single().tracks.getValue("path3").profile.permanentSpeeds.single().freight)
        api.online = false
        val restarted = SectionProfileRepository(api, cache)
        assertFalse(restarted.syncAll())
        val offline = assertNotNull(restarted.cached("section"))
        assertEquals(60, offline.permanentSpeeds.single().freight)
        assertEquals(50, offline.trackDivergences.single().tracks.getValue("path3").profile.permanentSpeeds.single().freight)
    }
}
