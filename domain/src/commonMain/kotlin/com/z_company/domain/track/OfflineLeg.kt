package com.z_company.domain.track

import com.z_company.domain.util.TrainMapRoute

/*
 * Плечо без сети: расстояние, координаты крайних станций и промежуточные станции берутся из участков советника, уже
 * скачанных на телефон (экран «Скачанные участки»). Чистая логика KMP. Работает, когда обе станции плеча лежат на оси
 * ОДНОГО участка, в любом направлении; плечо через несколько участков здесь не собирается.
 */

/** Станция плеча, найденная по оси участка. [kmFromStart] - расстояние от станции отправления плеча, км. */
data class OfflineLegStation(val name: String, val lat: Double?, val lon: Double?, val kmFromStart: Double)

/** Плечо, определённое по скачанному участку. [stations] - только между крайними, по порядку от отправления к прибытию. */
data class OfflineLegResult(
    val sectionId: String,
    val sectionName: String,
    val lengthKm: Double,
    val departure: OfflineLegStation,
    val arrival: OfflineLegStation,
    val stations: List<OfflineLegStation>,
    /** Геометрия оси между крайними станциями по порядку плеча. */
    val line: List<Pair<Double, Double>>,
)

object OfflineLeg {
    /** Минимальное расстояние между станциями плеча, км: меньше - это одна и та же станция/дубль названия на оси. */
    private const val MIN_LENGTH_KM = 0.05

    private const val ROUTE_POINT_TOLERANCE_M = 400.0

    /**
     * Кратчайшее плечо по скачанному участку. Если для карты переданы [routePoints], ось должна
     * начинаться и заканчиваться у этих точек и проходить через промежуточные точки по порядку.
     */
    fun determine(
        sections: Collection<SectionProfile>,
        from: String,
        to: String,
        routePoints: List<Pair<Double, Double>> = emptyList(),
    ): OfflineLegResult? {
        if (from.isBlank() || to.isBlank() || SectionPicker.sameStation(from, to)) return null
        return sections.asSequence()
            .mapNotNull { build(it, from, to) }
            .filter { routePoints.isEmpty() || followsRoute(it.line, routePoints) }
            .minByOrNull { it.lengthKm }
    }

    private fun followsRoute(line: List<Pair<Double, Double>>, points: List<Pair<Double, Double>>): Boolean {
        if (line.size < 2 || points.size < 2) return false
        val (startLat, startLon) = points.first()
        val (endLat, endLon) = points.last()
        if (TrackAnalysis.distanceM(startLat, startLon, line.first().first, line.first().second) > ROUTE_POINT_TOLERANCE_M ||
            TrackAnalysis.distanceM(endLat, endLon, line.last().first, line.last().second) > ROUTE_POINT_TOLERANCE_M
        ) return false

        val cumulative = TrainMapRoute.cumulativeM(line)
        var previous = 0.0
        var segment = 0
        for (index in 1 until points.lastIndex) {
            val (lat, lon) = points[index]
            val projection = TrainMapRoute.project(line, cumulative, lat, lon, fromSegment = segment) ?: return false
            if (projection.offsetM > ROUTE_POINT_TOLERANCE_M || projection.alongM < previous) return false
            previous = projection.alongM
            segment = projection.segment
        }
        return true
    }

    private fun build(section: SectionProfile, from: String, to: String): OfflineLegResult? {
        val a = section.stations.firstOrNull { SectionPicker.sameStation(it.name, from) } ?: return null
        val b = section.stations.firstOrNull { SectionPicker.sameStation(it.name, to) } ?: return null
        val length = kotlin.math.abs(b.km - a.km)
        if (length < MIN_LENGTH_KM) return null
        val forward = b.km > a.km
        fun station(s: SectionStation): OfflineLegStation {
            val point = if (s.lat != null && s.lon != null) s.lat to s.lon else SectionAxisPoint.at(section, s.km)
            return OfflineLegStation(s.name, point?.first, point?.second, kotlin.math.abs(s.km - a.km))
        }
        val lo = minOf(a.km, b.km)
        val hi = maxOf(a.km, b.km)
        val between = section.stations
            .filter { it !== a && it !== b && it.km > lo + 1e-9 && it.km < hi - 1e-9 }
            .sortedBy { if (forward) it.km else -it.km }
            .filter { !SectionPicker.sameStation(it.name, a.name) && !SectionPicker.sameStation(it.name, b.name) }
            // На оси бывают платформы/пути с одним названием подряд - в плече одна станция.
            .fold(emptyList<SectionStation>()) { acc, st -> if (acc.lastOrNull()?.let { SectionPicker.sameStation(it.name, st.name) } == true) acc else acc + st }
            .map(::station)
        val line = AxisSlice.smooth(section.axis.points, a.km, b.km)
            .let { if (forward) it else it.asReversed() }
        return OfflineLegResult(section.id, section.name, length, station(a), station(b), between, line)
    }
}

/** Координаты точки оси участка по километру (когда у станции в данных участка нет своих координат). */
internal object SectionAxisPoint {
    fun at(section: SectionProfile, km: Double): Pair<Double, Double>? = AxisSlice.pointAt(section.axis.points, km)
}
