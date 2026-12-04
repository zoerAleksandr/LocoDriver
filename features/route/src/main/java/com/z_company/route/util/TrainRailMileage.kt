package com.z_company.route.util

import com.z_company.domain.util.ServicePhaseStationsMerge.normalizeName
import com.z_company.repository.remote_rest.response.OsmStationCandidate
import com.z_company.route.viewmodel.StationFormState

internal data class RailMileageStop(val id: String, val name: String)

internal data class TrainRailMileageRoute(val stops: List<RailMileageStop>)

internal fun List<OsmStationCandidate>.singleExactMileageStation(name: String): OsmStationCandidate? {
    val key = normalizeName(name)
    return singleOrNull { !it.approximate && normalizeName(it.name) == key }
}

internal fun trainRailMileageRoute(stations: List<StationFormState>): TrainRailMileageRoute {
    val named = stations.filter { !it.station.data.isNullOrBlank() }
    val endpoints = if (named.size >= 2) listOf(named.first(), named.last()) else named
    return TrainRailMileageRoute(endpoints.map { RailMileageStop(it.id, it.station.data.orEmpty().trim()) })
}
