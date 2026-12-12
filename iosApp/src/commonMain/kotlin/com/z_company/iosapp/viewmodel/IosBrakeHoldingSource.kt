package com.z_company.iosapp.viewmodel

import com.z_company.domain.brake.*
import com.z_company.domain.brake.storage.BrakeCertificateRepository
import com.z_company.domain.brake.storage.BrakeCertificateUseCase
import com.z_company.domain.entities.route.UtilsForEntities.findCurrentRoute
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.util.toFiniteDoubleOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class IosHoldingTrain(val trainId: String, val label: String, val weight: String?,
    val axles: String?, val locoWeight: String?, val slope: String?, val series: String?, val number: String?)
data class IosHoldingPrefill(val trains: List<IosHoldingTrain> = emptyList(), val issue: String? = null)

class IosBrakeHoldingSource(private val routes: RouteUseCase, private val settings: SettingsUseCase,
    private val certificates: BrakeCertificateRepository, private val series: LocomotiveSeriesRepository) {
    @Throws(Exception::class)
    suspend fun prefill(routeId: String?, trainId: String?, nowMs: Long): IosHoldingPrefill =
        withContext(Dispatchers.Default) {
            val list = routes.getListRoutes().filterNot { it.basicData.isDeleted }
            val route = if (routeId == null) list.findCurrentRoute(nowMs, settings.getUserSetting())
                else list.firstOrNull { it.basicData.id == routeId }
            if (route == null) return@withContext IosHoldingPrefill(issue = "Нет текущего маршрута")
            val trains = route.trains.filter { trainId == null || it.trainId == trainId }
            if (trains.isEmpty()) return@withContext IosHoldingPrefill(issue = "В маршруте нет выбранного поезда")
            val loco = route.locomotives.lastOrNull()
            val foundSeries = series.getAll().firstOrNull { it.name.trim().equals(loco?.series?.trim(), ignoreCase = true) }
            val mass = LocoSeriesDefaults.passportFor(loco?.series.orEmpty(), foundSeries).weightT
            val result = trains.mapIndexed { index, train ->
                val data = certificates.getByTrain(train.trainId)
                    ?.takeIf { !it.isDeleted && it.trainId == train.trainId && it.routeId == route.basicData.id }
                    ?.let(BrakeCertificateUseCase(certificates)::decode)
                IosHoldingTrain(train.trainId, train.number?.takeIf { it.isNotBlank() } ?: "Поезд ${index + 1}",
                    train.weight?.takeIf { (it.toFiniteDoubleOrNull() ?: 0.0) > 0 },
                    train.axle?.takeIf { (it.toIntOrNull() ?: 0) > 0 },
                    mass?.toString(), data?.slope?.slopeText?.filter(Char::isDigit)?.takeIf(String::isNotBlank),
                    loco?.series, loco?.number)
            }
            IosHoldingPrefill(result)
        }

    fun profileCandidates(catalog: IosAdvisorCatalogResult, latitude: Double, longitude: Double): List<IosAdvisorSectionSummary> =
        catalog.sections.filter { summary ->
            summary.matchSummary.hasProfile && summary.matchSummary.box?.let {
                it.distanceM(latitude, longitude) <= 35.0
            } == true
        }

    @Throws(Exception::class)
    suspend fun nearestStation(latitude: Double, longitude: Double, token: String): String? {
        val lookup = com.z_company.repository.remote_rest.RemoteRailStationLookup(
            com.z_company.repository.remote_rest.RemoteRestClient.remoteRestApi, bearerToken = { token },
        )
        return (lookup.nearestAlongRail(latitude, longitude, 5_000.0, emptyList())
            as? com.z_company.domain.util.RailLookupResult.Found)?.station?.name
    }

    fun calculate(weight: String, loco: String, axes: String, slope: String, shoes: String, mode: Int): HoldingResult? {
        val w = weight.toFiniteDoubleOrNull()?.takeIf { it > 0 && it <= 100_000 } ?: return null
        val l = loco.toFiniteDoubleOrNull()?.takeIf { it in 0.0..10_000.0 } ?: return null
        val s = slope.toFiniteDoubleOrNull()?.takeIf { it in 0.0..40.0 } ?: return null
        val a = axes.toIntOrNull()?.takeIf { it in 1..10_000 }
        val count = if (shoes.isBlank()) 0 else shoes.toIntOrNull()?.takeIf { it in 0..100_000 } ?: return null
        val load = when (mode) {
            1 -> HoldingLoad.LOADED
            2 -> HoldingLoad.EMPTY
            else -> BrakeHolding.loadByAxleLoad(w, a) ?: return null
        }
        return BrakeHolding.calculate(HoldingInput(w, l, load, s, count, a))
    }
}
