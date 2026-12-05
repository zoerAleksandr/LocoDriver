package com.z_company.route.component.servicephase

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.domain.track.InMemoryRestrictionJournalStore
import com.z_company.domain.track.FlatMetric
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.TrainLeg
import com.z_company.domain.track.WarningType
import com.z_company.domain.util.GeoFix
import com.z_company.domain.util.TrainMapStop
import com.z_company.repository.remote_rest.RemoteRestClient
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Сценарий с сервера: плечо «Веймарн — Лужская» лежит в двух участках с общей осью - «Лужская — Будогощь» (сохранён в кабинете
 * позже) и «Лужская — Луга». Предупреждения добавлены в «Поезде» на второй участок, а профиль строится на участке плеча.
 */
@RunWith(AndroidJUnit4::class)
class LegSectionProfileTest {
    @Test
    fun profileIsBuiltOnLegSectionAndItsWarningsAreVisibleWhateverSectionTheyWereAddedOn() = withModel { model, journal, _ ->
        await("участок плеча определён и на нём построен профиль") { model.legSectionId == BUDOGOSHCH && model.section?.id == BUDOGOSHCH }
        assertEquals("Плечо: Веймарн — Лужская", model.profileTitle)

        // Обе записи поезда (лежат на другом участке того же плеча) - на профиле и, значит, в озвучке участка плеча.
        await("записи поезда видны на участке плеча") { model.activeWarnings.map { it.warning.id }.toSet() == setOf("planned", "passed") }
        assertEquals(12.5, model.activeWarnings.first { it.warning.id == "planned" }.fromKm, 1e-6)

        // Ещё не проследованная запись переносится на участок плеча - с теми же километрами.
        await("не проследованная запись перенесена") { entry(journal, "planned").sectionId == BUDOGOSHCH }
        assertEquals(112.5, entry(journal, "planned").startAbsKm)
        assertEquals(12.5, entry(journal, "planned").startRelKm, 1e-6)
        // По проследованной уже есть данные: она остаётся на своём участке (её ведёт фоновая запись), на профиле - в том же месте.
        assertEquals(LUGA, entry(journal, "passed").sectionId)
        assertTrue(model.activeWarnings.any { it.warning.id == "passed" })

        // Прошлые записи этого плеча с другого участка - среди прошлых; применяются уже на участок плеча.
        await("прошлые записи соседнего участка в списке прошлых") { model.pastWarnings.any { it.id == "past" } }
        model.activatePast("past")
        await("прошлая запись применена") { journal.forTrain(TRAIN).any { it.warningId == "past" } }
        assertEquals(BUDOGOSHCH, entry(journal, "past").sectionId)
        assertTrue(model.pastWarnings.none { it.id == "past" })
    }

    @Test
    fun choosingAnotherSectionIsOnlyAViewAndAutoReturnsToTheLegSection() = withModel { model, journal, historyStore ->
        await("участок плеча определён и профиль обрезан по плечу") { model.legSectionId == BUDOGOSHCH && model.live?.legAxisRange != null }
        assertEquals("Плечо: Веймарн — Лужская", model.profileTitle)

        // «Сменить» - посмотреть другой участок с той же линией: он открывается ЦЕЛИКОМ, под своим именем (обрезка по плечу -
        // только у автоматически определённого участка); участок плеча и ДУ-61 поезда остаются на своём участке.
        model.choose(LUGA)
        await("показан выбранный участок") { model.section?.id == LUGA }
        assertNull(model.live?.legAxisRange)
        assertNull(model.profileTitle)
        assertEquals(true, model.fitsLeg)
        assertEquals(BUDOGOSHCH, model.legSectionId)
        await("не проследованная запись перенесена на участок плеча") { entry(journal, "planned").sectionId == BUDOGOSHCH }

        // «Подбирать по плечу» возвращает к участку плеча - снова обрезанному по плечу.
        model.useAuto()
        assertNull(model.manualId)
        assertEquals(BUDOGOSHCH, model.section?.id)
        assertEquals(39.696, model.live?.legAxisRange?.endInclusive ?: 0.0, 1e-6)
        assertEquals("Плечо: Веймарн — Лужская", model.profileTitle)
        assertTrue(historyStore.loadAll(BUDOGOSHCH).any { it.id == "planned" })
    }

    @Test
    fun legEqualToAWholeSectionIsStillTitledAsTheLeg() = withModel(leg = TrainLeg("Лужская", "Луга"), stops = FULL_LUGA_STOPS) { model, _, _ ->
        await("построен профиль плеча, совпадающего с участком") { model.legSectionId == LUGA && model.section?.id == LUGA }
        // Плечо занимает весь участок - в шапке всё равно плечо, а не название участка.
        assertEquals("Плечо: Лужская — Луга", model.profileTitle)
    }

    @Test
    fun legEndingAtAStationMissingFromTheSectionIsStillTheLeg() = withModel(
        leg = TrainLeg("Лужская", "Волосово"), stops = VOLOSOVO_STOPS, api = FakeApi(budogoshchAside = true),
    ) { model, _, _ ->
        await("построен профиль плеча") { model.legSectionId == LUGA && model.section?.id == LUGA }
        // Волосова нет в списке станций участка «Лужская — Луга», ось через него проходит: плечо узнаётся по координатам станции.
        assertEquals("Плечо: Лужская — Волосово", model.profileTitle)
        assertEquals(true, model.fitsLeg)
        // Профиль обрезан по плечу - до Волосова, а не до Луги.
        assertEquals(80.0, model.live?.legAxisRange?.endInclusive ?: 0.0, 1e-6)
    }

    @Test
    fun legKnownOnlyByCoordinatesReplacesTheSectionGpsPickedFirst() = withModel(
        leg = TrainLeg("", ""), stops = emptyList(), api = FakeApi(lugaSavedAt = 3.0, slowLugaMs = 3_000),
        journalEntries = false, history = false,
    ) { model, _, _ ->
        // Поезд уже едет, плеча нет: GPS показал участок с общей осью - «Лужская — Будогощь» (без путей). Сценарий с эмулятора.
        model.choose(BUDOGOSHCH)
        await("участок загружен") { model.warningSection(BUDOGOSHCH) != null }
        model.useAuto()
        model.onFix(GeoFix(lat(20.0), LON, 5f), speedKmh = 0.0, timeMs = System.currentTimeMillis())
        await("профиль построен по положению") { model.section?.id == BUDOGOSHCH }

        // Задано плечо, которое на участке узнаётся только по координатам; самый свежий участок - «Лужская — Луга» (грузится медленно).
        model.legEnds = "Веймарн" to "Волосово"
        model.stopPoints = VOLOSOVO_STOPS.drop(2)
        model.stopNames = VOLOSOVO_STOPS.drop(2).map { it.name }
        await("участок плеча определён") { model.legSectionId == LUGA }
        await("профиль перестроен на участке плеча") { model.section?.id == LUGA }
        assertEquals("Плечо: Веймарн — Волосово", model.profileTitle)
    }

    @Test
    fun factRouteSwitchesToNewerSectionAfterItFinishesLoading() = withModel(
        leg = TrainLeg("", ""), stops = emptyList(), api = FakeApi(lugaSavedAt = 3.0, slowLugaMs = 1_500),
        journalEntries = false, history = false,
    ) { model, _, _ ->
        model.legEnds = null
        model.choose(BUDOGOSHCH)
        await("первый участок сохранён") { model.section?.id == BUDOGOSHCH }
        model.useAuto()
        model.onFix(GeoFix(lat(20.0), LON, 5f), speedKmh = 0.0, timeMs = System.currentTimeMillis())
        await("по положению временно открыт сохранённый участок") { model.section?.id == BUDOGOSHCH }
        await("после загрузки открыт более свежий участок на общей оси") { model.section?.id == LUGA }
        assertNull(model.legSectionId)
        assertEquals("Маршрут по факту", model.profileTitle)
    }

    private fun entry(journal: InMemoryRestrictionJournalStore, id: String) = journal.forTrain(TRAIN).first { it.warningId == id }

    private suspend fun await(what: String, condition: () -> Boolean) {
        try {
            withTimeout(10_000) { while (!condition()) delay(20) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Не дождались: $what", e)
        }
    }

    /**
     * Профиль поезда с плечом [leg]; в фоне - те же вызовы, что делает фоновая сессия профиля (раз в 50 мс вместо 2 с).
     * [journalEntries] - записи поезда на участке «Лужская — Луга», [history] - прошлая запись на нём же.
     */
    private fun withModel(
        leg: TrainLeg = LEG,
        stops: List<TrainMapStop> = STOPS,
        api: FakeApi = FakeApi(),
        journalEntries: Boolean = true,
        history: Boolean = true,
        check: suspend (ProfileModel, InMemoryRestrictionJournalStore, TrackWarningStore) -> Unit,
    ) = runBlocking(Dispatchers.Main) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val historyName = "test-leg-section-${UUID.randomUUID()}"
            val oldToken = RemoteRestClient.advisorBearerToken
            RemoteRestClient.advisorBearerToken = { "test" }
            try {
                val repo = SectionProfileRepository(api, MemoryCache())
                val journal = InMemoryRestrictionJournalStore()
                // Как после добавления в «Поезде» с выбором участка «Лужская — Луга»: у Котлов, 12 км 5 пк.
                if (journalEntries) listOf("planned" to false, "passed" to true).forEach { (id, passed) ->
                    journal.upsert(
                        RestrictionPass.planned(TRAIN, "route", warning(id, LUGA), 1L).let { e ->
                            if (passed) e.copy(enterAt = 2L, enterSpeedKmh = 38.0, dir = -1) else e
                        },
                    )
                }
                val historyStore = TrackWarningStore(context.getSharedPreferences(historyName, Context.MODE_PRIVATE))
                if (history) historyStore.save("$LUGA|-|${leg.key}", listOf(warning("past", LUGA, 112.7, 112.8)))
                val model = ProfileModel(
                    repo, ProfileCalibrationStore(context), scope, warningStore = historyStore, journal = journal,
                    legSections = LegSectionResolver(repo),
                )
                model.legEnds = leg.from to leg.to
                model.stopPoints = stops
                model.stopNames = stops.map { it.name }
                model.updateTrain(ProfileTrain(TRAIN, "101", null, "route"))
                model.load()
                val loop = scope.launch {
                    while (isActive) {
                        model.ensureLeg()
                        model.ensureRestrictionLeg()
                        model.refreshJournal()
                        delay(50)
                    }
                }
                try {
                    check(model, journal, historyStore)
                } finally {
                    loop.cancel()
                }
            } finally {
                RemoteRestClient.advisorBearerToken = oldToken
                scope.cancel()
                context.deleteSharedPreferences(historyName)
            }
        }

    /** Ограничение 40 км/ч у Котлов: на участке [sectionId], с железнодорожного километря 112.5 (12 км 5 пк от Лужской). */
    private fun warning(id: String, sectionId: String, from: Double = 112.5, to: Double = 112.6) = TrackWarning(
        id = id, sectionId = sectionId, startAbsKm = from, endAbsKm = to,
        startRelKm = from - 100.0, endRelKm = to - 100.0,
        type = WarningType.SPEED, speedKmh = 40, note = "", place = "Котлы-2",
    )

    /**
     * Сервер: два участка с общей головой «Лужская — Котлы-2 — Веймарн», список отсортирован по названию. [budogoshchAside] -
     * «Лужская — Будогощь» уходит в сторону от самого Лужской (так на сервере после Веймарна пути расходятся);
     * [lugaSavedAt] - когда «Лужская — Луга» сохранена в кабинете; [slowLugaMs] - сколько она грузится.
     */
    private class FakeApi(
        private val budogoshchAside: Boolean = false,
        private val lugaSavedAt: Double = 1.0,
        private val slowLugaMs: Long = 0L,
    ) : AdvisorApi {
        private fun lon(id: String) = if (id == BUDOGOSHCH && budogoshchAside) LON + 0.2 else LON

        override suspend fun sections() = listOf(
            summary(BUDOGOSHCH, "Лужская — Будогощь", "Будогощь", savedAt = 2.0, lon = lon(BUDOGOSHCH)),
            summary(LUGA, "Лужская — Луга", "Луга", savedAt = lugaSavedAt),
        )

        override suspend fun section(id: String): AdvisorSectionDto {
            if (id == LUGA && slowLugaMs > 0) delay(slowLugaMs)
            val end = if (id == BUDOGOSHCH) "Будогощь" else "Луга"
            return AdvisorSectionDto(
                id = id, axisHash = "hash-$id", name = if (id == BUDOGOSHCH) "Лужская — Будогощь" else "Лужская — Луга",
                fromStation = "Лужская", toStation = end, lengthKm = 100.0, updatedAt = if (id == BUDOGOSHCH) 2.0 else lugaSavedAt,
                geometry = (0..100).map { AdvisorGeoPointDto(it.toDouble(), lat(it.toDouble()), lon(id)) },
                stations = listOf(
                    AdvisorStationDto(0.0, "Лужская"), AdvisorStationDto(KOTLY_KM, "Котлы-2"),
                    AdvisorStationDto(VEYMARN_KM, "Веймарн"), AdvisorStationDto(100.0, end),
                ),
                elements = listOf(AdvisorElementDto(0.0, 100.0)),
                kmMarks = listOf(AdvisorKmMarkDto(0.0, 100.0)),
            )
        }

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

}

private const val BUDOGOSHCH = "b4d0605c-0000-0000-0000-00000000000a"
private const val LUGA = "1a6a0100-0000-0000-0000-00000000000b"
private const val TRAIN = "train"
private const val LON = 28.0
private const val VEYMARN_KM = 39.696
private const val KOTLY_KM = 12.693
private fun lat(km: Double) = 60.0 - km * 1000.0 / FlatMetric.M_PER_DEG_LAT
private val LEG = TrainLeg("Веймарн", "Лужская")
private val STOPS = listOf(
    TrainMapStop("Веймарн", lat(VEYMARN_KM), LON), TrainMapStop("Котлы-2", lat(KOTLY_KM), LON), TrainMapStop("Лужская", lat(0.0), LON),
)
private val FULL_LUGA_STOPS = STOPS.reversed() + TrainMapStop("Луга", lat(100.0), LON)
/** Плечо «Лужская — Волосово»: Волосово лежит на оси участка «Лужская — Луга», но в списке его станций его нет. */
private val VOLOSOVO_STOPS = STOPS.reversed() + TrainMapStop("Волосово", lat(80.0), LON)

private fun summary(id: String, name: String, end: String, savedAt: Double, lon: Double = LON) = AdvisorSectionSummaryDto(
    id = id, hasGeometry = true, axisHash = "hash-$id", name = name, fromStation = "Лужская", toStation = end,
    lengthKm = 100.0, elementsCount = 1, updatedAt = savedAt, bbox = listOf(lat(100.0), lon, lat(0.0), lon),
)
