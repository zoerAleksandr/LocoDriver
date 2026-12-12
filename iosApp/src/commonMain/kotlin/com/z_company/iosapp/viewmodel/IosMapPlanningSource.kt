package com.z_company.iosapp.viewmodel

import com.z_company.domain.track.TrackPoint
import com.z_company.domain.util.ArrivalPlan
import com.z_company.domain.util.GeoFix
import com.z_company.domain.util.PlanTarget
import com.z_company.domain.util.TrainMapRoute
import com.z_company.domain.util.TrainMapStop
import com.z_company.iosapp.session.AuthSessionHolder
import com.z_company.repository.remote_rest.RemoteRestClient
import com.z_company.repository.remote_rest.response.LatLon
import com.z_company.repository.remote_rest.response.RouteLengthRequest
import com.z_company.repository.remote_rest.response.ServicePhaseLookupRequest
import com.z_company.domain.entities.setting.ServicePhasePoint
import kotlinx.coroutines.withTimeout

data class IosMapRailVariant(
    val id: String,
    val lengthKm: Double,
    val points: List<IosTrainMapCoordinate>,
    val via: List<String>,
)

data class IosMapGoalResult(
    val status: String,
    val distanceM: Double? = null,
    val requiredKmh: Double? = null,
    val expectedMs: Long? = null,
)

data class IosMapEta(
    val nextStop: String,
    val nextMeters: Double,
    val terminalMeters: Double,
    val nextMs: Long?,
    val terminalMs: Long?,
)

data class IosMapStationChoice(
    val name: String,
    val detail: String,
    val point: ServicePhasePoint,
)

/** Read-only rail geometry from the existing endpoint and shared Android point/ETA rules. */
class IosMapPlanningSource(private val authSession: AuthSessionHolder) {
    @Throws(Exception::class)
    suspend fun routes(stops: List<TrainMapStop>): List<IosMapRailVariant> {
        require(stops.size in 2..120)
        require(stops.all { it.latitude in -85.0..85.0 && it.longitude in -180.0..180.0 })
        require(stops.distinctBy { it.latitude to it.longitude }.size >= 2)
        val start = stops.first()
        val end = stops.last()
        val reverse = stops.size == 2 && (start.latitude > end.latitude ||
            (start.latitude == end.latitude && start.longitude > end.longitude))
        val ordered = if (reverse) stops.asReversed() else stops
        val bearer = authSession.currentBearer()
        val response = withTimeout(30_000) {
            RemoteRestClient.remoteRestApi.measureRouteLength(
                bearer,
                RouteLengthRequest(ordered.map { LatLon(it.latitude, it.longitude) },
                    withGeometry = true, alternatives = if (stops.size == 2) 3 else 1),
            )
        }
        check(authSession.currentBearer() == bearer)
        fun points(geometry: List<List<Double>>): List<IosTrainMapCoordinate> {
            if (geometry.size !in 2..100_000 || geometry.any {
                    it.size < 2 || it[0] !in -85.0..85.0 || it[1] !in -180.0..180.0
                }) return emptyList()
            return (if (reverse) geometry.asReversed() else geometry).map { IosTrainMapCoordinate(it[0], it[1]) }
        }
        return response.routes.take(3).mapNotNull { route ->
            val geometry = points(route.geometry)
            if (geometry.size < 2 || !route.lengthKm.isFinite() || route.lengthKm <= 0) null
            else IosMapRailVariant(route.id, route.lengthKm, geometry,
                route.viaStations.map { it.name }.let { if (reverse) it.asReversed() else it })
        }.ifEmpty {
            val geometry = points(response.geometry)
            if (geometry.size >= 2 && response.lengthKm.isFinite() && response.lengthKm > 0) {
                listOf(IosMapRailVariant("single", response.lengthKm, geometry, emptyList()))
            } else emptyList()
        }
    }

    @Throws(Exception::class)
    suspend fun lookupStation(name: String): List<IosMapStationChoice> {
        val query = name.trim()
        if (query.length !in 2..100) return emptyList()
        val bearer = authSession.currentBearer()
        val response = withTimeout(20_000) {
            RemoteRestClient.remoteRestApi.lookupServicePhaseStation(bearer,
                ServicePhaseLookupRequest(name = query, limit = 12))
        }
        check(authSession.currentBearer() == bearer)
        return response.candidates.filter {
            it.latitude in -85.0..85.0 && it.longitude in -180.0..180.0 && it.name.isNotBlank()
        }.map {
            IosMapStationChoice(it.name, listOfNotNull(it.region, it.esr).joinToString(" · "),
                ServicePhasePoint(it.latitude, it.longitude, it.osmId, it.esr))
        }
    }

    private fun line(points: List<IosTrainMapCoordinate>) = points.map { it.latitude to it.longitude }

    fun targetStops(stops: List<TrainMapStop>, points: List<IosTrainMapCoordinate>, fix: GeoFix?) =
        ArrivalPlan.targetStops(stops, line(points), fix)

    fun targetAt(stops: List<TrainMapStop>, points: List<IosTrainMapCoordinate>, fix: GeoFix?,
                 latitude: Double, longitude: Double): PlanTarget? =
        (ArrivalPlan.resolveTap(stops, line(points), fix, latitude, longitude, 100.0, 250.0)
            as? ArrivalPlan.TapResult.Ahead)?.target

    fun goal(points: List<IosTrainMapCoordinate>, fix: GeoFix?, target: PlanTarget,
             nowMs: Long, plannedMs: Long, speedKmh: Double?, stopMin: Int): IosMapGoalResult {
        if (nowMs - plannedMs > ArrivalPlan.STALE_MS) return IosMapGoalResult("stale")
        return when (val distance = ArrivalPlan.distance(line(points), fix, target)) {
            is ArrivalPlan.PlanDistance.Ahead -> {
                val evaluation = ArrivalPlan.evaluate(nowMs, distance.meters, plannedMs, speedKmh, stopMin)
                IosMapGoalResult(evaluation.status.name, distance.meters, evaluation.requiredKmh, evaluation.expectedMs)
            }
            ArrivalPlan.PlanDistance.Arrived -> IosMapGoalResult("arrived")
            ArrivalPlan.PlanDistance.OffRail -> IosMapGoalResult("offRail")
            ArrivalPlan.PlanDistance.TargetNotOnLine -> IosMapGoalResult("wrongLine")
            ArrivalPlan.PlanDistance.NoFix -> IosMapGoalResult("noFix")
            ArrivalPlan.PlanDistance.NoLine -> IosMapGoalResult("noLine")
        }
    }

    fun eta(stops: List<TrainMapStop>, points: List<IosTrainMapCoordinate>, fix: GeoFix?,
            speedKmh: Double?, nowMs: Long): IosMapEta? {
        val track = line(points)
        val current = fix ?: return null
        val projection = TrainMapRoute.project(track, TrainMapRoute.cumulativeM(track), current.latitude, current.longitude)
            ?: return null
        if (projection.offsetM > TrainMapRoute.SNAP_TOLERANCE_M) return null
        val progress = TrainMapRoute.progress(stops, track, current) ?: return null
        val station = stops.getOrNull(progress.nextIndex) ?: return null
        val speed = TrainMapRoute.etaSpeedKmh(speedKmh, emptyList<TrackPoint>(), nowMs)
        return IosMapEta(station.name, progress.nextDistanceM, progress.terminalDistanceM,
            TrainMapRoute.Eta.arrivalMs(nowMs, progress.nextDistanceM, speed),
            TrainMapRoute.Eta.arrivalMs(nowMs, progress.terminalDistanceM, speed))
    }
}
