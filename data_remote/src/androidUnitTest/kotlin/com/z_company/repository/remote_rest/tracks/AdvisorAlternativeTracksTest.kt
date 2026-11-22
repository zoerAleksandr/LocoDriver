package com.z_company.repository.remote_rest.tracks

import com.z_company.domain.track.TrainParity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class AlternativeCache : SectionProfileCache {
    var index: String? = null
    val items = mutableMapOf<String, String>()
    override fun loadIndex() = index
    override fun saveIndex(text: String) { index = text }
    override fun load(sectionId: String) = items[sectionId]
    override fun save(sectionId: String, text: String) { items[sectionId] = text }
    override fun retain(keepIds: Set<String>) { items.keys.retainAll(keepIds) }
    override fun remove(sectionId: String) { items.remove(sectionId) }
}

private class AlternativeApi(var invalid: Boolean = false, var ready: Boolean = true) : AdvisorApi {
    var stamp = 1.0
    override suspend fun sections() = listOf(AdvisorSectionSummaryDto(id = "section", hasGeometry = true, axisHash = "hash", updatedAt = if (invalid) 2.0 else stamp))
    override suspend fun section(id: String): AdvisorSectionDto {
        val points = listOf(AdvisorGeoPointDto(0.0, 55.0, 48.0), AdvisorGeoPointDto(1.0, 55.01, 48.01))
        return AdvisorSectionDto(id = id, axisHash = "hash", geometry = points, lengthKm = 1.0, updatedAt = if (invalid) 2.0 else stamp,
            trackDivergences = listOf(AdvisorTrackDivergenceDto("junction", 0.0, 1.0,
                listOf(AdvisorAlternativeTrackDto("track3", "3", points, listOf(AdvisorElementDto(0.0, 1.0, 4.0)), permanentSpeeds = listOf(AdvisorTrackLocalSpeedDto(0.0, 1.0, freight = 70)))),
                AdvisorTrackDirectionDto(listOf("track3"), mapOf("odd" to "track3")), AdvisorTrackDirectionDto())),
            trackRanges = listOf(AdvisorTrackInventoryRangeDto(0.0, 1.0, listOf("3", "4"), "4", reverseDefaults = mapOf("odd" to "3"))),
            permanentSpeeds = listOf(AdvisorPermanentSpeedDto("4", 0.0, 1.0, passenger = 100)),
            trackDivergencesInvalid = invalid,
            multitrackReady = ready)
    }
    override suspend fun graph(): AdvisorGraphDto = error("not needed")
    override suspend fun graphPath(fromStation: String, toStation: String): AdvisorGraphPathDto = error("not needed")
    override suspend fun postAltitudeContrib(token: String, body: AltitudeContribRequest): AltitudeContribResponse = error("not needed")
    override suspend fun postTrip(token: String, body: TripUploadRequestDto): TripUploadResponseDto = error("not needed")

}

class AdvisorAlternativeTracksTest {
    @Test
    fun old_sections_decode_without_alternatives() {
        val old = Json { ignoreUnknownKeys = true }.decodeFromString(AdvisorSectionDto.serializer(), """{"id":"old"}""")
        assertTrue(old.trackDivergences.isEmpty())
        assertTrue(old.trackRanges.isEmpty())
    }

    @Test
    fun alternatives_survive_mapping_and_offline_cache() = runBlocking {
        val cache = AlternativeCache()
        val repo = SectionProfileRepository(AlternativeApi(), cache)
        val section = assertNotNull(repo.section("section"))
        val divergence = section.trackDivergences.single()
        assertEquals("3", divergence.forward.select(TrainParity.ODD)?.label)
        assertEquals(4.0, divergence.tracks.getValue("track3").profile.elements.single().gradePermille)
        assertEquals(listOf("3", "4"), section.trackRanges.single().labels)
        val offlineRepo = SectionProfileRepository(AlternativeApi(), cache)
        val offline = assertNotNull(offlineRepo.cached("section"))
        assertEquals("3", offline.trackDivergences.single().forward.select(TrainParity.ODD)?.label)
        assertEquals("3", offline.trackRanges.single().reverseDefaults["odd"])
        assertEquals(100, offline.permanentSpeeds.single().passenger)
        assertEquals(70, offline.trackDivergences.single().tracks.getValue("track3").profile.permanentSpeeds.single().freight)
    }

    @Test
    fun stale_alternatives_are_not_shown_as_regular_profile() = runBlocking {
        val cache = AlternativeCache()
        val api = AlternativeApi()
        assertNotNull(SectionProfileRepository(api, cache).section("section"))
        api.invalid = true
        assertNull(SectionProfileRepository(api, cache).section("section"))
        assertNull(SectionProfileRepository(api, cache).cached("section"))
    }

    @Test
    fun unprepared_section_works_as_single_track() = runBlocking {
        val cache = AlternativeCache()
        val api = AlternativeApi(ready = false)
        val section = assertNotNull(SectionProfileRepository(api, cache).section("section"))
        // Участок без отметки «данные готовы» работает как однопутный, без постоянных скоростей,
        // хотя базовые ось, профиль и светофоры остаются как раньше.
        assertTrue(section.trackDivergences.isEmpty())
        assertTrue(section.trackRanges.isEmpty())
        assertTrue(section.permanentSpeeds.isEmpty())
        assertEquals(2, section.axis.points.size) // базовая ось не тронута
        val offline = assertNotNull(SectionProfileRepository(api, cache).cached("section"))
        assertTrue(offline.trackDivergences.isEmpty() && offline.trackRanges.isEmpty() && offline.permanentSpeeds.isEmpty())
        // После подготовки участка пути и скорости появляются: публикация поднимает updatedAt, кэш перекачивается.
        api.ready = true
        api.stamp = 3.0
        val prepared = assertNotNull(SectionProfileRepository(api, cache).section("section"))
        assertEquals("3", prepared.trackDivergences.single().forward.select(TrainParity.ODD)?.label)
        assertEquals(100, prepared.permanentSpeeds.single().passenger)
    }
}
