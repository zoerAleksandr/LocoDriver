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
data class PermanentSpeedChange(val axisKm: Double, val before: Int?, val after: Int?)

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
