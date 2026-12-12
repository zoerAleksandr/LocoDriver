package com.z_company.iosapp.viewmodel

import com.z_company.core.ResultState
import com.z_company.domain.autorecord.AutoRecordOutputs
import com.z_company.domain.autorecord.AutoTrainWriter
import com.z_company.domain.autorecord.IosAutoRecordMotion
import com.z_company.domain.autorecord.RecordTargetResolver
import com.z_company.domain.autorecord.StopEvent
import com.z_company.domain.autorecord.TrainOrdering
import com.z_company.domain.entities.route.Train
import com.z_company.domain.entities.route.Station
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.route.UtilsForEntities.findCurrentRoute
import com.z_company.domain.track.NO_TRAIN_ID
import com.z_company.domain.track.TrackPoint
import com.z_company.domain.track.TrackRepository
import com.z_company.domain.track.TrackWriter
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.use_cases.StationDirectoryUseCase
import com.z_company.domain.use_cases.TrainUseCase
import com.z_company.domain.util.ServicePhaseStationPicker
import com.z_company.domain.util.StationDirectory
import com.z_company.iosapp.repository.IosTrackConsentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class IosAutoRecordState(val trainId: String?, val savesTrack: Boolean, val recordsStations: Boolean, val expiresAt: Long)
data class IosAutoRecordFixResult(
    val accepted: Boolean = false,
    val trackChanged: Boolean = false,
    val stationChanged: Boolean = false,
    val finishReason: String? = null,
    val trainId: String? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
)

class IosTrainAutoRecordSource(
    private val routes: RouteUseCase,
    private val settings: SettingsUseCase,
    private val trains: TrainUseCase,
    private val directory: StationDirectoryUseCase,
    tracks: TrackRepository,
    private val consent: IosTrackConsentStore,
) {
    private val lock = Mutex()
    private val writer = TrackWriter(tracks)
    private data class Run(val token: String, val target: String, val expires: Long,
                           val motion: IosAutoRecordMotion, val terminal: Boolean, val outputs: AutoRecordOutputs)
    private var run: Run? = null
    private data class Editor(
        val owner: Any,
        val apply: suspend (StopEvent, String?) -> Boolean,
        val selectShoulder: suspend (ServicePhase) -> Boolean,
    )
    private val editors = MutableStateFlow<Map<String, Editor>>(emptyMap())

    internal fun registerEditor(
        id: String, owner: Any, apply: suspend (StopEvent, String?) -> Boolean,
        selectShoulder: suspend (ServicePhase) -> Boolean,
    ) {
        editors.update { it + (id to Editor(owner, apply, selectShoulder)) }
    }

    internal suspend fun selectShoulder(trainId: String, phase: ServicePhase): Boolean = lock.withLock {
        val train = validatedTrain(trainId) ?: return@withLock false
        val editor = editors.value[trainId]
        if (editor != null && withContext(Dispatchers.Main) { editor.selectShoulder(phase) }) return@withLock true
        val forTrain = phase.forTrain()
        val stations = train.stations.toMutableList()
        if (forTrain != train.servicePhase) {
            if (stations.isEmpty()) stations.add(Station(trainId = trainId, stationName = phase.departureStation))
            else stations[0] = stations.first().copy(stationName = phase.departureStation)
            if (stations.size == 1) stations.add(Station(trainId = trainId, stationName = phase.arrivalStation))
            else stations[stations.lastIndex] = stations.last().copy(stationName = phase.arrivalStation)
        }
        val updated = train.copy(stations = stations, servicePhase = forTrain,
            distance = phase.distance.takeIf { it > 0 }?.toString())
        trains.updateTrain(updated).first { it !is ResultState.Loading } is ResultState.Success
    }

    internal fun unregisterEditor(id: String, owner: Any) {
        editors.update { if (it[id]?.owner === owner) it - id else it }
    }

    fun savesTracks(): Boolean = consent.localConsent()
    // Local consent only. Existing sync policy independently checks eligibility/authentication before upload.
    fun setTrackConsent(enabled: Boolean) = consent.setConsent(enabled)

    private suspend fun activeRoute(now: Long): Pair<String, List<Train>>? =
        routes.getListRoutes().findCurrentRoute(now, settings.getUserSetting())
            ?.takeUnless { it.basicData.isDeleted }
            ?.let { it.basicData.id to it.trains }

    private fun resolver(now: Long) = RecordTargetResolver(
        currentRoute = { activeRoute(now) },
        createTrain = {
            check(trains.saveTrain(it).first { value -> value !is ResultState.Loading } is ResultState.Success)
        },
    )

    private suspend fun validatedTrain(id: String): Train? =
        (trains.getTrainById(id).first { it !is ResultState.Loading } as? ResultState.Success)?.data
            ?.takeIf { it.trainId == id && routes.getListRoutes().any { route ->
                route.basicData.id == it.basicId && !route.basicData.isDeleted
            } }

    @Throws(Exception::class)
    suspend fun begin(token: String, requestedTrain: String?, now: Long, expiresAt: Long,
                      saveTrack: Boolean, recordStations: Boolean): IosAutoRecordState? =
        withContext(Dispatchers.Default) {
            lock.withLock {
                if (expiresAt <= now || expiresAt - now > MAX_DURATION) return@withLock null
                val trackAllowed = saveTrack && consent.localConsent()
                if (!trackAllowed && !recordStations) return@withLock null
                val id = when {
                    // null means choose the current train; empty means explicitly keep a standalone track.
                    requestedTrain != null -> requestedTrain
                    recordStations -> resolver(now).resolve(null)
                    else -> TrainOrdering.pickAutoTarget(activeRoute(now)?.second.orEmpty())?.trainId ?: NO_TRAIN_ID
                }
                val train = if (id.isEmpty()) null else validatedTrain(id) ?: return@withLock null
                val outputs = AutoRecordOutputs(saveTrack, recordStations && train != null)
                if (!outputs.track(consent.localConsent()) && !outputs.stations(train != null)) return@withLock null
                writer.reset()
                run = Run(token, id, expiresAt, IosAutoRecordMotion(), train?.let(AutoTrainWriter::hasTerminalArrival) == true, outputs)
                IosAutoRecordState(id.ifBlank { null }, outputs.track(consent.localConsent()),
                    outputs.stations(train != null), expiresAt)
            }
        }

    @Throws(Exception::class)
    suspend fun end(token: String) = withContext(Dispatchers.Default) {
        lock.withLock {
            if (run?.token == token) {
                run = null
                writer.reset()
            }
        }
    }

    @Throws(Exception::class)
    suspend fun ingest(token: String, time: Long, now: Long, latitude: Double, longitude: Double,
                       accuracy: Float, speedKmh: Double, bearing: Float, altitudeM: Double): IosAutoRecordFixResult =
        withContext(Dispatchers.Default) {
            lock.withLock {
                val active = run?.takeIf { it.token == token } ?: return@withLock IosAutoRecordFixResult()
                if (now >= active.expires) return@withLock finish("expired")
                val accepted = active.motion.accept(
                    TrackPoint(time, latitude, longitude, speedKmh.takeIf { it.isFinite() && it >= 0 }, accuracy,
                        altitudeM = altitudeM.takeIf { it.isFinite() && it in -1000.0..10_000.0 }),
                    now, bearing.takeIf { it in 0f..360f },
                ) ?: return@withLock IosAutoRecordFixResult()
                val event = accepted.event
                // Never use a different explicit train when the original target is deleted.
                val train = active.target.takeIf(String::isNotBlank)?.let { validatedTrain(it) ?: return@withLock finish("removed") }
                if (active.outputs.stations(train != null) && train != null && !active.terminal && AutoTrainWriter.hasTerminalArrival(train)) {
                    return@withLock finish("arrived")
                }
                val wroteTrack = writer.onPoint(active.target, accepted.point, active.outputs.track(consent.localConsent()), held = accepted.held)
                var wroteStation = false
                var arrived = false
                if (event != null && train != null && active.outputs.stations(true)) {
                    val stations = directory.stations()
                    val phase = train.servicePhase?.let { stored ->
                        directory.resolve(settings.getUserSetting().servicePhases.firstOrNull { it.id == stored.id } ?: stored)
                    }
                    val name = ServicePhaseStationPicker.pickForStop(
                        phase,
                        ServicePhaseStationPicker.writtenNames(train.stations.map { it.stationName }, phase != null),
                        event.latitude, event.longitude, StationDirectory.points(stations), StationDirectory.names(stations),
                    )
                    val editor = editors.value[train.trainId]
                    if (editor != null && withContext(Dispatchers.Main) { editor.apply(event, name) }) {
                        wroteStation = true
                    } else {
                        val updated = AutoTrainWriter.apply(train, event, name)
                        if (updated != null) {
                            wroteStation = trains.updateTrain(updated).first { it !is ResultState.Loading } is ResultState.Success
                            check(wroteStation)
                            arrived = !active.terminal && AutoTrainWriter.hasTerminalArrival(updated)
                        }
                    }
                }
                IosAutoRecordFixResult(true, wroteTrack, wroteStation, if (arrived) "arrived" else null,
                    active.target.ifBlank { null }, accepted.point.latitude, accepted.point.longitude)
            }
        }

    private fun finish(reason: String): IosAutoRecordFixResult {
        run = null
        writer.reset()
        return IosAutoRecordFixResult(finishReason = reason)
    }

    private companion object { const val MAX_DURATION = 12 * 60 * 60_000L }
}
