package com.z_company.repository.remote_rest.tracks

import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.AlternativeRoute
import com.z_company.domain.track.SectionTrackDivergence
import com.z_company.domain.track.SectionTrackInventoryRange
import com.z_company.domain.track.PermanentSpeedRange
import com.z_company.domain.track.TrackChoice
import com.z_company.domain.track.TrackChoiceRules
import com.z_company.domain.track.TrainParity
import com.z_company.domain.track.BrakeTestDirection
import com.z_company.domain.track.BrakeTestStoppingDistance
import com.z_company.domain.track.CrossingTrack
import com.z_company.domain.track.EdgeTraversal
import com.z_company.domain.track.GraphEdge
import com.z_company.domain.track.GraphNode
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionBox
import com.z_company.domain.track.SectionBrakeTest
import com.z_company.domain.track.SectionCrossing
import com.z_company.domain.track.SectionGraph
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.VirtualSection
import com.z_company.domain.track.SectionStation
import com.z_company.domain.track.SectionSummary
import com.z_company.domain.track.SignalDirectionRange
import com.z_company.domain.track.SignalKind
import com.z_company.domain.track.SignalTrack
import com.z_company.domain.track.TrackSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Диск для профилей участков: JSON-текст на участок и список. Реализация платформенная (Android: `cacheDir`). */
interface SectionProfileCache {
    fun loadIndex(): String?
    fun saveIndex(text: String)
    fun load(sectionId: String): String?
    fun save(sectionId: String, text: String)

    /** Удалить участки, которых нет в [keepIds] (сняты с публикации). */
    fun retain(keepIds: Set<String>)

    /** Идентификаторы сохранённых на диске участков (без списка `index`). Экран «Участки без интернета». */
    fun cachedIds(): Set<String> = emptySet()

    /** Удалить один сохранённый участок (пользователь освобождает место). */
    fun remove(sectionId: String) {}

    /** Надёжно запретить показ сохранённой копии, если сервер сообщил об ошибке привязки путей. */
    fun markInvalid(sectionId: String) { remove(sectionId) }

    /** Размер файла сохранённого участка в байтах (0 - нет). */
    fun sizeBytes(sectionId: String): Long = 0L

    /**
     * Транзакция замены явно скачанного участка: старый файл живёт до успешной
     * загрузки карты. Файловая реализация хранит backup на диске, чтобы пережить падение
     * процесса. Значения по умолчанию нужны для нефайловых test/cache реализаций.
     */
    fun beginOfflineReplace(sectionId: String) {}
    fun commitOfflineReplace(sectionId: String) {}
    fun rollbackOfflineReplace(sectionId: String) {}
}

/** Итог явной загрузки участка пользователем ([SectionProfileRepository.downloadForOffline]). */
enum class OfflineDownloadResult { OK, RATE_LIMITED, DEVICE_REJECTED, NOT_AVAILABLE, FAILED }

/** Сохранённый на телефоне участок: версия, хэш оси и размер файла. */
data class OfflineSectionInfo(val updatedAt: Double, val axisHash: String, val bytes: Long)

data class AdvisorCoveredSpan(
    val fromStation: String,
    val toStation: String,
    val hasPublishedPath: Boolean,
    val profile: SectionProfile?,
    val ownerVersions: Map<String, Long> = emptyMap(),
)

/**
 * Профили участков советника для экрана «Профиль пути»: список участков и полный участок (ось, профиль, километраж, станции).
 * Работает офлайн по кэшу: сеть нужна только для обновления, при любой сетевой ошибке отдаётся то, что сохранено.
 * Участок перекачивается, когда у него изменился `updatedAt` в списке. Без входа и без согласия: данные общие, о пользователе
 * ничего не уходит. Координаты и названия не логируются.
 */
class SectionProfileRepository(
    private val api: AdvisorApi,
    private val cache: SectionProfileCache,
    private val hasOfflineMap: suspend (String) -> Boolean = { false },
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val lock = Mutex()
    private val memory = HashMap<String, Pair<Double, SectionProfile>>()
    private val pendingAxisUpdates = HashMap<String, DownloadedProfile>()
    private var index: List<AdvisorSectionSummaryDto>? = null
    private var graphMem: SectionGraph? = null
    private var graphFetchedAt: kotlin.time.TimeMark? = null

    /** Участки, которые сервер отдал, но использовать нельзя (нет оси): id -> `updatedAt`, пока он тот же - заново не качаем. */
    private val unusable = HashMap<String, Double>()
    private val invalidAlternatives = HashSet<String>()

    /** После отказа сервера по лимиту (429) загрузки участков не повторяются [RATE_LIMIT_PAUSE]: повторы только продлевают блокировку. */
    private var pausedUntil: kotlin.time.TimeMark? = null

    /**
     * Участок не скачался (сеть, 5xx): следующую попытку - не раньше [FAIL_BACKOFF]. Без этого экран карты повторял всю цепочку
     * (до 8 участков, каждый - challenge+регистрация+запрос) каждые 30 с и сжигал лимиты сервера у человека в зоне без связи.
     */
    private val failedUntil = HashMap<String, kotlin.time.TimeMark>()
    private val failCount = HashMap<String, Int>()

    /** Когда последний раз успешно обновляли список: чаще [INDEX_REFRESH_MIN] сервер за ним не спрашиваем (открытие/закрытие экрана). */
    private var indexFetchedAt: kotlin.time.TimeMark? = null

    /**
     * Список опубликованных участков. [refresh] - спросить сервер; ошибка сети - молча кэш (или пусто).
     * [forceRefresh] - спросить и вопреки пятиминутному гейту [INDEX_REFRESH_MIN]: открытие профиля пути должно
     * сразу видеть правки автора участка, чтобы предложить «Обновить участок» закэшированному показанному
     * (17.12.2026, по слову владельца: предлагать обновление не только скачанным).
     */
    suspend fun summaries(refresh: Boolean = true, forceRefresh: Boolean = false): List<SectionSummary> =
        loadIndex(refresh, forceRefresh).map {
            SectionSummary(
                it.id, it.name, it.fromStation, it.toStation, it.lengthKm, it.elementsCount > 0, it.updatedAt.toLong(),
                SectionBox.of(it.bbox),
            )
        }

    /**
     * Участки рядом с точкой: оси только тех, чей габарит не дальше [radiusM] (не больше [limit] ближайших). Если сервер габарит
     * не отдаёт (старая версия) - как раньше, все участки. Сбой одного участка не мешает остальным.
     */
    suspend fun sectionsNear(
        lat: Double, lon: Double, radiusM: Double = NEAR_RADIUS_M, limit: Int = NEAR_LIMIT, refresh: Boolean = false,
        /** Только память/диск, без сети: мгновенно, что уже сохранено (потом - обычный вызов, он докачает и обновит). */
        cacheOnly: Boolean = false,
    ): List<SectionProfile> {
        val index = loadIndex(refresh)
        val withBox = index.mapNotNull { dto -> SectionBox.of(dto.bbox)?.let { dto to it.distanceM(lat, lon) } }
        // Без габарита берём только участки с геометрией (старый сервер не отдаёт габарит): у участка без геометрии качать нечего,
        // а раньше каждый вызов тратил на каждый такой участок запрос к серверу (лимиты загрузок аккаунта).
        val noBox = index.filter { it.hasGeometry && SectionBox.of(it.bbox) == null }
        val near = withBox.filter { it.second <= radiusM }
            .sortedWith(compareBy<Pair<AdvisorSectionSummaryDto, Double>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(limit).map { it.first }
        // Участки без габарита (нет геометрии либо старый сервер) отсеять нечем - берём как есть; без геометрии section() вернёт null.
        return (near + noBox).distinctBy { it.id }.mapNotNull {
            runCatching { if (cacheOnly) cached(it.id) else section(it.id, refresh = false) }.getOrNull()
        }
    }

    /** Участок целиком; null - нет ни в кэше, ни на сервере, либо у него нет геометрии. */
    suspend fun section(id: String, refresh: Boolean = true): SectionProfile? =
        section(id, refresh, offlineDownload = false)

    private suspend fun section(id: String, refresh: Boolean, offlineDownload: Boolean): SectionProfile? = lock.withLock {
        val summary = loadIndexLocked(refresh).firstOrNull { it.id == id }
        val inMem = memory[id]
        if (!offlineDownload && inMem != null && (summary == null || inMem.first >= summary.updatedAt)) return inMem.second
        if (summary != null && unusable[id] == summary.updatedAt) return null
        val cached = readCached(id)
        if (cached != null && (summary == null || cached.first >= summary.updatedAt)) {
            memory[id] = cached
            return cached.second
        }
        // Кэш устарел (у списка `updatedAt` новее) или его нет - качаем независимо от [refresh]: список уже обновлён,
        // и дополнения автора участка должны доходить до карты. Сбой сети - остаётся прежний кэш.
        val downloaded = fetchProfile(id, summary?.updatedAt)
        if (invalidAlternatives.remove(id)) {
            memory.remove(id)
            return null
        }
        val needsOfflineMap = !offlineDownload && downloaded != null &&
            downloaded.profile.axisHash != cached?.second?.axisHash &&
            (cached != null || cache.sizeBytes(id) > 0) && shouldPreserveOfflineProfile(id)
        val fresh = when {
            downloaded == null || (summary != null && downloaded.dto.updatedAt < summary.updatedAt) -> null
            needsOfflineMap -> {
                pendingAxisUpdates[id] = downloaded
                null
            }
            offlineDownload -> saveProfile(downloaded)
            else -> runCatching { saveProfile(downloaded) }.getOrElse {
                downloaded.dto.updatedAt to downloaded.profile
            }
        }
        if (offlineDownload && fresh == null) return null
        val result = fresh ?: cached
        result?.let { memory[id] = it }
        result?.let { (version, profile) ->
            if (summary != null && version < summary.updatedAt) profile.withoutStalePermanentSpeeds() else profile
        }
    }

    /** Участок только из памяти/диска, без сети (фоновые потребители вроде журнала проследования); null - не сохранён. */
    suspend fun cached(id: String): SectionProfile? = lock.withLock {
        val entry = memory[id] ?: readCached(id)?.also { memory[id] = it } ?: return@withLock null
        val summary = loadIndexLocked(false).firstOrNull { it.id == id }
        if (summary != null && entry.first < summary.updatedAt) entry.second.withoutStalePermanentSpeeds() else entry.second
    }

    private suspend fun shouldPreserveOfflineProfile(id: String): Boolean = try {
        hasOfflineMap(id)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }

    /** Keep the usable cached profile, but never expose speeds known to have been superseded. */
    private fun SectionProfile.withoutStalePermanentSpeeds(): SectionProfile = copy(
        permanentSpeeds = emptyList(),
        trackDivergences = trackDivergences.map { divergence ->
            divergence.copy(tracks = divergence.tracks.mapValues { (_, route) ->
                route.copy(profile = route.profile.withoutStalePermanentSpeeds())
            })
        },
    )

    /**
     * Граф стыков и развилок (топология участков для плеча через несколько участков). Сеть - не чаще [GRAPH_REFRESH_MIN];
     * сбой сети или старый сервер без эндпоинта - кэш памяти/диска. null - графа нет (старый сервер, ничего не сохранено).
     */
    suspend fun graph(refresh: Boolean = true, forceRefresh: Boolean = false): SectionGraph? {
        val cachedGraph = graphMem ?: readCachedGraph()?.also { graphMem = it }
        val stale = graphFetchedAt?.elapsedNow()?.let { it >= GRAPH_REFRESH_MIN } ?: true
        if (!refresh || (!forceRefresh && !stale)) return cachedGraph
        val dto = try {
            api.graph()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val parsed = dto?.let(::toGraph) ?: return cachedGraph.takeUnless { forceRefresh }
        graphFetchedAt = kotlin.time.TimeSource.Monotonic.markNow()
        graphMem = parsed
        runCatching { cache.save(GRAPH_KEY, json.encodeToString(AdvisorGraphDto.serializer(), dto)) }
        return parsed
    }

    private fun toGraph(d: AdvisorGraphDto): SectionGraph? {
        if (d.edges.isEmpty()) return null
        return SectionGraph(
            version = d.version,
            nodes = d.nodes.map { GraphNode(it.id, it.lat, it.lon, it.name) },
            edges = d.edges.map { GraphEdge(it.id, it.sectionId, it.fromKm, it.toKm, it.fromNode, it.toNode, it.lengthKm) },
        )
    }

    private fun readCachedGraph(): SectionGraph? {
        val text = cache.load(GRAPH_KEY) ?: return null
        return runCatching { json.decodeFromString(AdvisorGraphDto.serializer(), text) }.getOrNull()?.let(::toGraph)
    }

    /**
     * Путь плеча между станциями по графу стыков: сервер ищет по всем опубликованным участкам
     * (клиенту не нужно докачивать их владельцев, чтобы найти путь). null - пути нет, нет сети или старый сервер.
     */
    suspend fun graphPath(fromName: String, toName: String): List<EdgeTraversal>? {
        val dto = runCatching { api.graphPath(fromName, toName) }.getOrNull() ?: return null
        return dto.traversals.map(::traversal).takeIf { it.isNotEmpty() }
    }

    private fun traversal(t: AdvisorGraphTraversalDto): EdgeTraversal {
        val e = t.edge
        return EdgeTraversal(GraphEdge(e.id, e.sectionId, e.fromKm, e.toKm, e.fromNode, e.toNode, e.lengthKm), t.startKm, t.endKm)
    }

    /**
     * Профили частей плеча для просмотра. При сбое карты или загрузки части всё ещё
     * можно показать соседние профили и не выдавать сетевой сбой за пробел в базе.
     */
    suspend fun routeCoverage(stops: List<String>): List<AdvisorCoveredSpan>? {
        if (stops.size < 2) return null
        val results = try {
            stops.windowed(size = 16, step = 15, partialWindows = true)
                .filter { it.size >= 2 }.map { api.routeCoverage(it) ?: return null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (results.map { it.version }.distinct().size > 1) return null
        val spans = results.flatMap { it.spans }
        val pairs = stops.zipWithNext()
        if (spans.map { it.fromStation to it.toStation } != pairs ||
            spans.any { it.status != "covered" && it.status != "no_data" }
        ) return null
        val byId = mutableMapOf<String, SectionProfile>()
        val requested = mutableSetOf<String>()
        return spans.map { span ->
            val covered = span.status == "covered"
            val traversals = if (covered) span.traversals.map(::traversal) else emptyList()
            for (id in traversals.map { it.edge.sectionId }) {
                if (!requested.add(id)) continue
                section(id, refresh = false)?.let { byId[id] = it }
            }
            val profile = VirtualSection.compose(traversals, byId)
            val versions = traversals.mapNotNull { traversal ->
                val id = traversal.edge.sectionId
                byId[id]?.updatedAt?.let { id to it }
            }.toMap()
            AdvisorCoveredSpan(span.fromStation, span.toStation, covered, profile, versions)
        }
    }

    /**
     * Все оси для подбора ближайшего участка по положению. Скачивает недостающие участки (по одному, сбой одного не мешает остальным).
     * Пока сервер не отдаёт габарит участка в списке, нужны оси всех опубликованных.
     */
    suspend fun allSections(refresh: Boolean = true): List<SectionProfile> =
        loadIndex(refresh).mapNotNull { runCatching { section(it.id, refresh = false) }.getOrNull() }

    /**
     * Обновить список и изменившиеся профили. [downloadedIds] указывает участки, выбранные по офлайн-карте;
     * без него обновляются профили из кэша. Новый профиль сохраняется только после [prepareMap].
     * true - сервер ответил; false - сети нет (кэш не тронут). Сбой одного участка не мешает остальным.
     */
    suspend fun syncAll(
        downloadedIds: Set<String>? = null,
        prepareMap: suspend (SectionProfile) -> Boolean = { true },
        commitMap: suspend (SectionProfile) -> Unit = {},
    ): Boolean {
        val fresh = try {
            withTimeoutOrNull(INDEX_TIMEOUT_MS) { api.sections() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return false
        lock.withLock { storeIndexLocked(fresh) }
        for (summary in fresh) {
            if (!summary.hasGeometry || (downloadedIds != null && summary.id !in downloadedIds)) continue
            try {
                syncProfile(summary, downloadedIds != null, prepareMap, commitMap)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Старый профиль и его карта остаются доступны. Остальные участки можно обновить.
            }
        }
        cleanUp()
        return true
    }

    private suspend fun syncProfile(
        summary: AdvisorSectionSummaryDto,
        restoreMissing: Boolean,
        prepareMap: suspend (SectionProfile) -> Boolean,
        commitMap: suspend (SectionProfile) -> Unit,
    ) {
        val id = summary.id
        val (downloaded, profile) = lock.withLock {
            val cached = readCached(id)
            if (cached != null && cached.first >= summary.updatedAt) return@withLock null to cached.second
            if ((cached == null && !restoreMissing) || unusable[id] == summary.updatedAt) return
            val fresh = fetchProfile(id, summary.updatedAt)
            if (invalidAlternatives.remove(id)) memory.remove(id)
            if (fresh == null || fresh.dto.updatedAt < summary.updatedAt) return
            fresh to fresh.profile
        }
        if (!prepareMap(profile)) return
        val saved = lock.withLock {
            val published = index?.firstOrNull { it.id == id && it.hasGeometry } ?: return@withLock false
            val version = downloaded?.dto?.updatedAt ?: summary.updatedAt
            if (published.updatedAt > version || unusable[id] == version) return@withLock false
            if (downloaded != null) {
                val current = readCached(id)
                if (current != null && current.first > downloaded.dto.updatedAt) return@withLock false
                memory[id] = saveProfile(downloaded)
            } else if (readCached(id)?.second?.axisHash != profile.axisHash) {
                return@withLock false
            }
            true
        }
        if (saved) commitMap(profile)
    }

    /**
     * Что уже лежит на телефоне: id -> версия и размер. Читает файлы (десятки участков - мгновенно); сеть не нужна.
     * Участок с нечитаемым файлом (ключ потерян) в список не попадает - он будет скачан заново.
     */
    suspend fun offlineSections(): Map<String, OfflineSectionInfo> = lock.withLock {
        cache.cachedIds().mapNotNull { id ->
            readCached(id)?.let { id to OfflineSectionInfo(it.first, it.second.axisHash, cache.sizeBytes(id)) }
        }.toMap()
    }

    /** Начать/завершить атомарную замену профиля вместе с паком карты. */
    suspend fun beginOfflineReplace(id: String) = lock.withLock { cache.beginOfflineReplace(id) }

    suspend fun commitOfflineReplace(id: String) = lock.withLock { cache.commitOfflineReplace(id) }

    suspend fun rollbackOfflineReplace(id: String) = lock.withLock {
        cache.rollbackOfflineReplace(id)
        memory.remove(id)
    }

    /** Все участки, сохранённые на телефоне (только диск/память, без сети): основа для расчёта плеча без интернета. */
    suspend fun cachedSections(): List<SectionProfile> =
        lock.withLock { cache.cachedIds() }.mapNotNull { runCatching { cached(it) }.getOrNull() }

    /**
     * Явная загрузка участка «для работы без интернета». Действие пользователя: паузы и задержки после прошлых сбоев не
     * мешают (число попыток ограничено нажатиями), но ответ сервера - лимит, отказ устройства - возвращается как есть.
     */
    suspend fun downloadForOffline(id: String): OfflineDownloadResult {
        lock.withLock {
            failedUntil.remove(id); failCount.remove(id)
            pausedUntil = null
            unusable.remove(id)
        }
        val profile = try {
            section(id, refresh = false, offlineDownload = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return OfflineDownloadResult.FAILED
        }
        return if (profile != null) OfflineDownloadResult.OK else downloadFailure(id)
    }

    /** Запросить открытую версию с сервера, даже если индекс и сохранённый профиль совпадают. */
    suspend fun refreshSection(
        id: String,
        prepareMap: suspend (SectionProfile) -> Boolean,
        commitMap: suspend (SectionProfile) -> Unit,
    ): OfflineDownloadResult {
        val downloaded = lock.withLock {
            val fresh = fetchProfile(id, version = null, force = true)
            if (invalidAlternatives.remove(id)) memory.remove(id)
            fresh
        } ?: return downloadFailure(id)
        val profile = downloaded.profile
        if (profile.id != id) return OfflineDownloadResult.FAILED
        val oldAxis = lock.withLock { (memory[id] ?: readCached(id))?.second?.axisHash }
        val updateMap = oldAxis != profile.axisHash && shouldPreserveOfflineProfile(id)
        if (updateMap && !prepareMap(profile)) return OfflineDownloadResult.FAILED
        val saved = lock.withLock {
            val current = memory[id] ?: readCached(id)
            val published = index?.firstOrNull { it.id == id }?.updatedAt
            if (maxOf(current?.first ?: 0.0, published ?: 0.0) > downloaded.dto.updatedAt) return@withLock false
            memory[id] = saveProfile(downloaded)
            true
        }
        if (!saved) return OfflineDownloadResult.FAILED
        if (updateMap) commitMap(profile)
        return OfflineDownloadResult.OK
    }

    private suspend fun downloadFailure(id: String): OfflineDownloadResult = when {
        rateLimited -> OfflineDownloadResult.RATE_LIMITED
        deviceRejected -> OfflineDownloadResult.DEVICE_REJECTED
        lock.withLock { unusable.containsKey(id) } -> OfflineDownloadResult.NOT_AVAILABLE
        else -> OfflineDownloadResult.FAILED
    }

    /** Убрать участок с телефона (освободить место). Список участков не трогается: его можно скачать снова. */
    suspend fun removeOffline(id: String) = lock.withLock {
        memory.remove(id)
        pendingAxisUpdates.remove(id)
        cache.remove(id)
    }

    /** Удалить с диска участки, снятые с публикации. */
    suspend fun cleanUp() = lock.withLock {
        val ids = loadIndexLocked(false).map { it.id }.toSet()
        if (ids.isNotEmpty()) cache.retain(ids)
    }

    /**
     * Запрос к серверу - ВНЕ замка и с таймаутом: при слабой сети он раньше держал замок десятки секунд, и всё, что читает
     * кэш ([cached], [section], [sectionsNear]), ждало сеть - профиль не появлялся, хотя лежал на диске.
     */
    private suspend fun loadIndex(refresh: Boolean, forceRefresh: Boolean = false): List<AdvisorSectionSummaryDto> {
        if (refresh && (forceRefresh || !indexFresh())) {
            val fresh = withTimeoutOrNull(INDEX_TIMEOUT_MS) { runCatching { api.sections() }.getOrNull() }
            if (fresh != null) return lock.withLock { storeIndexLocked(fresh); fresh }
        }
        return lock.withLock { loadIndexLocked(false) }
    }

    private fun indexFresh(): Boolean =
        index != null && indexFetchedAt?.let { it.elapsedNow() < INDEX_REFRESH_MIN } == true

    private fun storeIndexLocked(fresh: List<AdvisorSectionSummaryDto>) {
        index = fresh
        val versions = fresh.associate { it.id to it.updatedAt }
        pendingAxisUpdates.entries.removeAll { (id, pending) -> versions[id] != pending.dto.updatedAt }
        indexFetchedAt = kotlin.time.TimeSource.Monotonic.markNow()
        runCatching { cache.saveIndex(json.encodeToString(ListSerializer(AdvisorSectionSummaryDto.serializer()), fresh)) }
    }

    private suspend fun loadIndexLocked(refresh: Boolean): List<AdvisorSectionSummaryDto> {
        if (refresh && !indexFresh()) {
            val fresh = runCatching { api.sections() }.getOrNull()
            if (fresh != null) {
                storeIndexLocked(fresh)
                return fresh
            }
        }
        index?.let { return it }
        val cached = withContext(Dispatchers.Default) {
            cache.loadIndex()?.let { runCatching { json.decodeFromString(ListSerializer(AdvisorSectionSummaryDto.serializer()), it) }.getOrNull() }
        }.orEmpty()
        index = cached
        return cached
    }

    private suspend fun readCached(id: String): Pair<Double, SectionProfile>? = withContext(Dispatchers.Default) {
        val text = cache.load(id) ?: return@withContext null
        val dto = runCatching { json.decodeFromString(AdvisorSectionDto.serializer(), text) }.getOrNull() ?: return@withContext null
        toProfile(dto)?.let { dto.updatedAt to it }
    }

    /** Последняя загрузка профиля отклонена сервером по лимиту (429): повторить позже. */
    @kotlin.concurrent.Volatile
    var rateLimited: Boolean = false
        private set

    /** Сервер отказал в регистрации ключа устройства (403): профили не придут, пока не изменится состояние ключа/сервера. */
    @kotlin.concurrent.Volatile
    var deviceRejected: Boolean = false
        private set

    private data class DownloadedProfile(val dto: AdvisorSectionDto, val profile: SectionProfile)

    private suspend fun fetchProfile(id: String, version: Double?, force: Boolean = false): DownloadedProfile? {
        if (!force) pendingAxisUpdates[id]?.takeIf { it.dto.updatedAt == version }?.let { return it }
        // Пауза после 429/отказа устройства: сети не трогаем, остаётся то, что в кэше. Флаги уже выставлены при отказе.
        pausedUntil?.let { if (!it.hasPassedNow()) return null else pausedUntil = null }
        if (!force) failedUntil[id]?.let { if (!it.hasPassedNow()) return null }
        val res = runCatching { api.section(id) }
        val error = res.exceptionOrNull()
        if (error is CancellationException) throw error
        rateLimited = error?.message?.contains("429") == true
        // Отказ регистрации ключа постоянный: без паузы карта опрашивает сервер каждые 30 с. 403 с другим смыслом
        // (device_required: токен не принят) клиент уже повторил внутри api.section, здесь это тоже сбой, но не «устройство плохое».
        val rejected = error is AdvisorApiException && error.status == 403
        deviceRejected = rejected
        val now = kotlin.time.TimeSource.Monotonic.markNow()
        when {
            rateLimited -> pausedUntil = now + RATE_LIMIT_PAUSE
            rejected -> pausedUntil = now + DEVICE_FAIL_PAUSE
            error != null -> {
                // 1, 2, 4, 8, 15 мин и дальше раз в 15: долгая плохая связь не превращается в сотни запросов в час.
                val n = (failCount[id] ?: 0) + 1
                failCount[id] = n
                failedUntil[id] = now + minOf(FAIL_BACKOFF * (1 shl minOf(n - 1, 4)), FAIL_BACKOFF_MAX)
            }
        }
        error?.let { println("SectionProfile download ${id.take(8)} failed: ${it::class.simpleName}: ${it.message?.take(80)}") }
        val dto = res.getOrNull() ?: return null
        failedUntil.remove(id)
        failCount.remove(id)
        if (dto.trackDivergencesInvalid) {
            unusable[id] = dto.updatedAt
            invalidAlternatives.add(id)
            // Запрет переживает откат атомарной загрузки и перезапуск приложения.
            runCatching { cache.markInvalid(id) }.onFailure { runCatching { cache.remove(id) } }
            return null
        }
        val profile = withContext(Dispatchers.Default) { toProfile(dto) } ?: run { unusable[id] = dto.updatedAt; return null }
        unusable.remove(id)
        return DownloadedProfile(dto, profile)
    }

    private fun saveProfile(downloaded: DownloadedProfile): Pair<Double, SectionProfile> {
        val dto = downloaded.dto
        cache.save(dto.id, json.encodeToString(AdvisorSectionDto.serializer(), dto))
        pendingAxisUpdates.remove(dto.id)
        return dto.updatedAt to downloaded.profile
    }

    private fun toProfile(d: AdvisorSectionDto, strictMarks: Boolean = false): SectionProfile? {
        if (d.trackDivergencesInvalid) return null
        val hash = d.axisHash ?: return null
        if (d.geometry.size < 2) return null
        // Участок без отметки «данные готовы» (кабинет) работает как однопутный: пути и постоянные скорости
        // не применяются, даже если сервер или офлайн-кэш их отдали.
        val multitrack = d.multitrackReady
        val marks = d.kmMarks.sortedBy { it.km }
        val signalDirections = marks.mapIndexedNotNull { index, mark ->
            val to = minOf(d.lengthKm, marks.getOrNull(index + 1)?.km ?: d.lengthKm)
            val direction = mark.evenAxisDir
            if (to > mark.km && (direction == 1 || direction == -1)) SignalDirectionRange(mark.km, to, direction)
            else null
        }
        return SectionProfile(
            id = d.id,
            name = d.name,
            fromStation = d.fromStation,
            toStation = d.toStation,
            lengthKm = d.lengthKm,
            axisHash = hash,
            axis = SectionAxis(d.id, hash, d.geometry.map { AxisPoint(it.km, it.lat, it.lon) }),
            elements = d.elements.map { ProfileElement(it.startKm, it.endKm, it.gradePermille, it.curveRadiusM, it.speedLimitKmh, it.noData) },
            kmMarks = d.kmMarks.map { KmMark(it.km, it.kmAbs, it.dir, it.note, strictMarks) },
            signalDirections = signalDirections,
            updatedAt = d.updatedAt.toLong(),
            stations = d.stations.map { SectionStation(it.km, it.name, it.lat, it.lon) },
            signals = d.signals.map {
                TrackSignal(
                    km = it.km,
                    label = it.label,
                    track = if (it.track.equals("O", ignoreCase = true)) SignalTrack.ODD else SignalTrack.EVEN,
                    kind = when (it.kind.lowercase()) {
                        "station" -> SignalKind.STATION
                        "shunt" -> SignalKind.SHUNT
                        "distant" -> SignalKind.DISTANT
                        else -> SignalKind.PASS
                    },
                    facing = it.facing.coerceIn(-1, 1),
                )
            }.sortedBy { it.km },
            crossings = d.crossings.map {
                SectionCrossing(
                    km = it.km,
                    label = it.label,
                    kind = it.kind,
                    track = when (it.track.uppercase()) {
                        "E" -> CrossingTrack.EVEN
                        "O" -> CrossingTrack.ODD
                        else -> CrossingTrack.ALL
                    },
                )
            }.sortedBy { it.km },
            brakeTests = d.brakeTests.map {
                SectionBrakeTest(
                    km = it.km,
                    label = it.label,
                    kind = it.kind,
                    direction = when (it.direction.lowercase()) {
                        "forward" -> BrakeTestDirection.FORWARD
                        "reverse" -> BrakeTestDirection.REVERSE
                        else -> BrakeTestDirection.UNASSIGNED
                    },
                    railKm = it.railKm,
                    picket = it.picket,
                    stoppingDistances = it.stoppingDistances.map { distance ->
                        BrakeTestStoppingDistance(distance.speedKmh, distance.distanceM)
                    }.sortedBy { distance -> distance.speedKmh },
                )
            }.sortedBy { it.km },
            referenceObjects = decodeAdvisorReferenceObjects(d.referenceObjects, d.lengthKm),
            trackDivergences = if (!multitrack) emptyList() else d.trackDivergences.map { divergence ->
                runCatching {
                    require(divergence.fromKm >= 0 && divergence.toKm > divergence.fromKm && divergence.toKm <= d.lengthKm)
                    val tracks = divergence.tracks.associate { track ->
                        val id = "${d.id}:${divergence.id}:${track.id}"
                        val trackDto = d.copy(id = id, axisHash = "$hash:${divergence.id}:${track.id}:${d.version}",
                            name = "Путь ${track.label}", lengthKm = track.geometry.last().km,
                            geometry = track.geometry, elements = track.elements, kmMarks = track.kmMarks,
                            stations = track.stations, signals = track.signals, crossings = track.crossings,
                            brakeTests = track.brakeTests, trackDivergences = emptyList(), trackRanges = emptyList(),
                            referenceObjects = null, // Нельзя переносить точки общей оси на отдельную геометрию ответвления.
                            permanentSpeeds = track.permanentSpeeds.map { AdvisorPermanentSpeedDto(track.label, it.fromKm, it.toKm, it.freight, it.freightEmpty, it.passenger) })
                        track.id to (toProfile(trackDto, strictMarks = true) ?: error("Нет оси пути"))
                    }
                    require(tracks.size == divergence.tracks.size)
                    fun rules(input: AdvisorTrackDirectionDto): TrackChoiceRules {
                        val choices = input.available.map { id ->
                            val label = divergence.tracks.first { it.id == id }.label
                            TrackChoice(id, label, setOf(TrainParity.EVEN, TrainParity.ODD))
                        }
                        val defaults = input.defaults.map { (parity, id) ->
                            (when (parity) { "even" -> TrainParity.EVEN; "odd" -> TrainParity.ODD; else -> error("Неизвестное направление") }) to id
                        }.toMap()
                        return TrackChoiceRules(choices, defaults)
                    }
                    SectionTrackDivergence(divergence.id, divergence.fromKm, divergence.toKm,
                        tracks.mapValues { (id, profile) ->
                            AlternativeRoute("${d.id}:${divergence.id}:$id:${d.version}", divergence.fromKm, divergence.toKm, profile,
                                divergence.tracks.firstOrNull { it.id == id }?.label ?: "")
                        },
                        rules(divergence.forward), rules(divergence.reverse))
                }.getOrElse { return null }
            },
            permanentSpeeds = if (!multitrack) emptyList() else d.permanentSpeeds.filter { speed ->
                speed.track.isNotBlank() && speed.fromKm.isFinite() && speed.toKm.isFinite() &&
                    speed.fromKm >= 0 && speed.toKm > speed.fromKm && speed.toKm <= d.lengthKm &&
                    listOf(speed.freight, speed.freightEmpty, speed.passenger).all { it == null || it in 1..250 }
            }.map { PermanentSpeedRange(it.track, it.fromKm, it.toKm, it.freight, it.freightEmpty, it.passenger) },
            trackRanges = if (!multitrack) emptyList() else d.trackRanges.map { range ->
                if (range.fromKm < 0 || range.toKm <= range.fromKm || range.toKm > d.lengthKm ||
                    range.labels.isEmpty() || range.labels.any { it.isBlank() } || range.labels.distinct().size != range.labels.size ||
                    (range.baseTrack != null && range.baseTrack !in range.labels) ||
                    (range.forwardDefaults.values + range.reverseDefaults.values).any { it !in range.labels }) return null
                SectionTrackInventoryRange(range.fromKm, range.toKm, range.labels, range.baseTrack, range.forwardDefaults, range.reverseDefaults, range.sharedProfile)
            }.also { ranges -> if (ranges.zipWithNext().any { (a, b) -> b.fromKm < a.toKm }) return null },
        )
    }

    private companion object {
        /** Радиус отбора участков вокруг положения: ось + запас на соседние участки и погрешность. */
        const val NEAR_RADIUS_M = 5_000.0
        const val INDEX_TIMEOUT_MS = 10_000L
        const val NEAR_LIMIT = 8
        /** Ключ дискового кэша графа (не id участка): файловый кэш его не удаляет и не показывает в «Скачанных». */
        const val GRAPH_KEY = "graph"
        val RATE_LIMIT_PAUSE = kotlin.time.Duration.parse("10m")
        val DEVICE_FAIL_PAUSE = kotlin.time.Duration.parse("30m")
        val FAIL_BACKOFF = kotlin.time.Duration.parse("1m")
        val FAIL_BACKOFF_MAX = kotlin.time.Duration.parse("15m")
        val INDEX_REFRESH_MIN = kotlin.time.Duration.parse("5m")
        val GRAPH_REFRESH_MIN = kotlin.time.Duration.parse("5m")
    }
}
