package com.z_company.domain.track

import com.z_company.domain.util.TrainMapStop
import kotlin.math.abs

/*
 * Участок плеча поезда. Плечо «Веймарн — Лужская» может лежать сразу в нескольких опубликованных участках (Лужская — Луга,
 * Лужская — Будогощь, …) с общей осью на этом отрезке. Профиль плеча и предупреждения ДУ-61 опираются на ОДИН участок -
 * выбранный одинаково на всех экранах. Здесь - оценка и отбор кандидатов без загрузки; чистая логика KMP.
 */

/** Плечо поезда: крайние станции по названиям и станции плеча с координатами (полный список, по ходу движения). */
data class TrainLeg(val from: String, val to: String, val stops: List<TrainMapStop> = emptyList()) {
    /** Ключ плеча: названия без регистра и знаков, в порядке следования (как у ключей истории ДУ-61). */
    val key: String get() = "${norm(from)}>${norm(to)}"

    /** Координаты станции [name] среди станций плеча; null - у станции плеча нет координат. */
    fun pointOf(name: String): Pair<Double, Double>? =
        stops.firstOrNull { SectionPicker.sameStation(it.name, name) }?.let { it.latitude to it.longitude }

    private fun norm(value: String) = value.lowercase().filter { it.isLetterOrDigit() }
}

/**
 * Насколько участок подходит плечу: [stopsOnAxis] - сколько станций плеча из [stopsTotal] (станции с координатами) лежат
 * на оси участка; [ends] - крайние станции плеча на оси. По станциям различаются участки-варианты с общими концами
 * (Лужская — СПбСМ через Кобралово и через Александровская).
 */
data class LegFit(val ends: EndFit, val stopsOnAxis: Int, val stopsTotal: Int) {
    enum class EndFit {
        /** Крайние станции плеча на оси не найдены. */
        NONE,
        /** Ось проходит через обе крайние станции плеча (не дальше [TrackWarnings.STATION_MAX_OFFSET_M]), но по названию их на оси нет. */
        RELAXED,
        /** Обе крайние станции плеча есть на оси по названию. */
        STRICT,
    }

    /** Обе крайние станции - по названию, и все станции плеча с координатами лежат на оси: лучше для плеча не бывает. */
    val complete: Boolean get() = ends == EndFit.STRICT && stopsOnAxis == stopsTotal

    companion object {
        val NONE = LegFit(EndFit.NONE, 0, 0)
    }
}

object LegSection {
    /**
     * Подходит ли участок плечу и насколько: крайние станции плеча на оси по названию ([LegMatch]) или ось проходит через их
     * координаты; затем считается, сколько станций плеча с координатами лежат на оси (проекция не дальше
     * [TrackWarnings.STATION_MAX_OFFSET_M]).
     */
    fun fit(section: SectionProfile, leg: TrainLeg): LegFit {
        val ends = when {
            LegMatch.sections(listOf(section), listOf(leg.from, leg.to)).isNotEmpty() -> LegFit.EndFit.STRICT
            nearAxis(section, leg.pointOf(leg.from)) && nearAxis(section, leg.pointOf(leg.to)) -> LegFit.EndFit.RELAXED
            else -> return LegFit.NONE
        }
        val located = leg.stops.map { it.latitude to it.longitude }
        val onAxis = located.count { (lat, lon) -> nearAxis(section, lat to lon) }
        return LegFit(ends, onAxis, located.size)
    }

    /**
     * Самый свежий из участков, чьи крайние станции - это крайние станции плеча (в любом порядке): плечо совпадает с участком.
     * null - такого участка нет.
     */
    fun exact(summaries: List<SectionSummary>, leg: TrainLeg): SectionSummary? = summaries.withProfile()
        .filter { s ->
            (SectionPicker.sameStation(leg.from, s.fromStation) && SectionPicker.sameStation(leg.to, s.toStation)) ||
                (SectionPicker.sameStation(leg.from, s.toStation) && SectionPicker.sameStation(leg.to, s.fromStation))
        }
        .maxByOrNull { it.updatedAt }

    /**
     * Кандидаты по списку участков (ось не нужна): с профилем; у обеих крайних станций плеча есть координаты - габарит участка
     * накрывает обе (с запасом [BOX_MARGIN_M]); координат нет - обе станции названы в участке.
     */
    fun candidates(summaries: List<SectionSummary>, leg: TrainLeg): List<SectionSummary> {
        val points = listOfNotNull(leg.pointOf(leg.from), leg.pointOf(leg.to))
        val withProfile = summaries.withProfile()
        if (points.size == 2) return withProfile.filter { s ->
            s.box?.let { b -> points.all { (lat, lon) -> b.distanceM(lat, lon) <= BOX_MARGIN_M } } == true
        }
        return withProfile.filter { s ->
            val text = "${s.name} ${s.fromStation} ${s.toStation}"
            SectionPicker.mentions(text, leg.from) && SectionPicker.mentions(text, leg.to)
        }
    }

    /**
     * Кандидаты от самого свежего к старым - по дате последнего сохранения в кабинете ([SectionSummary.updatedAt]); при одной
     * дате - в порядке списка сервера. Так участок с последними правками идёт первым.
     */
    fun freshestFirst(candidates: List<SectionSummary>): List<SectionSummary> = candidates.sortedByDescending { it.updatedAt }

    /**
     * Лучший из оценённых участков ([fit]): больше станций плеча на оси (участок-вариант маршрута, проходящий мимо станции
     * плеча, не годится), затем крайние станции по названию вместо «ось рядом»; при равенстве - первый в списке (список
     * подаётся от самого свежего).
     */
    fun best(scored: List<Pair<SectionProfile, LegFit>>): SectionProfile? =
        scored.maxWithOrNull(compareBy<Pair<SectionProfile, LegFit>> { it.second.stopsOnAxis }.thenBy { it.second.ends.ordinal })?.first

    /** Запас габарита при отборе кандидатов: станция плеча может стоять чуть за краем прямоугольника участка. */
    const val BOX_MARGIN_M = TrackWarnings.STATION_MAX_OFFSET_M

    /** Место в пределах участка: не дальше [SectionPicker.MAX_DISTANCE_M] от его оси (за краями оси расстояние до неё растёт). */
    fun contains(section: SectionProfile, latitude: Double, longitude: Double): Boolean =
        (section.axis.locator.project(latitude, longitude)?.offsetM ?: Double.MAX_VALUE) <= SectionPicker.MAX_DISTANCE_M

    /**
     * Место в пределах плеча на его участке: у оси участка ([contains]) и между крайними станциями плеча - с запасом
     * [EDGE_MARGIN_KM] за каждой. Крайняя станция плеча на оси не найдена - считается весь участок.
     */
    fun contains(section: SectionProfile, leg: TrainLeg, latitude: Double, longitude: Double): Boolean {
        val hit = section.axis.locator.project(latitude, longitude) ?: return false
        if (hit.offsetM > SectionPicker.MAX_DISTANCE_M) return false
        val a = LegMatch.endKm(section, leg.from, leg.pointOf(leg.from)) ?: return true
        val b = LegMatch.endKm(section, leg.to, leg.pointOf(leg.to)) ?: return true
        val km = hit.kmM / 1000.0
        return km >= minOf(a, b) - EDGE_MARGIN_KM && km <= maxOf(a, b) + EDGE_MARGIN_KM
    }

    /** Запас за крайними станциями плеча, внутри которого место всё ещё считается в пределах плеча, км. */
    const val EDGE_MARGIN_KM = 2.0

    private fun List<SectionSummary>.withProfile() = filter { it.hasProfile }

    private fun nearAxis(section: SectionProfile, point: Pair<Double, Double>?): Boolean = point?.let { (lat, lon) ->
        section.axis.locator.project(lat, lon)?.let { abs(it.offsetM) <= TrackWarnings.STATION_MAX_OFFSET_M } == true
    } == true
}

/**
 * Перенос предупреждения с участка [from] на ось участка [to]: оба проходят через одно и то же плечо, но их оси и отсчёт
 * километров разные. Возвращённое предупреждение лежит на [to] в том же месте пути; само предупреждение не меняется.
 */
object WarningTransfer {
    /** Расхождение железнодорожного километра с геометрией больше этого (км) - нумерация участков в этом месте разная. */
    const val KM_AGREEMENT_KM = 0.25

    /**
     * null - перенести нельзя: у предупреждения есть номер пути (оно только на своём участке) или место не ложится на ось [to]
     * (дальше [maxOffsetM] от неё, серая зона, за краем оси).
     *
     * Сначала место берётся по железнодорожному километру ([TrackWarning.startAbsKm]) - при условии, что на [to] он приводит туда же,
     * куда геометрия (перенос не должен сдвигать зону). Иначе - по геометрии: точка границы зоны на оси [from] проецируется на ось [to];
     * железнодорожный километр такой копии не нужен (позиция задаётся километрами оси), поэтому [allowGeometryFallback] = false
     * требует совпадения нумерации - так переносят записи, которые сохраняются с прежними километрами.
     */
    fun toSection(
        from: SectionProfile,
        w: TrackWarning,
        to: SectionProfile,
        legStops: List<TrainMapStop> = emptyList(),
        allowGeometryFallback: Boolean = true,
        maxOffsetM: Double = TrackWarnings.STATION_MAX_OFFSET_M,
    ): TrackWarning? {
        if (w.trackLabel != null) return null
        val lo = minOf(w.startRelKm, w.endRelKm)
        val hi = maxOf(w.startRelKm, w.endRelKm)
        // Оси участков могут быть направлены в разные стороны: границы зоны на новой оси тоже упорядочены.
        val p = kmOnTo(from, to, lo, maxOffsetM) ?: return null
        val q = kmOnTo(from, to, hi, maxOffsetM) ?: return null
        val a = minOf(p, q)
        val b = maxOf(p, q)
        // Место у края оси [to] проецируется в её конец, и зона сжимается: это уже не то место.
        if (hi - lo > 1e-6 && b - a < 0.5 * (hi - lo)) return null
        val byKm = w.copy(sectionId = to.id)
        if (w.startAbsKm != null && w.endAbsKm != null && to.kmMarks.isNotEmpty()) {
            val zone = TrackWarnings.resolve(to, byKm, legStops)
            if (zone != null && TrackWarnings.placementIssue(to, zone) == null &&
                abs(zone.fromKm - a) <= KM_AGREEMENT_KM && abs(zone.toKm - b) <= KM_AGREEMENT_KM
            ) return byKm.copy(startRelKm = zone.fromKm, endRelKm = zone.toKm)
        }
        if (!allowGeometryFallback) return null
        val moved = w.copy(sectionId = to.id, startRelKm = a, endRelKm = b, startAbsKm = null, endAbsKm = null)
        if (TrackWarnings.placementIssue(to, ResolvedWarning(moved, a, b)) != null) return null
        return moved
    }

    /** Километр на оси [to], где она проходит через точку оси [from] на километре [kmFrom]. */
    private fun kmOnTo(from: SectionProfile, to: SectionProfile, kmFrom: Double, maxOffsetM: Double): Double? {
        val (lat, lon) = from.axis.latLonAt(kmFrom) ?: return null
        val hit = to.axis.locator.project(lat, lon) ?: return null
        if (abs(hit.offsetM) > maxOffsetM) return null
        return hit.kmM / 1000.0
    }
}
