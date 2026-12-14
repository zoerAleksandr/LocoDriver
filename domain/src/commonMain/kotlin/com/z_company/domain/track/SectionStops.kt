package com.z_company.domain.track

import com.z_company.domain.entities.setting.ServicePhaseStationKind
import com.z_company.domain.util.TrainMapStop

/**
 * Станции участка как остановки маршрута карты («участок = плечо», SCREEN_SPECS §6.9): весь участок от первой до
 * последней станции. Координаты — собственные станции участка, у которых их нет — точка оси на километре станции.
 * Крайние станции — без типа (как станции плеча), промежуточные — станции.
 */
object SectionStops {
    fun from(section: SectionProfile): List<TrainMapStop> {
        if (section.stations.size < 2) return emptyList()
        val sorted = section.stations.sortedBy { it.km }
        val out = ArrayList<TrainMapStop>(sorted.size)
        sorted.forEachIndexed { i, st ->
            val lat = st.lat?.takeIf { st.lon != null }
            val lon = st.lon?.takeIf { st.lat != null }
            val point = if (lat != null && lon != null) lat to lon else AxisSlice.pointAt(section.axis.points, st.km)
            val (pLat, pLon) = point ?: return emptyList()
            out += TrainMapStop(
                name = st.name,
                latitude = pLat,
                longitude = pLon,
                kind = if (i == 0 || i == sorted.lastIndex) null else ServicePhaseStationKind.STATION,
            )
        }
        return out
    }
}
