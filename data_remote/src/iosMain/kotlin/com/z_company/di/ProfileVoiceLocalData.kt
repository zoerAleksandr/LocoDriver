package com.z_company.di

import com.z_company.domain.brake.BrakeCertificateEngine
import com.z_company.domain.brake.storage.BrakeCertificateRepository
import com.z_company.domain.brake.storage.BrakeCertificateUseCase
import com.z_company.domain.entities.route.UtilsForEntities.findCurrentRoute
import com.z_company.domain.track.BrakeTestAnnouncements
import com.z_company.domain.track.WorkSessionPolicy
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import kotlin.time.Clock

data class ProfileVoiceTrainContext(
    val workStartedMs: Long,
    val stations: List<BrakeTestAnnouncements.StationTimes>,
    val certifiedSpeedKmh: Int?,
)

/** Read-only access to the already installed local route and VU-45 repositories, not to the server. */
object ProfileVoiceLocalData : KoinComponent {
    @OptIn(kotlin.time.ExperimentalTime::class)
    @Throws(Exception::class)
    suspend fun forTrain(routeId: String, trainId: String): ProfileVoiceTrainContext? = withContext(Dispatchers.Default) {
        if (routeId.isBlank() || trainId.isBlank()) return@withContext null
        val koin = getKoin()
        val now = Clock.System.now().toEpochMilliseconds()
        val settings = koin.get<SettingsUseCase>().getUserSettingFlow().first()
        val route = koin.get<RouteUseCase>().getListRoutes().findCurrentRoute(now, settings)
            ?.takeIf { it.basicData.id == routeId && WorkSessionPolicy.isActive(it.basicData.timeEndWork, now) }
            ?: return@withContext null
        val start = route.basicData.timeStartWork?.takeIf { it > 0 && it <= now } ?: return@withContext null
        val train = route.trains.singleOrNull { it.trainId == trainId && it.basicId == routeId } ?: return@withContext null
        val certificates = koin.get<BrakeCertificateRepository>()
        val record = certificates.getByTrain(trainId)?.takeIf { !it.isDeleted && it.trainId == trainId && it.routeId == routeId }
        val certificate = record?.let { BrakeCertificateUseCase(certificates).decode(it) }
            ?.takeIf { (it.trainId == null || it.trainId == trainId) && (it.routeId == null || it.routeId == routeId) }
        val stations = train.stations.map {
            BrakeTestAnnouncements.StationTimes(it.orderIndex, it.timeArrival, it.timeDeparture,
                it.stationId, it.stationName.orEmpty(), it.isFinalStation)
        }
        ProfileVoiceTrainContext(start, stations, certificate?.let(BrakeCertificateEngine::blankSpeedKmh))
    }
}
