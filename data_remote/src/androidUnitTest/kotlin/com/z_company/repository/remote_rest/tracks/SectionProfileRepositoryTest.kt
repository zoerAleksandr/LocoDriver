package com.z_company.repository.remote_rest.tracks

import com.z_company.domain.track.SignalDirectionRange
import com.z_company.domain.track.EdgeTraversal
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.SectionReferenceObject
import com.z_company.domain.track.GraphEdge
import com.z_company.domain.track.SectionReferenceDirection
import com.z_company.domain.track.SectionReferenceKind
import com.z_company.domain.track.VirtualSection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class MemProfileCache : SectionProfileCache {
    var index: String? = null
    val sections = mutableMapOf<String, String>()
    override fun loadIndex() = index
    override fun saveIndex(text: String) { index = text }
    override fun load(sectionId: String) = sections[sectionId]
    override fun save(sectionId: String, text: String) { sections[sectionId] = text }
    override fun retain(keepIds: Set<String>) { sections.keys.retainAll(keepIds) }
    override fun cachedIds(): Set<String> = sections.keys.toSet()
    override fun remove(sectionId: String) { sections.remove(sectionId) }
    override fun sizeBytes(sectionId: String): Long = sections[sectionId]?.length?.toLong() ?: 0L
}

private class ProfileApi : AdvisorApi {
    var updatedAt = 1000.0
    var axisHash = "h1"
    var offline = false
    var sectionCalls = 0

    var withBox = false
    var sameBox = false
    var withEmptySection = false
    var kmMarks = listOf(AdvisorKmMarkDto(0.0, 100.0, 1))
    var referenceObjects: JsonElement? = null
    var publicSection: AdvisorSectionDto? = null
    var rateLimit = false
    var deviceReject = false
    var failNetwork = false
    var sectionsCalls = 0
    var sectionCallsById = mutableMapOf<String, Int>()

    override suspend fun sections(): List<AdvisorSectionSummaryDto> {
        sectionsCalls++
        if (offline) throw IOException("no network")
        val near = if (withBox) listOf(55.0, 37.0, 55.02, 37.0) else null
        val far = if (withBox) listOf(10.0, 10.0, 10.1, 10.0) else null
        return listOf(
            AdvisorSectionSummaryDto("s1", true, axisHash, "А — Б", "А", "Б", 2.0, 1, 2, updatedAt, near),
            AdvisorSectionSummaryDto("s2", true, "h2", "В — Г", "В", "Г", 2.0, 1, 2,
                if (sameBox) updatedAt + 1 else updatedAt, if (sameBox) near else far),
        ) + if (withEmptySection) listOf(AdvisorSectionSummaryDto("s3", false, null, "Д — Е", "Д", "Е", 0.0, 0, 1, updatedAt, null)) else emptyList()
    }

    override suspend fun section(id: String): AdvisorSectionDto {
        if (offline) throw IOException("no network")
        if (rateLimit) throw IOException("advisor api: 429 rate_limited")
        if (deviceReject) { sectionCalls++; throw AdvisorApiException(403, "root_untrusted") }
        if (failNetwork) { sectionCalls++; throw IOException("timeout") }
        sectionCalls++
        sectionCallsById[id] = (sectionCallsById[id] ?: 0) + 1
        return publicSection ?: AdvisorSectionDto(
            id = id, axisHash = axisHash,
            geometry = listOf(AdvisorGeoPointDto(0.0, 55.0, 37.0), AdvisorGeoPointDto(2.0, 55.02, 37.0)),
            name = "А — Б", fromStation = "А", toStation = "Б", lengthKm = 2.0,
            updatedAt = if (sameBox && id == "s2") updatedAt + 1 else updatedAt,
            elements = listOf(AdvisorElementDto(0.0, 2.0, 3.0)),
            kmMarks = kmMarks,
            referenceObjects = referenceObjects,
        )
    }

    override suspend fun graph() = AdvisorGraphDto()

    override suspend fun graphPath(fromStation: String, toStation: String) = AdvisorGraphPathDto()

    override suspend fun postAltitudeContrib(token: String, body: AltitudeContribRequest) = error("not used")
    override suspend fun postTrip(token: String, body: TripUploadRequestDto): TripUploadResponseDto = error("not needed")

}

class SectionProfileRepositoryTest {
    @Test
    fun reference_stem_requires_surveyed_grade_in_the_display_direction() {
        val reference = SectionReferenceObject(0.0, SectionReferenceKind.KTSM)
        val elements = listOf(
            ProfileElement(0.0, 1.0, 0.0),
            ProfileElement(1.0, 2.0, 0.0, noData = true),
            ProfileElement(3.0, 4.0, 2.0),
        )
        assertTrue(reference.copy(km = 0.5).hasSurveyedGrade(elements, 1))
        assertTrue(!reference.copy(km = 1.5).hasSurveyedGrade(elements, 1))
        assertTrue(!reference.copy(km = 2.5).hasSurveyedGrade(elements, -1))
        assertTrue(!reference.copy(km = 1.0).hasSurveyedGrade(elements, 1))
        assertTrue(reference.copy(km = 1.0).hasSurveyedGrade(elements, -1))
        assertTrue(reference.copy(km = 4.0).hasSurveyedGrade(elements, -1))
        assertTrue(!reference.copy(km = 4.0).hasSurveyedGrade(elements, 1))
        assertTrue(!reference.copy(km = 0.5).hasSurveyedGrade(elements, 0))
    }

    @Test
    fun loads_visual_references_online_offline_and_on_a_reversed_leg() = runBlocking {
        val api = ProfileApi().apply {
            referenceObjects = Json.parseToJsonElement("""
                [
                    {"km":0.5,"kind":"ktsm","label":" КТСМ-1 ","direction":"forward"},
                    {"km":1.5,"kind":"neutral_section"},
                    {"km":1.5,"kind":"neutral_section"},
                    {"km":2.1,"kind":"ktsm"},
                    {"km":-0.1,"kind":"neutral_section"},
                    {"km":"1.0","kind":"neutral_section"},
                    {"km":1.0,"kind":"not_supported"},
                    {"km":1.0,"kind":"ktsm","direction":"wrong"},
                    {"km":1.0,"kind":"ktsm","trackLabel":2},
                    {"km":1.0,"kind":"ktsm","trackLabel":"   "},
                    false
                ]
            """.trimIndent())
        }
        val cache = MemProfileCache()
        val online = assertNotNull(SectionProfileRepository(api, cache).section("s1"))
        assertEquals(listOf(SectionReferenceKind.KTSM, SectionReferenceKind.NEUTRAL_SECTION), online.referenceObjects.map { it.kind })
        assertEquals(listOf(0.5, 1.5), online.referenceObjects.map { it.km })
        assertEquals("КТСМ-1", online.referenceObjects.first().label)
        assertTrue(online.referenceObjects.first().direction.showsIn(1))
        assertTrue(!online.referenceObjects.first().direction.showsIn(-1))
        assertTrue(online.referenceObjects.last().direction.showsIn(-1))
        assertTrue(online.permanentSpeeds.isEmpty() && online.brakeTests.isEmpty() && online.crossings.isEmpty())
        api.offline = true
        assertEquals(online.referenceObjects, assertNotNull(SectionProfileRepository(api, cache).cached("s1")).referenceObjects)
        val reversed = assertNotNull(VirtualSection.compose(
            listOf(EdgeTraversal(GraphEdge("e", online.id, 0.0, 2.0, "a", "b", 2.0), 2.0, 0.0)),
            mapOf(online.id to online),
        ))
        assertEquals(listOf(0.5, 1.5), reversed.referenceObjects.map { it.km })
        assertEquals(listOf(SectionReferenceDirection.BOTH, SectionReferenceDirection.REVERSE),
            reversed.referenceObjects.map { it.direction })
    }

    @Test
    fun published_reference_track_is_not_inferred_from_default_or_direction() = runBlocking {
        // This fixture was encoded by the backend's public SectionResponse schema;
        // it contains the actual type and casing of both optional reference fields.
        val payload = assertNotNull(javaClass.getResourceAsStream("/advisor-reference-public.json"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val format = Json { ignoreUnknownKeys = true }
        val api = ProfileApi().apply { publicSection = format.decodeFromString<AdvisorSectionDto>(payload) }
        val cache = MemProfileCache()
        val published = assertNotNull(SectionProfileRepository(api, cache).section("s1"))
        val (ktsm, neutral, unspecified) = published.referenceObjects
        assertEquals("2", ktsm.trackLabel)
        assertEquals("1", neutral.trackLabel)
        assertNull(unspecified.trackLabel)
        // Base/default track "1" or no explicit selection doesn't confirm path "2".
        assertTrue(!ktsm.isVisibleOn(published, 1, null))
        assertTrue(!ktsm.isVisibleOn(published, 1, "1"))
        assertTrue(ktsm.isVisibleOn(published, 1, "2"))
        assertTrue(!ktsm.isVisibleOn(published, -1, "2"))
        // This exact kilometer is on one physical track. Remote earlier multi-track
        // selection doesn't prevent unambiguous single-track display.
        assertTrue(neutral.isVisibleOn(published, 1, null))
        assertTrue(neutral.isVisibleOn(published, -1, "2"))
        assertTrue(unspecified.isVisibleOn(published, 1, null))
        assertTrue(!ktsm.isVisibleOn(published.copy(trackRanges = emptyList()), 1, "2"))
        api.offline = true
        assertEquals(published.referenceObjects, assertNotNull(SectionProfileRepository(api, cache).cached("s1")).referenceObjects)
        val reversed = assertNotNull(VirtualSection.compose(
            listOf(EdgeTraversal(GraphEdge("e", published.id, 0.0, 2.0, "a", "b", 2.0), 2.0, 0.0)),
            mapOf(published.id to published),
        ))
        val reversedKtsm = reversed.referenceObjects.single { it.label == "КТСМ-1" }
        assertEquals(1.5, reversedKtsm.km)
        assertEquals("2", reversedKtsm.trackLabel)
        assertTrue(reversedKtsm.isVisibleOn(reversed, -1, "2"))
        assertTrue(!reversedKtsm.isVisibleOn(reversed, 1, "2"))
    }

    @Test
    fun old_or_malformed_reference_field_does_not_break_profile() = runBlocking {
        val api = ProfileApi()
        assertTrue(assertNotNull(SectionProfileRepository(api, MemProfileCache()).section("s1")).referenceObjects.isEmpty())
        api.referenceObjects = Json.parseToJsonElement("""{"km":1,"kind":"ktsm"}""")
        assertTrue(assertNotNull(SectionProfileRepository(api, MemProfileCache()).section("s1")).referenceObjects.isEmpty())
    }

    @Test
    fun loads_signal_directions_at_mark_boundaries_online_and_from_cache() = runBlocking {
        val api = ProfileApi().apply {
            kmMarks = listOf(
                AdvisorKmMarkDto(1.5, 101.5, 1, evenAxisDir = -1),
                AdvisorKmMarkDto(0.0, 100.0, 1, evenAxisDir = 1),
                AdvisorKmMarkDto(1.0, 101.0, 1),
            )
        }
        val cache = MemProfileCache()
        val expected = listOf(
            SignalDirectionRange(0.0, 1.0, 1),
            SignalDirectionRange(1.5, 2.0, -1),
        )

        val online = assertNotNull(SectionProfileRepository(api, cache).section("s1"))
        assertEquals(expected, online.signalDirections)

        api.offline = true
        val offline = assertNotNull(SectionProfileRepository(api, cache).cached("s1"))
        assertEquals(expected, offline.signalDirections)
    }

    @Test
    fun openProfileRefreshFetchesFreshDataWithTheSameCachedVersion() = runBlocking {
        val api = ProfileApi()
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.section("s1")

        assertEquals(OfflineDownloadResult.OK, repo.refreshSection("s1", {
            error("Неизменившаяся ось не требует карты")
        }, { error("Нет новой карты") }))
        assertEquals(2, api.sectionCalls)

        api.failNetwork = true
        assertEquals(OfflineDownloadResult.FAILED, repo.refreshSection("s1", { true }, {}))
        assertEquals("h1", repo.cached("s1")?.axisHash)

        api.failNetwork = false
        assertEquals(OfflineDownloadResult.OK, repo.refreshSection("s1", { true }, {}))
        assertEquals(4, api.sectionCalls)
    }

    @Test
    fun openProfileRefreshReplacesAnOfflineAxisOnlyAfterItsMapIsReady() = runBlocking {
        val api = ProfileApi()
        val cache = MemProfileCache()
        val repo = SectionProfileRepository(api, cache, hasOfflineMap = { true })
        repo.section("s1")
        api.axisHash = "new-axis"
        api.updatedAt = 3000.0

        assertEquals(OfflineDownloadResult.FAILED, repo.refreshSection("s1", {
            assertEquals("new-axis", it.axisHash)
            assertEquals("h1", repo.cached("s1")?.axisHash)
            false
        }, { error("Карта ещё не готова") }))
        assertEquals("h1", repo.cached("s1")?.axisHash)

        assertEquals(OfflineDownloadResult.OK, repo.refreshSection("s1", { true }, {
            assertEquals("new-axis", repo.cached("s1")?.axisHash)
        }))
        assertEquals("new-axis", SectionProfileRepository(api, cache).cached("s1")?.axisHash)
    }

    @Test
    fun forced_summary_refresh_bypasses_the_five_minute_gate() = runBlocking {
        val api = ProfileApi()
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries()
        api.updatedAt = 2000.0

        // Индекс только что загружен - обычный refresh пятиминутным гейтом сервер не спрашивает.
        assertEquals(1000L, repo.summaries(refresh = true).first { it.id == "s1" }.updatedAt)
        // Открытие профиля пути спрашивает список принудительно: правка автора участка видна сразу.
        assertEquals(2000L, repo.summaries(refresh = true, forceRefresh = true).first { it.id == "s1" }.updatedAt)
        assertEquals(2, api.sectionsCalls)
    }

    @Test
    fun downloads_once_then_uses_cache_until_updatedAt_changes() = runBlocking {
        val api = ProfileApi()
        val cache = MemProfileCache()
        val repo = SectionProfileRepository(api, cache)
        val first = repo.section("s1")
        assertNotNull(first)
        assertEquals(100.0, first.kmMarks[0].kmAbs)
        repo.section("s1")
        assertEquals(1, api.sectionCalls)

        // Новый процесс: память пуста, диск и список те же - сеть за участком не нужна.
        val again = SectionProfileRepository(api, cache)
        assertNotNull(again.section("s1"))
        assertEquals(1, api.sectionCalls)

        api.updatedAt = 2000.0
        val updated = SectionProfileRepository(api, cache)
        updated.section("s1")
        assertEquals(2, api.sectionCalls)
    }

    @Test
    fun works_offline_from_cache_and_empty_without_cache() = runBlocking {
        val api = ProfileApi()
        val cache = MemProfileCache()
        SectionProfileRepository(api, cache).apply { section("s1"); summaries() }
        api.offline = true
        val offline = SectionProfileRepository(api, cache)
        assertEquals(2, offline.summaries().size)
        assertTrue(offline.section("s1")!!.hasProfile)
        assertEquals(1, offline.allSections().size)

        val empty = SectionProfileRepository(api, MemProfileCache())
        assertEquals(0, empty.summaries().size)
        assertNull(empty.section("s1"))
    }

    @Test
    fun near_loads_only_close_sections_when_server_gives_bbox() = runBlocking {
        val api = ProfileApi().apply { withBox = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries()
        val near = repo.sectionsNear(55.01, 37.0)
        assertEquals(listOf("s1"), near.map { it.id })
        assertEquals(null, api.sectionCallsById["s2"])
        assertEquals(55.0, repo.summaries(refresh = false).first().box!!.minLat)
    }

    @Test
    fun near_falls_back_to_all_sections_for_old_server() = runBlocking {
        val api = ProfileApi().apply { withBox = false }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries()
        assertEquals(setOf("s1", "s2"), repo.sectionsNear(55.01, 37.0).map { it.id }.toSet())
    }

    @Test
    fun near_with_download_limit_prioritizes_newer_section_with_same_bounds_distance() = runBlocking {
        val api = ProfileApi().apply { withBox = true; sameBox = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries()
        assertEquals(listOf("s2"), repo.sectionsNear(55.01, 37.0, limit = 1).map { it.id })
        assertEquals(mapOf("s2" to 1), api.sectionCallsById)
    }

    @Test
    fun near_does_not_download_sections_without_geometry() = runBlocking {
        val api = ProfileApi().apply { withBox = false; withEmptySection = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries()
        repo.sectionsNear(55.01, 37.0)
        repo.sectionsNear(55.01, 37.0)
        assertEquals(null, api.sectionCallsById["s3"])
    }

    @Test
    fun pauses_downloads_after_rate_limit() = runBlocking {
        val api = ProfileApi().apply { rateLimit = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries()
        assertEquals(null, repo.section("s1", refresh = false))
        assertEquals(true, repo.rateLimited)
        // Сервер снова отвечает, но пауза держится: запроса к нему быть не должно.
        api.rateLimit = false
        assertEquals(null, repo.section("s1", refresh = false))
        assertEquals(0, api.sectionCalls)
    }

    @Test
    fun near_redownloads_section_changed_on_server() = runBlocking {
        val api = ProfileApi().apply { withBox = true }
        val cache = MemProfileCache()
        SectionProfileRepository(api, cache).apply { summaries(); sectionsNear(55.01, 37.0) }
        assertEquals(1, api.sectionCallsById["s1"])

        // Автор дополнил участок: updatedAt вырос. Карта берёт оси через sectionsNear - старый кэш отдавать нельзя.
        api.updatedAt = 2000.0
        val repo = SectionProfileRepository(api, cache)
        repo.summaries()
        repo.sectionsNear(55.01, 37.0)
        assertEquals(2, api.sectionCallsById["s1"])
        repo.sectionsNear(55.01, 37.0)
        assertEquals(2, api.sectionCallsById["s1"])
    }

    @Test
    fun syncAll_updates_only_saved_sections_and_reports_network() = runBlocking {
        val api = ProfileApi()
        val cache = MemProfileCache()
        SectionProfileRepository(api, cache).section("s1")
        assertEquals(1, api.sectionCallsById["s1"])

        // Ничего не менялось - ничего не качаем; чужие (не сохранённые) участки не качаем никогда.
        assertTrue(SectionProfileRepository(api, cache).syncAll())
        assertEquals(1, api.sectionCallsById["s1"])
        assertNull(api.sectionCallsById["s2"])

        api.updatedAt = 3000.0
        assertTrue(SectionProfileRepository(api, cache).syncAll())
        assertEquals(2, api.sectionCallsById["s1"])
        assertNull(api.sectionCallsById["s2"])

        api.offline = true
        assertEquals(false, SectionProfileRepository(api, cache).syncAll())
    }

    @Test
    fun sync_refreshes_downloaded_profiles_without_touching_automatic_cache() = runBlocking {
        val api = ProfileApi()
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.section("s1")
        repo.section("s2")

        api.updatedAt = 3000.0
        val committed = mutableListOf<String>()
        assertTrue(repo.syncAll(downloadedIds = setOf("s1"), commitMap = { committed.add(it.id) }))
        assertEquals(listOf("s1"), committed)
        assertEquals(3000.0, repo.offlineSections().getValue("s1").updatedAt)
        assertEquals(1000.0, repo.offlineSections().getValue("s2").updatedAt)
        assertEquals(1, api.sectionCallsById["s2"])
    }

    @Test
    fun sync_repairs_missing_map_even_when_profile_version_is_current() = runBlocking {
        val api = ProfileApi()
        val repo = SectionProfileRepository(api, MemProfileCache())
        assertNotNull(repo.section("s1"))
        val mapVersions = mutableListOf<String>()

        assertTrue(repo.syncAll(
            downloadedIds = setOf("s1"),
            prepareMap = {
                assertEquals("s1", it.id)
                assertEquals("h1", it.axisHash)
                true
            },
            commitMap = { mapVersions.add(it.axisHash) },
        ))
        assertEquals(listOf("h1"), mapVersions)
        assertEquals(1, api.sectionCalls)
    }

    @Test
    fun sync_keeps_previous_axis_until_its_replacement_map_is_ready() = runBlocking {
        val api = ProfileApi()
        val cache = MemProfileCache()
        val repo = SectionProfileRepository(api, cache, hasOfflineMap = { true })
        repo.section("s1")
        api.updatedAt = 3000.0
        api.axisHash = "new-axis"

        assertTrue(repo.syncAll(downloadedIds = setOf("s1"), prepareMap = {
            assertEquals("new-axis", it.axisHash)
            assertEquals("h1", repo.cached("s1")?.axisHash)
            false
        }))
        assertEquals("h1", repo.section("s1")?.axisHash)
        assertEquals("h1", SectionProfileRepository(api, cache).cached("s1")?.axisHash)

        assertTrue(repo.syncAll(downloadedIds = setOf("s1"), commitMap = {
            assertEquals("new-axis", repo.cached("s1")?.axisHash)
        }))
        assertEquals("new-axis", SectionProfileRepository(api, cache).cached("s1")?.axisHash)
    }

    @Test
    fun publishedSharedSegmentChangeMakesBothCachedRoutesEligibleForProfileRefresh() = runBlocking {
        val api = ProfileApi()
        val cache = MemProfileCache()
        val original = SectionProfileRepository(api, cache)
        val routes = listOf("s1", "s2")
        for (id in routes) assertNotNull(original.section(id))

        api.updatedAt = 3000.0
        api.kmMarks = listOf(AdvisorKmMarkDto(0.0, 100.2, 1))
        val repo = SectionProfileRepository(api, cache, hasOfflineMap = { true })
        val published = repo.summaries(refresh = true).associateBy { it.id }
        val cached = repo.offlineSections()
        for (id in routes) {
            assertTrue(published.getValue(id).updatedAt.toDouble() > cached.getValue(id).updatedAt)
            assertEquals(100.0, repo.cached(id)?.kmMarks?.single()?.kmAbs)
        }

        api.failNetwork = true
        assertEquals(OfflineDownloadResult.FAILED, repo.refreshSection("s1", { true }, {}))
        assertEquals(1000.0, repo.offlineSections().getValue("s1").updatedAt)
        api.failNetwork = false
        assertEquals(OfflineDownloadResult.OK, repo.refreshSection("s1", {
            error("Километраж изменился, ось и карта прежние")
        }, { error("Карту не нужно заменять") }))

        val after = repo.offlineSections()
        assertEquals(published.getValue("s1").updatedAt.toDouble(), after.getValue("s1").updatedAt)
        assertTrue(published.getValue("s2").updatedAt.toDouble() > after.getValue("s2").updatedAt)
        api.offline = true
        val reopened = SectionProfileRepository(api, cache)
        assertEquals(100.2, reopened.cached("s1")?.kmMarks?.single()?.kmAbs)
        assertEquals(100.0, reopened.cached("s2")?.kmMarks?.single()?.kmAbs)
    }

    @Test
    fun coverageKeepsProfilesOnBothSidesOfAnUnmeasuredGapAndLoadsTheirOwnerOnce() = runBlocking {
        val source = ProfileApi()
        val steps = listOf(AdvisorGraphTraversalDto(AdvisorGraphEdgeDto("e", "s1", toKm = 2.0), endKm = 2.0))
        val api = object : AdvisorApi by source {
            override suspend fun routeCoverage(stops: List<String>) = AdvisorRouteCoverageDto(listOf(
                AdvisorRouteSpanDto("А", "Б", "covered", steps),
                AdvisorRouteSpanDto("Б", "В", "no_data"),
                AdvisorRouteSpanDto("В", "Г", "covered", steps),
            ))
        }
        val repo = SectionProfileRepository(api, MemProfileCache())
        val stops = listOf("А", "Б", "В", "Г")
        val (first, gap, last) = assertNotNull(repo.routeCoverage(stops))
        assertEquals(2.0, first.profile?.lengthKm)
        assertEquals(2.0, last.profile?.lengthKm)
        assertEquals("Б", gap.fromStation)
        assertEquals("В", gap.toStation)
        assertEquals(false, gap.hasPublishedPath)
        assertNull(gap.profile)
        assertEquals(1, source.sectionCallsById["s1"])
        assertEquals(mapOf("s1" to 1000L), first.ownerVersions)
        assertEquals(first.ownerVersions, last.ownerVersions)
        assertTrue(gap.ownerVersions.isEmpty())

        source.updatedAt = 2000.0
        source.kmMarks = listOf(AdvisorKmMarkDto(0.0, 150.0, 1))
        source.failNetwork = true
        assertEquals(OfflineDownloadResult.FAILED, repo.refreshSection("s1", { true }, {}))
        val unchanged = assertNotNull(repo.routeCoverage(stops)).first()
        assertEquals(first.ownerVersions, unchanged.ownerVersions)
        assertEquals(first.profile?.kmMarks, unchanged.profile?.kmMarks)

        source.failNetwork = false
        assertEquals(OfflineDownloadResult.OK, repo.refreshSection("s1", { true }, {}))
        val (updatedFirst, stillGap, updatedLast) = assertNotNull(repo.routeCoverage(stops))
        assertEquals(mapOf("s1" to 2000L), updatedFirst.ownerVersions)
        assertEquals(updatedFirst.ownerVersions, updatedLast.ownerVersions)
        assertEquals(gap, stillGap)
        assertEquals(150.0, updatedFirst.profile?.kmMarks?.first()?.kmAbs)
        assertEquals(150.0, updatedLast.profile?.kmMarks?.first()?.kmAbs)
        assertEquals(100.0, first.profile?.kmMarks?.first()?.kmAbs)

        source.failNetwork = true
        val retry = assertNotNull(SectionProfileRepository(api, MemProfileCache()).routeCoverage(stops))
        assertTrue(retry.first().hasPublishedPath)
        assertNull(retry.first().profile)
    }

    @Test
    fun explicitGraphRefreshUsesPublishedGeometryAndDoesNotFallBackAfterFailure() = runBlocking {
        var version = "old"
        var offline = false
        val api = object : AdvisorApi by ProfileApi() {
            override suspend fun graph(): AdvisorGraphDto {
                if (offline) throw IOException("offline")
                return AdvisorGraphDto(
                    version = version,
                    edges = listOf(AdvisorGraphEdgeDto("e", "s1", toKm = 2.0)),
                )
            }
        }
        val repo = SectionProfileRepository(api, MemProfileCache())
        assertEquals("old", repo.graph()?.version)
        version = "new"
        assertEquals("old", repo.graph()?.version)
        assertEquals("new", repo.graph(forceRefresh = true)?.version)
        offline = true
        assertNull(repo.graph(forceRefresh = true))
        assertEquals("new", repo.graph(refresh = false)?.version)
    }

    @Test
    fun coverageSplitsLongLegAtSharedStopAndDoesNotMixDifferentGraphVersions() = runBlocking {
        val requests = mutableListOf<List<String>>()
        var changed = false
        val api = object : AdvisorApi by ProfileApi() {
            override suspend fun routeCoverage(stops: List<String>): AdvisorRouteCoverageDto {
                requests += stops
                val version = if (changed && stops.first() != "Станция 1") "new" else "original"
                return AdvisorRouteCoverageDto(stops.zipWithNext { a, b -> AdvisorRouteSpanDto(a, b, "no_data") }, version)
            }
        }
        val stops = (1..22).map { "Станция $it" }
        val repo = SectionProfileRepository(api, MemProfileCache())
        val spans = assertNotNull(repo.routeCoverage(stops))
        assertEquals(stops.zipWithNext(), spans.map { it.fromStation to it.toStation })
        assertEquals(listOf(stops.take(16), stops.drop(15)), requests)
        changed = true
        assertNull(repo.routeCoverage(stops))
    }

    @Test
    fun device_rejection_pauses_downloads_and_sets_flag() = runBlocking {
        val api = ProfileApi().apply { deviceReject = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        assertNull(repo.section("s1"))
        assertTrue(repo.deviceRejected)
        assertNull(repo.section("s2"))
        // Вторая загрузка (другой участок) сеть уже не трогает: пауза на отказ устройства.
        assertEquals(1, api.sectionCalls)
    }

    @Test
    fun network_failure_backs_off_per_section() = runBlocking {
        val api = ProfileApi().apply { failNetwork = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repeat(5) { assertNull(repo.section("s1")) }
        assertEquals(1, api.sectionCalls)
        // Другой участок не заблокирован сбоем первого.
        assertNull(repo.section("s2"))
        assertEquals(2, api.sectionCalls)
    }

    @Test
    fun index_refresh_is_throttled() = runBlocking {
        val api = ProfileApi()
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries(refresh = true)
        repo.summaries(refresh = true)
        repo.summaries(refresh = true)
        assertEquals(1, api.sectionsCalls)
    }

    @Test
    fun offline_download_saves_reports_and_removes() = runBlocking {
        val api = ProfileApi()
        val cache = MemProfileCache()
        val repo = SectionProfileRepository(api, cache)
        repo.summaries(refresh = true)
        assertTrue(repo.offlineSections().isEmpty())
        assertEquals(OfflineDownloadResult.OK, repo.downloadForOffline("s1"))
        val info = repo.offlineSections()["s1"]
        assertNotNull(info)
        assertEquals(1000.0, info.updatedAt)
        assertTrue(info.bytes > 0)
        // Повторная явная загрузка уже сохранённого участка сеть не трогает (версия та же).
        assertEquals(OfflineDownloadResult.OK, repo.downloadForOffline("s1"))
        assertEquals(1, api.sectionCalls)
        repo.removeOffline("s1")
        assertTrue(repo.offlineSections().isEmpty())
    }

    @Test
    fun offline_download_ignores_previous_backoff_and_reports_device_rejection() = runBlocking {
        val api = ProfileApi().apply { failNetwork = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries(refresh = true)
        assertEquals(OfflineDownloadResult.FAILED, repo.downloadForOffline("s1"))
        // Обычная загрузка теперь в задержке, а явная - нет: пользователь нажал сам.
        assertNull(repo.section("s1"))
        api.failNetwork = false
        assertEquals(OfflineDownloadResult.OK, repo.downloadForOffline("s1"))
        api.deviceReject = true
        assertEquals(OfflineDownloadResult.DEVICE_REJECTED, repo.downloadForOffline("s2"))
    }

    @Test
    fun offline_download_reports_rate_limit() = runBlocking {
        val api = ProfileApi().apply { rateLimit = true }
        val repo = SectionProfileRepository(api, MemProfileCache())
        repo.summaries(refresh = true)
        assertEquals(OfflineDownloadResult.RATE_LIMITED, repo.downloadForOffline("s1"))
    }
}
