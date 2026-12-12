package com.z_company.domain.track

/** Category is selected explicitly: an empty freight consist cannot be inferred from a train number. */
enum class PermanentSpeedCategory { FREIGHT, FREIGHT_EMPTY, PASSENGER }

/** Half-open interval on one known axis, in kilometres. Missing category values mean unknown. */
data class PermanentSpeedRange(
    val track: String,
    val fromKm: Double,
    val toKm: Double,
    val freight: Int? = null,
    val freightEmpty: Int? = null,
    val passenger: Int? = null,
) {
    fun speed(category: PermanentSpeedCategory): Int? = when (category) {
        PermanentSpeedCategory.FREIGHT -> freight
        PermanentSpeedCategory.FREIGHT_EMPTY -> freightEmpty
        PermanentSpeedCategory.PASSENGER -> passenger
    }
}

/** Ограничение для состава применяется к известным значениям пути и сохраняет пробелы в разметке. */
fun List<PermanentSpeedRange>.withTrainSpeedLimit(maxKmh: Int?): List<PermanentSpeedRange> {
    if (maxKmh == null) return this
    fun limit(speed: Int?) = speed?.takeIf { it in 1..250 }?.coerceAtMost(maxKmh)
    return map { it.copy(freight = limit(it.freight), freightEmpty = limit(it.freightEmpty), passenger = limit(it.passenger)) }
}

/**
 * Builds a speed series for the selected path. On ranges with only one mapped track,
 * use that track's own limits and keep its intervals bounded by the mapped range.
 */
fun permanentSpeedsAlongTrack(
    ranges: List<PermanentSpeedRange>,
    inventory: List<SectionTrackInventoryRange>,
    selectedTrack: String,
): List<PermanentSpeedRange> {
    val boundaries = inventory.flatMap { listOf(it.fromKm, it.toKm) }.distinct().sorted()
    return ranges.flatMap { range ->
        val points = listOf(range.fromKm) +
            boundaries.filter { it > range.fromKm && it < range.toKm } + range.toKm
        points.zipWithNext().mapNotNull { (from, to) ->
            val mapped = inventory.singleOrNull { from >= it.fromKm && to <= it.toKm }
            val track = if (mapped == null) selectedTrack
            else mapped.labels.singleOrNull() ?: selectedTrack.takeIf { it in mapped.labels }
            range.takeIf { it.track == track && from < to }
                ?.copy(track = selectedTrack, fromKm = from, toKm = to)
        }
    }
}

/** Returns a value only with complete, unambiguous data for the occupied interval. */
fun permanentSpeedForOccupiedRange(
    ranges: List<PermanentSpeedRange>, track: String?, category: PermanentSpeedCategory?, fromKm: Double, toKm: Double,
): Int? {
    if (track.isNullOrBlank() || category == null || !fromKm.isFinite() || !toKm.isFinite() || toKm < fromKm) return null
    val relevant = ranges.filter { it.track == track && it.fromKm.isFinite() && it.toKm.isFinite() && it.fromKm < it.toKm }
        .sortedBy { it.fromKm }
    if (fromKm == toKm) {
        val matches = relevant.filter { fromKm >= it.fromKm && fromKm < it.toKm }
        return matches.singleOrNull()?.speed(category)?.takeIf { it in 1..250 }
    }
    var cursor = fromKm
    var result: Int? = null
    for (range in relevant) {
        if (range.toKm <= fromKm || range.fromKm >= toKm) continue
        if (range.fromKm > cursor + 1e-9 || range.fromKm < cursor - 1e-9 && cursor > fromKm) return null
        val speed = range.speed(category)?.takeIf { it in 1..250 } ?: return null
        result = result?.let { minOf(it, speed) } ?: speed
        cursor = maxOf(cursor, range.toKm)
    }
    return result.takeIf { cursor >= toKm - 1e-9 }
}

/** Default only; the driver can override it. A pressure row must describe actual axles. */
fun defaultPermanentSpeedCategory(
    number: String?, certificate: com.z_company.domain.brake.BrakeCertificateData?,
): PermanentSpeedCategory {
    val n = com.z_company.domain.brake.BrakeCategory.parseTrainNumber(number)
    if (n != null && SpeedScale.isPassengerTrain(com.z_company.domain.entities.route.Train(number = n.toString())))
        return PermanentSpeedCategory.PASSENGER
    if (n != null && (n in 9301..9498 || n in 9001..9098)) return PermanentSpeedCategory.FREIGHT_EMPTY
    val pressures = certificate?.let { cert ->
        if (cert.rowsMode) cert.rows.filter { (it.axles.trim().toIntOrNull() ?: 0) > 0 }.map { it.pressure }
        else listOf(cert.avgPressure)
    }.orEmpty()
    if (pressures.any { raw -> raw.trim().replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it > 0 && it < 4.5 } == true })
        return PermanentSpeedCategory.FREIGHT_EMPTY
    return PermanentSpeedCategory.FREIGHT
}

/** A boundary on the chosen physical axis. Null speed is an explicit transition into a gap. */
data class PermanentSpeedChange(val axisKm: Double, val before: Int?, val after: Int?) {
    /**
     * Повышение (в том числе выход из зоны без данных): вступает в силу, когда хвост поезда вышел из старой зоны. Снижение
     * и вход в зону без данных - сразу под головой.
     */
    val waitsForTail: Boolean get() = before == null || (after != null && after > before)
}

/**
 * Отрезок оси, занятый поездом (хвост и голова), в порядке возрастания километров; длина поезда неизвестна - точка под
 * головой. Текущая постоянная скорость - на всём этом отрезке ([permanentSpeedForOccupiedRange]): под поездом одна зона -
 * её скорость; поезд стоит на границе снижения - уже новая (меньшая), поезд стоит на границе повышения - ещё прежняя,
 * пока хвост не выйдет из старой зоны (правило владельца: снижение - сразу, повышение - после хвоста).
 */
fun occupiedTrainRangeKm(headKm: Double, lengthKm: Double?, direction: Int): Pair<Double, Double>? {
    if (!headKm.isFinite() || direction == 0) return null
    val length = lengthKm?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val tailKm = headKm - direction * length
    return minOf(tailKm, headKm) to maxOf(tailKm, headKm)
}

/** Скорость всего состава. На границе голова уже в новой зоне, а хвост покинул прежнюю. */
fun permanentSpeedUnderTrain(
    ranges: List<PermanentSpeedRange>, track: String?, category: PermanentSpeedCategory?,
    headKm: Double, direction: Int, trainLengthKm: Double?,
): Int? {
    val length = trainLengthKm?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    // Сдвиг меньше миллиметра задаёт сторону границы и компенсирует округление при вычитании длины.
    val (from, to) = occupiedTrainRangeKm(headKm + direction * 1e-9, length, direction) ?: return null
    return permanentSpeedForOccupiedRange(ranges, track, category, from, to)
}

/**
 * Расстояние по ходу, пройдя которое знак на панели поменяется: до снижения - от головы до границы, до повышения - до
 * выхода хвоста из старой зоны. Не конечная ось или неизвестное направление - null.
 */
fun permanentSpeedChangeDistanceKm(change: PermanentSpeedChange, headKm: Double, direction: Int, trainLengthKm: Double?): Double? {
    if (!headKm.isFinite() || !change.axisKm.isFinite() || direction == 0) return null
    val distanceToBoundary = (change.axisKm - headKm) * direction
    val consistLength = trainLengthKm?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    return distanceToBoundary + if (change.waitsForTail) consistLength else 0.0
}

/** Расстояние от головы до границы смены по ходу, км - для предупреждения о смене (оно всегда считается от локомотива). */
fun permanentSpeedChangeAheadKm(change: PermanentSpeedChange, headKm: Double, direction: Int): Double? {
    if (!headKm.isFinite() || !change.axisKm.isFinite() || direction == 0) return null
    return (change.axisKm - headKm) * direction
}

/**
 * Ближайшая смена постоянной скорости впереди головы - только о ней даётся предупреждение: когда впереди короткая
 * промежуточная зона (80 → 60 на двести метров → 80), смена за ней не называется, пока голова не вошла в промежуточную
 * зону и предыдущая смена не стала ближайшей пройденной.
 */
fun nearestPermanentSpeedChange(changes: List<PermanentSpeedChange>, headKm: Double, direction: Int): PermanentSpeedChange? {
    if (!headKm.isFinite() || direction == 0) return null
    return changes.filter { (it.axisKm - headKm) * direction > 1e-9 }
        .minByOrNull { (it.axisKm - headKm) * direction }
}

/**
 * Изменения скорости всего состава в порядке движения. Координата относится к голове в момент смены.
 * Между проходами границ головой или хвостом набор скоростей под поездом постоянен.
 */
fun permanentSpeedChangesForTrain(
    ranges: List<PermanentSpeedRange>, track: String?, category: PermanentSpeedCategory?,
    sectionLengthKm: Double, direction: Int, trainLengthKm: Double?,
): List<PermanentSpeedChange> {
    val length = trainLengthKm?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    if (track.isNullOrBlank() || category == null || direction == 0 ||
        !sectionLengthKm.isFinite() || sectionLengthKm <= 0.0) return emptyList()
    val selected = ranges.filter { it.track == track && it.fromKm.isFinite() && it.toKm.isFinite() && it.fromKm < it.toKm }
    val boundaries = selected.flatMap { listOf(it.fromKm, it.toKm, it.fromKm + direction * length, it.toKm + direction * length) }
        .filter { it.isFinite() }.distinct().sortedBy { it * direction }
    val speeds = boundaries.zipWithNext { from, to ->
        permanentSpeedUnderTrain(selected, track, category, from + (to - from) / 2, direction, length)
    }
    return speeds.zipWithNext().mapIndexedNotNull { index, (before, after) ->
        val axisKm = boundaries[index + 1]
        if (before == after || axisKm <= 0.0 || axisKm >= sectionLengthKm) null
        else PermanentSpeedChange(axisKm, before, after)
    }
}

/** Последняя действующая смена между фиксами, включая заход в пробел данных. */
fun permanentSpeedChangeTakenEffect(
    previousHeadKm: Double, headKm: Double, direction: Int, changes: List<PermanentSpeedChange>,
): PermanentSpeedChange? {
    if (!previousHeadKm.isFinite() || !headKm.isFinite() || (headKm - previousHeadKm) * direction <= 1e-9) return null
    return changes.lastOrNull {
        (it.axisKm - previousHeadKm) * direction > 1e-9 && (it.axisKm - headKm) * direction <= 1e-9
    }
}

data class FutureSegmentSpeed(val speed: Int, val allFutureSegmentsSame: Boolean)

/** Allows the whole-section speed announcement once per section and travel direction. */
class WholeSectionSpeedAnnouncementGate {
    private val announced = mutableSetOf<String>()

    fun shouldAnnounce(sectionId: String, direction: Int): Boolean {
        if (sectionId.isBlank() || direction == 0) return false
        return announced.add("$sectionId|$direction")
    }

    fun reset() = announced.clear()
}

/**
 * Permanent speed of the stretch that starts after a passed station. If only the head has passed the station while the train is
 * still inside a temporary speed restriction, the phrase waits until the whole train leaves it ([Decision.Speak] with
 * `afterExit`) and sounds right after "end of restriction".
 */
class StationSpeedAnnouncement {
    sealed class Decision {
        /** Speak now; [afterExit] - the deferred phrase, the train has just left the restriction. */
        data class Speak(val station: SectionStation, val afterExit: Boolean) : Decision()
        data object Nothing : Decision()
    }

    private var deferred: SectionStation? = null

    /**
     * [passedStation] - the station axis the head crossed on this tick; [onRestriction] - any part of the train is on an active
     * speed restriction; [reset] - section, direction or train changed.
     */
    fun update(passedStation: SectionStation?, onRestriction: Boolean, reset: Boolean = false): Decision {
        if (reset) deferred = null
        if (passedStation != null) {
            deferred = null
            return if (onRestriction) {
                deferred = passedStation
                Decision.Nothing
            } else Decision.Speak(passedStation, afterExit = false)
        }
        val station = deferred ?: return Decision.Nothing
        if (onRestriction) return Decision.Nothing
        deferred = null
        return Decision.Speak(station, afterExit = true)
    }
}

/** Озвучка вступившей в силу скорости. Повышение ждёт выхода из временного ограничения всем составом. */
class PermanentSpeedAnnouncement {
    sealed class Decision {
        /** Speak now; [afterExit] - the deferred phrase, the train has just left the restriction. */
        data class Speak(val speed: Int, val increase: Boolean, val afterExit: Boolean) : Decision()
        data object Nothing : Decision()
    }

    private var pending: PermanentSpeedChange? = null
    private var waitedForExit = false

    fun update(
        change: PermanentSpeedChange?, currentSpeed: Int?, moving: Boolean, onRestriction: Boolean, reset: Boolean = false,
    ): Decision {
        if (reset || change != null) {
            pending = change
            waitedForExit = false
        }
        val next = pending ?: return Decision.Nothing
        val speed = next.after
        val previous = next.before
        if (speed == null || previous == null || speed != currentSpeed) {
            pending = null
            return Decision.Nothing
        }
        val increase = speed > previous
        if (increase && onRestriction) {
            waitedForExit = true
            return Decision.Nothing
        }
        if (!moving) return Decision.Nothing
        pending = null
        return Decision.Speak(speed, increase, afterExit = waitedForExit)
    }
}

fun stationsCrossed(previousHeadKm: Double, headKm: Double, direction: Int, stations: List<SectionStation>): List<SectionStation> {
    if (direction == 0 || !previousHeadKm.isFinite() || !headKm.isFinite() || (headKm - previousHeadKm) * direction <= 1e-9)
        return emptyList()
    return stations.filter { station ->
        station.km.isFinite() && (station.km - previousHeadKm) * direction >= -1e-9 &&
            (station.km - headKm) * direction <= 1e-9
    }.sortedBy { (it.km - previousHeadKm) * direction }
}

/** Speed after a passed station through the next station; also checks every later station interval to the section end. */
fun futureSegmentSpeed(
    ranges: List<PermanentSpeedRange>,
    track: String?,
    category: PermanentSpeedCategory?,
    stations: List<SectionStation>,
    passedStationKm: Double,
    direction: Int,
    sectionLengthKm: Double,
): FutureSegmentSpeed? {
    if (track.isNullOrBlank() || category == null || direction == 0 || !passedStationKm.isFinite() ||
        !sectionLengthKm.isFinite() || sectionLengthKm <= 0.0) return null

    val ahead = stations.map { it.km }
        .filter { it.isFinite() && (it - passedStationKm) * direction > 1e-6 }
        .sortedWith(if (direction > 0) compareBy { it } else compareByDescending { it })
    val endKm = if (direction > 0) sectionLengthKm else 0.0
    val boundaries = (listOf(passedStationKm) + ahead + endKm).distinct()
    if (boundaries.size < 2) return null

    fun uniformSpeed(a: Double, b: Double): Int? {
        val low = minOf(a, b)
        val high = maxOf(a, b)
        if (high - low <= 1e-9) return null
        val relevant = ranges.filter { it.track == track && it.toKm > low && it.fromKm < high }
        val cuts = (listOf(low, high) + relevant.flatMap { listOf(maxOf(low, it.fromKm), minOf(high, it.toKm)) })
            .distinct().sorted()
        val speeds = cuts.zipWithNext().map { (from, to) ->
            if (to - from <= 1e-9) null
            else permanentSpeedForOccupiedRange(ranges, track, category, from + 1e-8, to - 1e-8)
        }
        val values = speeds.filterNotNull()
        return values.singleOrNull().takeIf { values.size == speeds.size }
    }

    val segmentSpeeds = boundaries.zipWithNext().map { (from, to) -> uniformSpeed(from, to) }
    val current = segmentSpeeds.firstOrNull() ?: return null
    return FutureSegmentSpeed(current, segmentSpeeds.all { it != null && it == current })
}

fun permanentSpeedChanges(
    ranges: List<PermanentSpeedRange>, track: String?, category: PermanentSpeedCategory?, lengthKm: Double, reversed: Boolean,
): List<PermanentSpeedChange> {
    if (track.isNullOrBlank() || category == null || !lengthKm.isFinite() || lengthKm <= 0) return emptyList()
    val selected = ranges.filter { it.track == track && it.fromKm.isFinite() && it.toKm.isFinite() && it.fromKm < it.toKm }
    fun speed(km: Double): Int? = selected.filter { km >= it.fromKm && km < it.toKm }
        .singleOrNull()?.speed(category)?.takeIf { it in 1..250 }
    val boundaries = selected.flatMap { listOf(it.fromKm, it.toKm) }.filter { it > 0 && it < lengthKm }.distinct().sorted()
    return boundaries.mapNotNull { km ->
        val left = speed(km - 1e-7)
        val right = speed(km)
        val before = if (reversed) right else left
        val after = if (reversed) left else right
        if (before == after) null else PermanentSpeedChange(km, before, after)
    }.let { if (reversed) it.asReversed() else it }
}
