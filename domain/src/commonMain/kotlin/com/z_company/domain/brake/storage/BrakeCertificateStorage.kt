package com.z_company.domain.brake.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import com.z_company.domain.brake.BrakeCertificateData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Справка ВУ-45 в локальном хранилище: одна текущая справка на поезд (`trainId`) рейса (`routeId`).
 * [payload] - JSON `BrakeCertificateData` (строка; схема может расти без миграций БД). [updatedAt] - мс, LWW.
 */
data class StoredBrakeCertificate(
    val certificateId: String,
    val routeId: String,
    val trainId: String?,
    val payload: String,
    val updatedAt: Long,
    /** Надгробие: справка удалена локально, но ещё не доставлена на сервер (full-replace без неё). */
    val isDeleted: Boolean = false,
)

/** Элемент `brakeCertificates` в SyncData (контракт: docs сервера VU45_CERTIFICATES_API.md); `data` непрозрачный JSON-объект. */
@Serializable
data class BrakeCertificateSync(
    val certificateId: String,
    val routeId: String? = null,
    val trainId: String? = null,
    val updatedAt: Long = 0L,
    val data: JsonElement,
)

interface BrakeCertificateRepository {
    fun getByTrain(trainId: String): StoredBrakeCertificate?
    fun observeByTrainOnRoute(routeId: String, trainId: String): Flow<StoredBrakeCertificate?>
    fun listByRoute(routeId: String, includeDeleted: Boolean = false): List<StoredBrakeCertificate>
    fun upsert(cert: StoredBrakeCertificate)
    fun getById(certificateId: String): StoredBrakeCertificate?
    /** Все неудалённые справки (всех рейсов), новые сверху. */
    fun listAllActive(): List<StoredBrakeCertificate>
    /** Помечает справку удалённой (надгробие до следующей отправки рейса). */
    fun markDeletedById(certificateId: String, now: Long)
    /** Помечает справки поезда удалёнными (надгробие до следующей отправки рейса). */
    fun markDeletedByTrain(trainId: String, now: Long)
    /** Физически удаляет справку (удалена на другом устройстве: надгробие не нужно, на сервере её уже нет). */
    fun deleteById(certificateId: String)
    /** Физически удаляет все справки рейса (рейс удалён навсегда). */
    fun deleteByRoute(routeId: String)
    /** Удаляет доставленные надгробия рейса. */
    fun purgeTombstones(routeId: String)
}

object BrakeCertificateMerge {
    /** LWW по updatedAt: что делать с пришедшей с сервера справкой. */
    enum class Action { INSERT, UPDATE, KEEP_LOCAL }

    fun decide(local: StoredBrakeCertificate?, remoteUpdatedAt: Long): Action = when {
        local == null -> Action.INSERT
        remoteUpdatedAt > local.updatedAt -> Action.UPDATE
        else -> Action.KEEP_LOCAL
    }
}

class BrakeCertificateUseCase(
    private val repository: BrakeCertificateRepository,
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

    fun loadForTrain(trainId: String): BrakeCertificateData? {
        val stored = repository.getByTrain(trainId)?.takeIf { !it.isDeleted } ?: return null
        return runCatching { json.decodeFromString(BrakeCertificateData.serializer(), stored.payload) }
            .getOrNull()?.copy(id = stored.certificateId, updatedAt = stored.updatedAt)
    }

    fun observeForTrain(routeId: String, trainId: String): Flow<BrakeCertificateData?> =
        repository.observeByTrainOnRoute(routeId, trainId).map { stored ->
            stored?.takeIf { !it.isDeleted && it.routeId == routeId && it.trainId == trainId }
                ?.let(::decode)
                ?.takeIf { (it.routeId == null || it.routeId == routeId) && (it.trainId == null || it.trainId == trainId) }
                ?.copy(routeId = routeId, trainId = trainId)
        }.distinctUntilChanged()

    /** Сохраняет справку поезда. Возвращает сохранённую (с id и updatedAt). [data.id] пуст - id создаётся. */
    fun save(data: BrakeCertificateData, routeId: String, trainId: String, newId: () -> String): BrakeCertificateData {
        val id = data.id.ifBlank { repository.getByTrain(trainId)?.certificateId ?: newId() }
        val ts = now()
        val saved = data.copy(id = id, routeId = routeId, trainId = trainId, updatedAt = ts)
        repository.upsert(
            StoredBrakeCertificate(
                certificateId = id, routeId = routeId, trainId = trainId,
                payload = json.encodeToString(BrakeCertificateData.serializer(), saved.copy(updatedAt = 0L)), updatedAt = ts,
            ),
        )
        return saved
    }

    /** Все сохранённые справки (экран «Мои справки ВУ-45»). */
    fun listAll(): List<StoredBrakeCertificate> = repository.listAllActive()

    /** Данные справки из хранилища (без привязки к поезду). */
    fun decode(stored: StoredBrakeCertificate): BrakeCertificateData? =
        runCatching { json.decodeFromString(BrakeCertificateData.serializer(), stored.payload) }.getOrNull()
            ?.copy(id = stored.certificateId, updatedAt = stored.updatedAt)

    /**
     * Удаление справок по id: надгробие (как при удалении поезда) - рейс затем уходит на сервер списком без них и надгробия очищаются
     * (`RoutesManager`); сервер удаляет справку (full-replace), с сервера она не воскресает (слияние пропускает локальные надгробия). Возвращает id рейсов,
     * которые нужно пометить несинхронизированными.
     */
    fun deleteByIds(ids: Collection<String>): Set<String> {
        val routes = mutableSetOf<String>()
        val ts = now()
        for (id in ids) {
            val c = repository.getById(id) ?: continue
            repository.markDeletedById(id, ts)
            routes += c.routeId
        }
        return routes
    }

    fun deleteForTrain(trainId: String) = repository.markDeletedByTrain(trainId, now())
    fun deleteForRoute(routeId: String) = repository.deleteByRoute(routeId)
    fun purgeTombstones(routeId: String) = repository.purgeTombstones(routeId)

    /**
     * Что отправить в `brakeCertificates`: null - у рейса нет справок и нет недоставленных удалений (поле не трогаем);
     * список (в т.ч. пустой) - full-replace на сервере.
     */
    fun forUpload(routeId: String): List<BrakeCertificateSync>? {
        val all = repository.listByRoute(routeId, includeDeleted = true)
        if (all.isEmpty()) return null
        return all.filter { !it.isDeleted }.mapNotNull { c ->
            runCatching {
                BrakeCertificateSync(c.certificateId, c.routeId, c.trainId, c.updatedAt, json.parseToJsonElement(c.payload))
            }.getOrNull()
        }
    }

    /** Слияние пришедших с сервера справок рейса (LWW); null - сервер поле не знает, ничего не делаем. Удалений не применяет. */
    fun mergeRemote(routeId: String, remote: List<BrakeCertificateSync>?): Int {
        if (remote.isNullOrEmpty()) return 0
        var changed = 0
        for (r in remote) {
            val local = repository.listByRoute(routeId, includeDeleted = true).firstOrNull { it.certificateId == r.certificateId }
            if (local?.isDeleted == true && r.updatedAt <= local.updatedAt) continue
            val action = BrakeCertificateMerge.decide(local, r.updatedAt)
            if (action == BrakeCertificateMerge.Action.KEEP_LOCAL) continue
            repository.upsert(
                StoredBrakeCertificate(r.certificateId, routeId, r.trainId, r.data.toString(), r.updatedAt),
            )
            changed++
        }
        return changed
    }

    /**
     * Справки, удалённые на другом устройстве: сервер прислал список справок рейса ([remote] != null - поле он знает), а
     * локальной справки в нём нет. Убираются только справки, о которых сервер заведомо знал: сохранённые не позже [notNewerThan]
     * (updatedAt локальной копии рейса: справка помечает рейс несинхронизированным и «касается» его updatedAt, поэтому более
     * новая справка создана после снимка рейса и ещё не отправлена). Вызывать только для рейса, чистого локально (isSynchronized).
     * Без этого справка, удалённая на другом устройстве, жила бы здесь и вернулась на сервер при следующей отправке рейса.
     * Локальные надгробия не трогаются. Возвращает число убранных справок.
     */
    fun pruneDeletedRemotely(routeId: String, remote: List<BrakeCertificateSync>?, notNewerThan: Long): Int {
        if (remote == null) return 0
        val known = remote.map { it.certificateId }.toSet()
        val gone = repository.listByRoute(routeId, includeDeleted = false)
            .filter { it.certificateId !in known && it.updatedAt <= notNewerThan }
        gone.forEach { repository.deleteById(it.certificateId) }
        return gone.size
    }
}
