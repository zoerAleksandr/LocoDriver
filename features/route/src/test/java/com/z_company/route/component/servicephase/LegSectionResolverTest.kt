package com.z_company.route.component.servicephase

import com.z_company.domain.track.FlatMetric
import com.z_company.domain.track.TrainLeg
import com.z_company.domain.util.TrainMapStop
import com.z_company.repository.remote_rest.tracks.AdvisorApi
import com.z_company.repository.remote_rest.tracks.AdvisorElementDto
import com.z_company.repository.remote_rest.tracks.AdvisorGeoPointDto
import com.z_company.repository.remote_rest.tracks.AdvisorGraphDto
import com.z_company.repository.remote_rest.tracks.AdvisorGraphPathDto
import com.z_company.repository.remote_rest.tracks.AdvisorKmMarkDto
import com.z_company.repository.remote_rest.tracks.AdvisorSectionDto
import com.z_company.repository.remote_rest.tracks.AdvisorSectionSummaryDto
import com.z_company.repository.remote_rest.tracks.AdvisorStationDto
import com.z_company.repository.remote_rest.tracks.AltitudeContribRequest
import com.z_company.repository.remote_rest.tracks.SectionProfileCache
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.repository.remote_rest.tracks.TripUploadRequestDto
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Плечо «Веймарн — Лужская» - общая голова трёх опубликованных участков (как на сервере). Список сервера отсортирован по названию:
 * «Лужская — Будогощь» (сохранён 2-го числа), «Лужская — Волховстрой» (4-го), «Лужская — Луга» (3-го).
 */
class LegSectionResolverTest {
    private val leg = TrainLeg(
        "Веймарн", "Лужская",
        listOf(stop("Веймарн", VEYMARN_KM), stop("Котлы-2", KOTLY_KM), stop("Лужская", 0.0)),
    )

    @Test fun theMostRecentlySavedSectionIsTheLegSection() = runBlocking {
        val f = fixture()
        assertEquals("c", f.resolver.section(leg)?.id)
        assertEquals(listOf("c"), f.api.downloads)
        // В лог устройства - какой участок взят и почему (без координат).
        assertEquals(1, f.logs.size)
        assertTrue(f.logs.single().startsWith("«Веймарн — Лужская»: c «Лужская — Волховстрой» (самый свежий; кандидатов 3; сохранён "))
    }

    @Test fun sectionEditedInTheCabinetBecomesTheLegSection() = runBlocking {
        val f = fixture()
        assertEquals("c", f.resolver.section(leg)?.id)

        // В кабинете сохранили «Лужская — Луга» - она теперь самая свежая. Приложение обновило список участков.
        f.api.edited("b", savedAt = 9.0)
        // Приложение обновило список участков с сервера (как при открытии карты; в работающем приложении - не чаще,
        // чем раз в 5 минут) - плечо берёт только что сохранённый участок.
        val repo = SectionProfileRepository(f.api, f.cache)
        repo.summaries(refresh = true)
        assertEquals("b", LegSectionResolver(repo, log = f.logs::add).section(leg)?.id)
    }

    @Test fun exactSectionWinsOverAFresherContainingOne() = runBlocking {
        val f = fixture()
        f.api.publish(summary("w", "Веймарн — Лужская", "Веймарн", "Лужская", savedAt = 0.5), section("w", "Веймарн — Лужская", "Веймарн", "Лужская", 0.5))

        assertEquals("w", f.resolver.section(leg)?.id)
        assertTrue(f.logs.last().contains("(совпадает с плечом;"))
    }

    @Test fun endStationMissingFromEverySectionIsFoundByItsPointAndTheFreshestWins() = runBlocking {
        val f = fixture()
        // «Лужская — Волосово»: Волосова нет в списке станций ни одного участка, но оси всех трёх через него проходят.
        val volosovo = TrainLeg(
            "Лужская", "Волосово",
            listOf(stop("Лужская", 0.0), stop("Волосово", 80.0)),
        )

        assertEquals("c", f.resolver.section(volosovo)?.id)
        assertTrue(f.logs.last().contains("«Лужская — Волосово»: c «Лужская — Волховстрой» (лучший по станциям плеча; кандидатов 3;"))
    }

    @Test fun offlineOnlySavedSectionsAreUsed() = runBlocking {
        val f = fixture()
        f.repo.section("a")
        val before = f.api.downloads.size
        f.api.online = false

        // Самый свежий не скачан, сети нет - берётся тот, что есть на телефоне.
        assertEquals("a", f.resolver.section(leg)?.id)
        assertEquals(before, f.api.downloads.size)
    }

    @Test fun offlineWithoutSavedSectionsGivesNothing() = runBlocking {
        val f = fixture(online = false)
        assertNull(f.resolver.section(leg))
    }

    @Test fun sameStationOrNoLegGivesNothing() = runBlocking {
        val f = fixture()
        assertNull(f.resolver.section(TrainLeg("Лужская", "Лужская")))
        assertNull(f.resolver.section(TrainLeg("", "Лужская")))
        assertTrue(f.api.downloads.isEmpty())
    }

    private class Fixture(
        val api: FakeApi, val repo: SectionProfileRepository, val cache: MemoryCache,
        val logs: MutableList<String>, val resolver: LegSectionResolver,
    )

    private fun fixture(online: Boolean = true): Fixture {
        val api = api().also { it.online = online }
        val cache = MemoryCache()
        val repo = SectionProfileRepository(api, cache)
        val logs = mutableListOf<String>()
        return Fixture(api, repo, cache, logs, LegSectionResolver(repo, log = logs::add))
    }

    private fun api(): FakeApi = FakeApi().apply {
        publish(summary("a", "Лужская — Будогощь", "Лужская", "Будогощь", savedAt = 2.0), section("a", "Лужская — Будогощь", "Лужская", "Будогощь", 2.0))
        publish(summary("c", "Лужская — Волховстрой", "Лужская", "Волховстрой I", savedAt = 4.0), section("c", "Лужская — Волховстрой", "Лужская", "Волховстрой I", 4.0))
        publish(summary("b", "Лужская — Луга", "Лужская", "Луга", savedAt = 3.0), section("b", "Лужская — Луга", "Лужская", "Луга", 3.0))
    }

    /**
     * Сервер: список участков (в порядке названия) и участки по id; считает загрузки, умеет «отключать сеть» и «сохранять участок
     * в кабинете» - у него меняется дата сохранения в списке и в самом участке.
     */
    private class FakeApi : AdvisorApi {
        val summaries = mutableListOf<AdvisorSectionSummaryDto>()
        val sections = mutableMapOf<String, AdvisorSectionDto>()
        val downloads = mutableListOf<String>()
        var online = true

        fun publish(summary: AdvisorSectionSummaryDto, section: AdvisorSectionDto) {
            summaries += summary
            sections[section.id] = section
        }

        fun edited(id: String, savedAt: Double) {
            val i = summaries.indexOfFirst { it.id == id }
            summaries[i] = summaries[i].copy(updatedAt = savedAt)
            sections[id] = sections.getValue(id).copy(updatedAt = savedAt)
        }

        override suspend fun sections() = summaries.sortedBy { it.name }
        override suspend fun section(id: String): AdvisorSectionDto {
            if (!online) throw IOException("offline")
            downloads += id
            return sections.getValue(id)
        }

        override suspend fun graph() = AdvisorGraphDto()
        override suspend fun graphPath(fromStation: String, toStation: String) = AdvisorGraphPathDto()
        override suspend fun postAltitudeContrib(token: String, body: AltitudeContribRequest): Nothing = error("Unused")
        override suspend fun postTrip(token: String, body: TripUploadRequestDto): Nothing = error("Unused")
    }

    private class MemoryCache : SectionProfileCache {
        var index: String? = null
        val map = mutableMapOf<String, String>()
        override fun loadIndex() = index
        override fun saveIndex(text: String) { index = text }
        override fun load(sectionId: String) = map[sectionId]
        override fun save(sectionId: String, text: String) { map[sectionId] = text }
        override fun retain(keepIds: Set<String>) { map.keys.retainAll(keepIds) }
        override fun cachedIds() = map.keys.toSet()
    }

    private companion object {
        const val LAT = 60.0
        const val LON = 28.0
        const val VEYMARN_KM = 39.696
        const val KOTLY_KM = 12.693
        fun lat(km: Double) = LAT - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
        fun stop(name: String, km: Double) = TrainMapStop(name, lat(km), LON)

        /** Участок по прямой оси вдоль меридиана: Лужская - 0 км, Котлы-2 и Веймарн - как на сервере. */
        fun section(id: String, name: String, from: String, to: String, updatedAt: Double) = AdvisorSectionDto(
            id = id, axisHash = "hash-$id", name = name, fromStation = from, toStation = to, lengthKm = 100.0, updatedAt = updatedAt,
            geometry = (0..100).map { AdvisorGeoPointDto(it.toDouble(), lat(it.toDouble()), LON) },
            stations = listOf(
                AdvisorStationDto(0.0, from), AdvisorStationDto(KOTLY_KM, "Котлы-2"),
                AdvisorStationDto(VEYMARN_KM, "Веймарн"), AdvisorStationDto(100.0, to),
            ),
            elements = listOf(AdvisorElementDto(0.0, 100.0)),
            kmMarks = listOf(AdvisorKmMarkDto(0.0, 100.0)),
        )

        fun summary(id: String, name: String, from: String, to: String, savedAt: Double) = AdvisorSectionSummaryDto(
            id = id, hasGeometry = true, axisHash = "hash-$id", name = name, fromStation = from, toStation = to,
            lengthKm = 100.0, elementsCount = 1, updatedAt = savedAt, bbox = listOf(lat(100.0), LON, lat(0.0), LON),
        )
    }
}
