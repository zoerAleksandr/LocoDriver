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
