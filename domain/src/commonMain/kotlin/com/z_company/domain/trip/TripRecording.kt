package com.z_company.domain.trip

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.z_company.domain.track.newContribSessionId
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Поездка advisor_trip (согласие №2 «Передавать обезличенные данные»): запись GPS-трека
 * во время сеанса «АВТО» + события выбора пути в расхождениях, направление и номер поезда.
 * Сервер - POST /v1/advisor/trips (TripUploadRequest, таблица advisor_trip): точки компактными
 * массивами [tMs, lat, lon, speedKmh, altM, baroAltM|null, accM], до 60 000 точек.
 * Запись только при включённом согласии №2 (гейт на вызывающей стороне); без него
 * ничего не пишется ни в память, ни на диск.
 */

/** Точка трека поездки за сеанс «АВТО» (плотность как у GPS: ~1 с). */
@Serializable
data class TripPointSample(
    val tMs: Long,
    val lat: Double,
    val lon: Double,
    val speedKmh: Double? = null,
    val altM: Double? = null,
    val baroM: Double? = null,
    val accM: Double? = null,
)

/** Стоянка: прибытие (StopEvent «АВТО») и отправление, если поездка закончилась позже. */
@Serializable
data class TripStopSample(
    val stationName: String,
    val lat: Double,
    val lon: Double,
    val arrivedAtMs: Long,
    val departedAtMs: Long? = null,
)

/** Событие выбора пути в расхождении: автовыбор советника или ручной выбор машиниста. */
@Serializable
data class TripChoiceSample(
    val divergenceId: String,
    val trackId: String,
    val trackLabel: String? = null,
    val atMs: Long,
    /** `auto` | `manual`. */
    val source: String = "auto",
)

/**
 * Поездка целиком: временный файл до успешной отправки, затем удаляется из хранилища.
 * Дистанция и скорости вычисляются из точек при отправке ([TripStats]), в файл не пишутся.
 */
@Serializable
data class TripSessionData(
    val id: String = newContribSessionId(),
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val points: List<TripPointSample> = emptyList(),
    val stops: List<TripStopSample> = emptyList(),
    val choices: List<TripChoiceSample> = emptyList(),
    val trainNumber: String? = null,
    /** Последнее известное направление вдоль оси участка (false - по возрастанию км). */
    val reversed: Boolean? = null,
)

/** Временное хранилище поездок (НЕ Track.db): живёт до успешной отправки, затем удаляется. */
interface TripStore {
    fun save(session: TripSessionData)
    fun pendingIds(): List<String>
    fun load(id: String): TripSessionData?
    fun delete(id: String)
    fun clear()
}

/** JSON-формат файла поездки (kotlinx.serialization; незнакомые поля при чтении игнорируются). */
object TripText {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeSession(session: TripSessionData): String = json.encodeToString(TripSessionData.serializer(), session)

    fun decodeSession(text: String): TripSessionData? = runCatching {
        json.decodeFromString(TripSessionData.serializer(), text)
    }.getOrNull()
}

/** Дистанция и скорости поездки по точкам (haversine по возрастанию времени). */
object TripStats {
    private const val EARTH_R_M = 6_371_000.0

    fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * EARTH_R_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** (дистанция км, макс скорость км/ч); телепорты (>[MAX_SEGMENT_SPEED_KMH]) в дистанцию не попадают. */
    fun distanceAndMaxSpeed(points: List<TripPointSample>): Pair<Double, Double> {
        var distanceM = 0.0
        var maxSpeed = 0.0
        for (i in points.indices) {
            points[i].speedKmh?.let { if (it > maxSpeed) maxSpeed = it }
            if (i == 0) continue
            val a = points[i - 1]
            val b = points[i]
            val dt = (b.tMs - a.tMs) / 1000.0
            val d = haversineM(a.lat, a.lon, b.lat, b.lon)
            if (dt > 0 && d / dt * 3.6 <= MAX_SEGMENT_SPEED_KMH) distanceM += d
        }
        return distanceM / 1000.0 to maxSpeed
    }

    /** Средняя скорость по всей поездке: дистанция / (конец - начало). */
    fun averageSpeedKmh(distanceKm: Double, startedAtMs: Long, endedAtMs: Long?): Double {
        if (endedAtMs == null) return 0.0
        val hours = (endedAtMs - startedAtMs).coerceAtLeast(1_000L) / 3_600_000.0
        return if (hours > 0) distanceKm / hours else 0.0
    }

    const val MAX_SEGMENT_SPEED_KMH = 200.0
}

/**
 * Буфер поездки за сеанс «АВТО»: точки без прореживания (плотность GPS), стоянки парой
 * прибытие/отправление, события выбора пути (дедуп: тот же путь в том же расхождении подряд -
 * не событие), направление и номер поезда. Не потокобезопасен - вызывать под внешней блокировкой.
 */
class TripSessionBuffer(private val maxPoints: Int = MAX_POINTS) {
    private val points = ArrayList<TripPointSample>()
    private val stops = ArrayList<TripStopSample>()
    private val choices = ArrayList<TripChoiceSample>()
    private var trainNumber: String? = null
    private var reversed: Boolean? = null
    private var lastChoice: Pair<String, String>? = null

    val size: Int get() = points.size

    /** Точка: дубли времени и точки сверх [maxPoints] (потолок сервера) отбрасываются. */
    fun addPoint(sample: TripPointSample): Boolean {
        if (points.isNotEmpty() && points.last().tMs == sample.tMs) return false
        if (points.size >= maxPoints) return false
        points += sample
        return true
    }

    /** Прибытие: та же открытая стоянка подряд не дублируется. */
    fun addStopArrival(stationName: String, lat: Double, lon: Double, atMs: Long) {
        val last = stops.lastOrNull()
        if (last != null && last.departedAtMs == null && last.stationName == stationName) return
        stops += TripStopSample(stationName, lat, lon, atMs)
    }

    /** Отправление: последней открытой стоянке. */
    fun addStopDeparture(atMs: Long) {
        val last = stops.lastOrNull()?.takeIf { it.departedAtMs == null } ?: return
        stops[stops.size - 1] = last.copy(departedAtMs = atMs)
    }

    fun setTrainNumber(number: String?) {
        if (!number.isNullOrBlank()) trainNumber = number
    }

    /** Выбор пути: подряд тот же (расхождение, путь) - не новое событие. */
    fun addChoice(divergenceId: String, trackId: String, trackLabel: String?, atMs: Long, source: String) {
        if (lastChoice == divergenceId to trackId) return
        lastChoice = divergenceId to trackId
        choices += TripChoiceSample(divergenceId, trackId, trackLabel, atMs, source)
    }

    /** Направление: последнее известное (last-wins). */
    fun setDirection(value: Boolean) {
        reversed = value
    }

    /** Сеанс закончен: собрать поездку и начать новый сеанс. null - точек меньше двух. */
    fun finish(endedAtMs: Long): TripSessionData? {
        if (points.size < 2) return null
        val session = TripSessionData(
            id = newContribSessionId(),
            startedAtMs = points.first().tMs,
            endedAtMs = endedAtMs,
            points = points.toList(),
            stops = stops.toList(),
            choices = choices.toList(),
            trainNumber = trainNumber,
            reversed = reversed,
        )
        clear()
        return session
    }

    fun clear() {
        points.clear(); stops.clear(); choices.clear()
        trainNumber = null; reversed = null; lastChoice = null
    }

    companion object {
        /** Потолок точек сервера - 60 000 (MAX_TRIP_POINTS); запас на служебные поля. */
        const val MAX_POINTS = 58_000
    }
}

/**
 * Сеанс поездки, общий для слоёв: точки пишет «АВТО» ([com.z_company.route.autorecord.AutoRecordManager]),
 * события выбора пути и направление - профиль ([com.z_company.route.component.servicephase.ProfileModel]),
 * согласие №2 проверяет вызывающая сторона. Сеанс начинается с первой точки, заканчивается [drainSession].
 */
object TripJournal {
    private val lock = Any()
    private var buffer: TripSessionBuffer? = null

    fun isActive(): Boolean = synchronized(lock) { buffer != null }

    /** Явное начало сеанса (не обязательно: первая точка начинает сама). */
    fun begin() {
        synchronized(lock) { if (buffer == null) buffer = TripSessionBuffer() }
    }

    /** Точка трека; сеанс без буфера начинается с первой точки. */
    fun recordPoint(sample: TripPointSample) {
        synchronized(lock) {
            val b = buffer ?: TripSessionBuffer().also { buffer = it }
            b.addPoint(sample)
        }
    }

    fun recordStopArrival(stationName: String, lat: Double, lon: Double, atMs: Long) {
        synchronized(lock) { buffer?.addStopArrival(stationName, lat, lon, atMs) }
    }

    fun recordStopDeparture(atMs: Long) {
        synchronized(lock) { buffer?.addStopDeparture(atMs) }
    }

    fun setTrainNumber(number: String?) {
        synchronized(lock) { buffer?.setTrainNumber(number) }
    }

    fun recordChoice(divergenceId: String, trackId: String, trackLabel: String?, atMs: Long, source: String) {
        synchronized(lock) { buffer?.addChoice(divergenceId, trackId, trackLabel, atMs, source) }
    }

    fun recordDirection(value: Boolean) {
        synchronized(lock) { buffer?.setDirection(value) }
    }

    /** Сеанс закончен: забрать поездку (null - точек меньше двух) и начать новый сеанс. */
    fun drainSession(endedAtMs: Long): TripSessionData? = synchronized(lock) {
        buffer?.finish(endedAtMs)
    }

    /** Отзыв согласия / сброс: накопленное забыть, сеанс закрыть. */
    fun clearSession() = synchronized(lock) {
        buffer?.clear()
        buffer = null
    }
}
