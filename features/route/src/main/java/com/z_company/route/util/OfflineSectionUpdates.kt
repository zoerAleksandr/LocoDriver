package com.z_company.route.util

import android.content.Context
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class OfflineSectionRefresh(
    val version: Long = 0L,
    val downloadingId: String? = null,
)

/** Общая очередь операций со скачанными участками для синхронизации и экрана загрузок. */
class OfflineSectionUpdates(
    private val app: Context,
    private val profiles: SectionProfileRepository,
) {
    val operationMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val _refresh = MutableStateFlow(OfflineSectionRefresh())
    internal val refresh = _refresh.asStateFlow()

    init {
        scope.launch {
            for (request in requests) refreshDownloadedSections()
        }
    }

    fun requestRefresh() {
        requests.trySend(Unit)
    }

    private suspend fun refreshDownloadedSections() {
        try {
            operationMutex.withLock {
                val packs = withContext(Dispatchers.Main) { MapTilePrefetch.downloadedPacks(app) }
                profiles.syncAll(
                    downloadedIds = packs.keys,
                    prepareMap = { profile ->
                        if (packs[profile.id]?.bytesFor(profile.axisHash) != null) {
                            true
                        } else {
                            _refresh.update { it.copy(downloadingId = profile.id) }
                            val downloaded = withContext(Dispatchers.Main) {
                                MapTilePrefetch.download(app, profile.id, profile.axisHash, profile.axis.points)
                            }
                            if (!downloaded) _refresh.update { it.copy(downloadingId = null) }
                            downloaded
                        }
                    },
                    commitMap = { profile ->
                        if (packs[profile.id]?.bytesFor(profile.axisHash) == null) {
                            withContext(Dispatchers.Main) {
                                MapTilePrefetch.commit(app, profile.id, profile.axisHash)
                            }
                            notifyRefresh()
                        }
                    },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Обновление офлайн-данных независимо от синхронизации маршрутов.
        } finally {
            notifyRefresh()
        }
    }

    private fun notifyRefresh() {
        _refresh.update { OfflineSectionRefresh(version = it.version + 1) }
    }
}
