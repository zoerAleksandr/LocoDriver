package com.z_company.iosapp.viewmodel

import com.z_company.domain.autorecord.TrainOrdering
import com.z_company.core.ResultState
import com.z_company.domain.brake.BrakeCategory
import com.z_company.domain.brake.BrakeCertificateData
import com.z_company.domain.brake.storage.BrakeCertificateRepository
import com.z_company.domain.brake.storage.BrakeCertificateUseCase
import com.z_company.domain.entities.route.Train
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.ServicePhaseStation
import com.z_company.domain.entities.setting.ServicePhaseStationSource
import com.z_company.domain.entities.route.UtilsForEntities.findCurrentRoute
import com.z_company.domain.track.SpeedProfile
import com.z_company.domain.track.SpeedScale
import com.z_company.domain.track.TrackRepository
import com.z_company.domain.track.TrackAnalysis
import com.z_company.domain.track.StationTimes
import com.z_company.domain.track.TrainStopMark
import com.z_company.domain.track.TrackPoint
import com.z_company.domain.track.TrainLeg
import com.z_company.domain.track.SectionPicker
import com.z_company.domain.use_cases.StationDirectoryUseCase
import com.z_company.domain.util.TrainMapRoute
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.use_cases.TrainUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** §4, §6.9: карта с Главной привязана к выбранному поезду, либо открывается без поезда. */
data class IosTrainMapSelection(
    val routeId: String?,
    val selectedTrainId: String?,
    val trains: List<IosTrainMapTrain>,
)

data class IosTrainMapTrain(val id: String, val label: String)

data class IosTrainProfileContext(val routeId: String?, val category: String, val trainNumber: String?, val leg: TrainLeg? = null, val phaseId: String? = null)

data class IosTrainMapCoordinate(val latitude: Double, val longitude: Double)

data class IosTrainMapTrack(
    val id: String,
    val coordinates: List<IosTrainMapCoordinate>,
    val rgb: Int,
)

/**
 * Первый слой iOS-карты: только чтение устройства. Не стартует GPS, не создаёт новый поезд
 * и не передаёт координаты на сервер. Профиль участка — отдельный источник.
 */
class IosTrainMapSource(
    private val routes: RouteUseCase,
    private val settings: SettingsUseCase,
    private val tracks: TrackRepository,
    private val trainLookup: TrainUseCase,
    private val stationDirectory: StationDirectoryUseCase,
    private val autoRecorder: IosTrainAutoRecordSource,
    private val certificates: () -> BrakeCertificateRepository,
) {
    @OptIn(kotlin.time.ExperimentalTime::class)
    @Throws(Exception::class)
    suspend fun homeSelection(recordingTrainId: String?): IosTrainMapSelection = withContext(Dispatchers.Default) {
        val userSettings = settings.getUserSettingFlow().first()
        val route = routes.getListRoutes().findCurrentRoute(Clock.System.now().toEpochMilliseconds(), userSettings)
        val trains = TrainOrdering.sortForDisplay(route?.trains.orEmpty())
        val trackEnds = trains.mapNotNull { train ->
            tracks.tracksForTrain(train.trainId).maxOfOrNull { it.endedAt }?.let { train.trainId to it }
        }.toMap()
        val selected = TrainOrdering.pickHomeMapTargetByActivity(trains, recordingTrainId, trackEnds)
        IosTrainMapSelection(
            routeId = route?.basicData?.id,
            selectedTrainId = selected?.trainId,
            trains = trains.mapIndexed { index, train ->
                val label = train.number?.trim()?.takeIf { it.isNotEmpty() } ?: "Поезд ${index + 1}"
                IosTrainMapTrain(train.trainId, label)
            },
        )
    }

    /** Только ключ рейса и категория выбранного локального поезда; справка не возвращается в Swift. */
    @Throws(Exception::class)
    suspend fun profileContext(trainId: String): IosTrainProfileContext = withContext(Dispatchers.Default) {
        val noTrain = IosTrainProfileContext(null, PROFILE_FREIGHT, null)
        if (trainId.isBlank()) return@withContext noTrain
        val train = (trainLookup.getTrainById(trainId).first { it !is ResultState.Loading } as? ResultState.Success)
            ?.data?.takeIf { it.trainId == trainId } ?: return@withContext noTrain
        // Train.trainId is the table's primary key and basicId is its route foreign key.
        val routeId = train.basicId.takeIf { it.isNotBlank() }
        val leg = train.servicePhase?.let { stored ->
            val saved = settings.getUserSetting().servicePhases.firstOrNull { it.id == stored.id } ?: stored
            val resolved = stationDirectory.resolve(saved)
            val from = resolved.departureStation.trim()
            val to = resolved.arrivalStation.trim()
            if (from.isNotEmpty() && to.isNotEmpty() && !SectionPicker.sameStation(from, to)) {
                TrainLeg(from, to, TrainMapRoute.stops(resolved))
            } else null
        }
        val byNumber = profileCategoryFromNumber(train.number)
        if (byNumber != null) return@withContext IosTrainProfileContext(routeId, byNumber, train.number, leg, train.servicePhase?.id)

        val certificate = if (routeId == null) null else runCatching {
            val repository = certificates()
            val found = repository.getByTrain(trainId)?.takeIf {
                !it.isDeleted && it.trainId == trainId && it.routeId == routeId
            }
            found?.let { BrakeCertificateUseCase(repository).decode(it) }
        }.getOrNull()
        IosTrainProfileContext(routeId, inferProfilePermanentSpeedCategory(train.number, certificate), train.number, leg, train.servicePhase?.id)
    }

    @Throws(Exception::class)
    suspend fun availableMapShoulders(): List<ServicePhase> =
        withContext(Dispatchers.Default) { stationDirectory.resolve(settings.getUserSetting().servicePhases) }

    @Throws(Exception::class)
    suspend fun selectMapShoulder(trainId: String, phaseId: String): Boolean = withContext(Dispatchers.Default) {
        if (trainId.isBlank()) return@withContext false
        val phase = settings.getUserSetting().servicePhases.firstOrNull { it.id == phaseId } ?: return@withContext false
        autoRecorder.selectShoulder(trainId, phase)
    }

    @Throws(Exception::class)
    suspend fun saveMapShoulder(
        phaseId: String?,
        from: IosMapStationChoice,
        to: IosMapStationChoice,
        via: List<IosMapStationChoice>,
        distanceKm: Int,
    ): ServicePhase? = withContext(Dispatchers.Default) {
        if (distanceKm !in 0..10_000 || SectionPicker.sameStation(from.name, to.name) || via.size > 20) return@withContext null
        val current = settings.getUserSetting()
        val old = current.servicePhases.firstOrNull { it.id == phaseId }
        if (phaseId != null && old == null) return@withContext null
        val next = (old ?: ServicePhase(departureStation = from.name, arrivalStation = to.name, distance = 0))
            .copy(departureStation = from.name, departurePoint = from.point, arrivalStation = to.name,
                arrivalPoint = to.point, distance = distanceKm, measuredSignature = null,
                intermediateStations = via.map { station ->
                    ServicePhaseStation(
                        name = station.name, latitude = station.point.latitude, longitude = station.point.longitude,
                        esr = station.point.esr, osmId = station.point.osmId, source = ServicePhaseStationSource.OSM,
                    )
                },
            )
        val list = if (old == null) current.servicePhases + next
            else current.servicePhases.map { if (it.id == next.id) next else it }
        val saved = settings.saveLocalEdit(current.copy(servicePhases = list)).first { it !is ResultState.Loading }
        if (saved !is ResultState.Success) null
        else {
            stationDirectory.rememberPhase(next)
            next
        }
    }

    /** Android uses the current fix first, then recent speed samples of this exact train. */
    @Throws(Exception::class)
    suspend fun mapEstimateSpeed(trainId: String, liveKmh: Double?, nowMs: Long): Double? = withContext(Dispatchers.Default) {
        val recentTracks = tracks.tracksForTrain(trainId).filter {
            it.endedAt >= nowMs - TrainMapRoute.Eta.WINDOW_MS
        }
        val points = recentTracks.flatMap { tracks.points(it.trackId) }.filter { it.timeMs <= nowMs }
        TrainMapRoute.etaSpeedKmh(liveKmh, points, nowMs)
    }

    @Throws(Exception::class)
    suspend fun mapStopsForTrain(trainId: String): List<TrainStopMark> = withContext(Dispatchers.Default) {
        if (trainId.isBlank()) return@withContext emptyList()
        val train = (trainLookup.getTrainById(trainId).first { it !is ResultState.Loading } as? ResultState.Success)?.data
            ?.takeIf { it.trainId == trainId } ?: return@withContext emptyList()
        val stations = train.stations.map { StationTimes(it.stationName, it.timeArrival, it.timeDeparture, it.isPassingStation) }
        val points = tracks.tracksForTrain(trainId).map { tracks.points(it.trackId).sortedBy(TrackPoint::timeMs) }
        TrackAnalysis.stopMarks(points.flatten().sortedBy(TrackPoint::timeMs),
            points.flatMap(TrackAnalysis::detectDwells), stations)
    }

    @Throws(Exception::class)
    suspend fun mapTrackPoint(trainId: String, latitude: Double, longitude: Double): TrackPoint? = withContext(Dispatchers.Default) {
        tracks.tracksForTrain(trainId).mapNotNull {
            TrackAnalysis.nearestOnTrack(tracks.points(it.trackId).sortedBy(TrackPoint::timeMs), latitude, longitude, 100.0, 60.0)
        }.minByOrNull { TrackAnalysis.distanceM(latitude, longitude, it.latitude, it.longitude) }
    }

    /** Сохраняет границы локальных записей; экран не рисует вымышленную линию между сеансами. */
    @Throws(Exception::class)
    suspend fun tracksForTrain(trainId: String): List<IosTrainMapTrack> = withContext(Dispatchers.Default) {
        // Empty id is the existing local-only standalone track key.
        val train = routes.getListRoutes().asSequence().flatMap { it.trains.asSequence() }
            .firstOrNull { it.trainId == trainId }
        val scale = if (SpeedScale.isPassengerTrain(train)) SpeedProfile.PASSENGER else SpeedProfile.FREIGHT
        buildList {
            for (track in tracks.tracksForTrain(trainId).sortedBy { it.startedAt }) {
                var previous: IosTrainMapCoordinate? = null
                var previousTime = 0L
                var path = mutableListOf<IosTrainMapCoordinate>()
                var rgb = SpeedScale.UNKNOWN_RGB
                var run = 0
                fun finish() {
                    if (path.isNotEmpty()) add(IosTrainMapTrack("${track.trackId}:${run++}", path, rgb))
                    path = mutableListOf()
                }
                for (point in tracks.points(track.trackId).sortedBy { it.timeMs }) {
                    if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) {
                        finish()
                        previous = null
                        continue
                    }
                    val current = IosTrainMapCoordinate(point.latitude, point.longitude)
                    val speed = point.speedKmh?.takeIf { it.isFinite() }
                    val currentRgb = SpeedScale.rgb(speed, scale)
                    val last = previous
                    if (last == null || point.timeMs - previousTime > 5 * 60 * 1000L) {
                        finish()
                        rgb = currentRgb
                    } else if (currentRgb != rgb) {
                        // Точка на стыке общая, но ни временной разрыв, ни разные записи не соединяем.
                        if (path.size >= 2) finish() else path.clear()
                        path.add(last)
                        rgb = currentRgb
                    }
                    path.add(current)
                    previous = current
                    previousTime = point.timeMs
                }
                finish()
            }
        }
    }
}

private const val PROFILE_FREIGHT = "freight"
private const val PROFILE_EMPTY = "freightEmpty"
private const val PROFILE_PASSENGER = "passenger"

/** Android PermanentSpeed.defaultPermanentSpeedCategory: номер, затем заполненная ВУ-45. */
internal fun inferProfilePermanentSpeedCategory(number: String?, certificate: BrakeCertificateData?): String {
    profileCategoryFromNumber(number)?.let { return it }
    val pressures = certificate?.let { data ->
        if (data.rowsMode) data.rows.filter { (it.axles.trim().toIntOrNull() ?: 0) > 0 }.map { it.pressure }
        else listOf(data.avgPressure)
    }.orEmpty()
    val isEmpty = pressures.any { raw ->
        raw.trim().replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it > 0 && it < 4.5 } == true
    }
    return if (isEmpty) PROFILE_EMPTY else PROFILE_FREIGHT
}

private fun profileCategoryFromNumber(number: String?): String? {
    val parsed = BrakeCategory.parseTrainNumber(number) ?: return null
    if (SpeedScale.isPassengerTrain(Train(number = parsed.toString()))) return PROFILE_PASSENGER
    if (parsed in 9301..9498 || parsed in 9001..9098) return PROFILE_EMPTY
    return null
}
