package com.z_company.domain.track

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * Продольный профиль участка советника и километраж по серверным отметкам (backend/src/services/advisor_km.py).
 * Чистая логика KMP. Единицы: ось и элементы - километры от начала оси, высоты - метры, уклон - промилле.
 */

/** Элемент профиля: участок оси `[startKm; endKm]` с постоянным уклоном (+ подъём, − спуск). */
data class ProfileElement(
    val startKm: Double,
    val endKm: Double,
    val gradePermille: Double = 0.0,
    val curveRadiusM: Double = 0.0,
    val speedLimitKmh: Int = 0,
    /** Уклон на этом месте неизвестен (данные собираются): в профиле серая зона, высота по нему не меняется. */
    val noData: Boolean = false,
)

/**
 * Отметка километража: в месте [km] оси километровая координата равна [kmAbs] (142.43 = 142 км 5 пк 30 м),
 * дальше по оси нумерация растёт ([dir] = +1) или убывает (−1) до следующей отметки.
 */
data class KmMark(val km: Double, val kmAbs: Double, val dir: Int = 1, val note: String = "", val strict: Boolean = false)

/** Станция на оси участка. */
data class SectionStation(val km: Double, val name: String, val lat: Double? = null, val lon: Double? = null)

/** Путь, к которому привязан переезд: по умолчанию все; Ч/Н - исключение, когда пути разнесены и знак стоит у одного. */
enum class CrossingTrack(val letter: String) {
    ALL("все"), EVEN("Ч"), ODD("Н");

    /** Литер светофоров этого пути; null - переезд показывается на любом выбранном пути. */
    val signalTrack: SignalTrack? get() = when (this) {
        EVEN -> SignalTrack.EVEN
        ODD -> SignalTrack.ODD
        ALL -> null
    }
}

/** Железнодорожный переезд на оси участка: [label] - подпись («134 км 2 пк»), [kind] - вид (пока crossing). */
data class SectionCrossing(
    val km: Double,
    val label: String = "",
    val kind: String = "crossing",
    /** Привязка к пути: ALL (по умолчанию) - знак общий для всех путей участка. */
    val track: CrossingTrack = CrossingTrack.ALL,
) {
    /** Виден ли переезд при показе светофоров литера [signalTrack]; без светофоров на участке привязка не применяется. */
    fun visibleFor(signalTrack: SignalTrack?, sectionHasSignals: Boolean): Boolean =
        !sectionHasSignals || track.signalTrack == null || track.signalTrack == signalTrack
}

/** Направление, для которого проводится опробование тормозов, относительно оси участка. */
enum class BrakeTestDirection {
    /** От начала участка к его концу. */
    FORWARD,
    /** От конца участка к его началу. */
    REVERSE,
    /** Направление ещё не назначено; такая отметка не показывается. */
    UNASSIGNED,
}

/** Тормозной путь по скорости для конкретного места опробования. */
data class BrakeTestStoppingDistance(val speedKmh: Int, val distanceM: Int)

/** Идентификатор места и направления пробы на исходном участке. */
data class BrakeTestLocation(val sectionId: String, val axisKm: Double, val direction: BrakeTestDirection)

/** Место опробования тормозов на оси участка: [label] — подпись, направление задано относительно оси. */
data class SectionBrakeTest(
    val km: Double,
    val label: String = "",
    val kind: String = "brake_test",
    val direction: BrakeTestDirection = BrakeTestDirection.UNASSIGNED,
    /** Километр и пикет по шкале режимной карты; [km] остаётся координатой относительно начала оси участка. */
    val railKm: Int? = null,
    val picket: Int? = null,
    val stoppingDistances: List<BrakeTestStoppingDistance> = emptyList(),
    val sourceLocation: BrakeTestLocation? = null,
) {
    fun locationOn(sectionId: String): BrakeTestLocation = sourceLocation ?: BrakeTestLocation(sectionId, km, direction)

    fun appliesToTrain(isPassenger: Boolean): Boolean = isPassenger || !label.contains("пасс", ignoreCase = true)
}

/** Physical track inventory on the base axis; labels do not imply known geometry or profiles. */
data class SectionTrackInventoryRange(
    val fromKm: Double, val toKm: Double, val labels: List<String>, val baseTrack: String?,
    val forwardDefaults: Map<String, String> = emptyMap(), val reverseDefaults: Map<String, String> = emptyMap(),
    val sharedProfile: Boolean = true,
)

/** Участок с осью, профилем, километражем и станциями. */
data class SectionProfile(
    val id: String,
    val name: String,
    val fromStation: String,
    val toStation: String,
    val lengthKm: Double,
    val axisHash: String,
    val axis: SectionAxis,
    val elements: List<ProfileElement>,
    val kmMarks: List<KmMark>,
    val stations: List<SectionStation>,
    /** Светофоры на оси; пусто - данных нет (старый сервер или участок ещё не оцифрован). */
    val signals: List<TrackSignal> = emptyList(),
    /** Переезды на оси; пусто - данных нет. */
    val crossings: List<SectionCrossing> = emptyList(),
    /** Места опробования тормозов на оси; пусто - данных нет. */
    val brakeTests: List<SectionBrakeTest> = emptyList(),
    val trackDivergences: List<SectionTrackDivergence> = emptyList(),
    val trackRanges: List<SectionTrackInventoryRange> = emptyList(),
    val permanentSpeeds: List<PermanentSpeedRange> = emptyList(),
    val signalDirections: List<SignalDirectionRange> = emptyList(),
    val updatedAt: Long? = null,
    /** Только визуальные ориентиры на оси этого участка. */
    val referenceObjects: List<SectionReferenceObject> = emptyList(),
) {
    /** Есть ли что рисовать: хотя бы один элемент профиля. Иначе - «данные профиля собираются». */
    val hasProfile: Boolean get() = elements.any { !it.noData }
}

/** Километр и пикет: «142 км 5 пк 30 м». */
data class KmPosition(val km: Int, val picket: Int, val plusM: Int) {
    fun text(): String = "$km км $picket пк $plusM м"

    /** «142 км 5 пк» - без метров (подпись места ограничения: оно задаётся с точностью до пикета). */
    fun textToPicket(): String = "$km км $picket пк"
}

object KmMarks {
    /** Небольшая поправка соседней отметки — уточнение шкалы, а не смена нумерации. Как на сервере. */
    private const val REFINE_TOLERANCE_KM = 0.5

    internal fun slope(current: KmMark, next: KmMark?): Double {
        val direction = if (current.dir == 0) 1 else current.dir
        if (current.strict) return direction.toDouble()
        if (next == null || next.km <= current.km || (if (next.dir == 0) 1 else next.dir) != direction) return direction.toDouble()
        val span = next.km - current.km
        val delta = next.kmAbs - current.kmAbs
        val expected = direction * span
        return if (delta * direction > 0 && kotlin.math.abs(delta - expected) < REFINE_TOLERANCE_KM) delta / span
        else direction.toDouble()
    }

    /** Километровая координата в месте [relKm] оси; между близкими уточнениями интерполируется без разрыва. */
    fun toAbs(marks: List<KmMark>, relKm: Double): Double? {
        if (marks.isEmpty()) return null
        val sorted = marks.sortedBy { it.km }
        for (i in sorted.indices.reversed()) {
            val current = sorted[i]
            if (current.km <= relKm + 1e-9) {
                return current.kmAbs + slope(current, sorted.getOrNull(i + 1)) * (relKm - current.km)
            }
        }
        val first = sorted[0]
        return first.kmAbs + (if (first.dir == 0) 1 else first.dir) * (relKm - first.km)
    }

    /** Место на оси по километровой координате (первое совпадение по ходу участка); null - не найдено. */
    fun toRel(marks: List<KmMark>, absKm: Double): Double? {
        if (marks.isEmpty()) return null
        val sorted = marks.sortedBy { it.km }
        for (allowBeforeStart in listOf(false, true)) {
            for ((i, m) in sorted.withIndex()) {
                val rate = if (i == 0 && allowBeforeStart) (if (m.dir == 0) 1 else m.dir).toDouble()
                    else slope(m, sorted.getOrNull(i + 1))
                val rel = m.km + (absKm - m.kmAbs) / rate
                val lo = if (i > 0) m.km else if (allowBeforeStart) Double.NEGATIVE_INFINITY else minOf(0.0, m.km)
                val hi = if (i + 1 < sorted.size) sorted[i + 1].km else Double.POSITIVE_INFINITY
                if (rel >= lo - 1e-9 && rel < hi - 1e-9) return rel
            }
        }
        return null
    }

    /** Все места оси с километровой координатой [absKm] (нумерация может повторяться после смены); пусто - такой координаты нет. */
    fun candidates(marks: List<KmMark>, absKm: Double): List<Double> {
        if (marks.isEmpty()) return emptyList()
        val sorted = marks.sortedBy { it.km }
        val out = ArrayList<Double>()
        for ((i, m) in sorted.withIndex()) {
            val rel = m.km + (absKm - m.kmAbs) / slope(m, sorted.getOrNull(i + 1))
            val lo = if (i > 0) m.km else Double.NEGATIVE_INFINITY
            val hi = if (i + 1 < sorted.size) sorted[i + 1].km else Double.POSITIVE_INFINITY
            if (rel >= lo - 1e-9 && rel < hi - 1e-9) out += rel
        }
        return out
    }

    /** 142.43 -> 142 км 5 пк 30 м (пк 1 - первые 100 м после столба). Как `km_pk_text` сервера. */
    fun position(absKm: Double): KmPosition {
        val v = (absKm * 1000.0).roundToInt() / 1000.0
        var km = floor(v + 1e-9).toInt()
        var meters = ((v - km) * 1000.0).roundToInt()
        if (meters >= 1000) { km += 1; meters -= 1000 }
        return KmPosition(km, meters / 100 + 1, meters % 100)
    }

    fun text(marks: List<KmMark>, relKm: Double): String? = toAbs(marks, relKm)?.let { position(it).text() }

    /** Положение на экранах профиля пути: только километр и пикет («142 км 5 пк»), метры не показываются. */
    fun textToPicket(marks: List<KmMark>, relKm: Double): String? = toAbs(marks, relKm)?.let { position(it).textToPicket() }
}

/** Профиль высот: ломаная `(km, heightM)`, собранная интегрированием уклонов; высота отсчитывается от начала оси (0 м). */
class ElevationLine(val points: List<Pair<Double, Double>>) {
    val minHeight: Double = points.minOfOrNull { it.second } ?: 0.0
    val maxHeight: Double = points.maxOfOrNull { it.second } ?: 0.0

    fun heightAt(km: Double): Double {
        if (points.isEmpty()) return 0.0
        if (km <= points.first().first) return points.first().second
        if (km >= points.last().first) return points.last().second
        var lo = 0
        var hi = points.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (points[mid].first <= km) lo = mid else hi = mid
        }
        val (x1, y1) = points[lo]
        val (x2, y2) = points[hi]
        return if (x2 - x1 < 1e-9) y1 else y1 + (km - x1) / (x2 - x1) * (y2 - y1)
    }

    companion object {
        /** Разрывы между элементами заполняются нулевым уклоном (высота сохраняется). */
        fun fromElements(elements: List<ProfileElement>): ElevationLine {
            val sorted = elements.sortedBy { it.startKm }
            if (sorted.isEmpty()) return ElevationLine(emptyList())
            val out = ArrayList<Pair<Double, Double>>()
            var h = 0.0
            var x = sorted.first().startKm
            out += x to h
            for (e in sorted) {
                if (e.startKm > x + 1e-9) { x = e.startKm; out += x to h }
                val len = (e.endKm - maxOf(e.startKm, x)).coerceAtLeast(0.0)
                if (!e.noData) h += e.gradePermille * len // промилле * км = метры; в зоне «нет данных» высота не меняется
                x = maxOf(x, e.endKm)
                out += x to h
            }
            return ElevationLine(out)
        }
    }
}

/** Элемент профиля в месте [km] оси; null - вне элементов. */
fun List<ProfileElement>.at(km: Double): ProfileElement? =
    firstOrNull { km >= it.startKm - 1e-9 && km < it.endKm + 1e-9 }

/** Участок, подобранный по положению, с расстоянием до его оси. */
data class SectionMatch(val sectionId: String, val distanceM: Double, val kmOnAxis: Double)

object SectionPicker {
    /** Радиус, дальше которого участок считается «не здесь» (ось + запас на погрешность GPS). */
    const val MAX_DISTANCE_M = 2_000.0

    /**
     * Ближайшие к точке участки по возрастанию расстояния до оси. Быстрый отсев по габариту оси (+ запас), затем проекция.
     */
    fun nearest(
        axes: Collection<SectionAxis>,
        lat: Double,
        lon: Double,
        maxDistanceM: Double = MAX_DISTANCE_M,
        limit: Int = 10,
    ): List<SectionMatch> {
        val padLat = maxDistanceM / FlatMetric.M_PER_DEG_LAT
        val padLon = maxDistanceM / FlatMetric.kx(lat)
        return axes.asSequence()
            .filter { lat in (it.minLat - padLat)..(it.maxLat + padLat) && lon in (it.minLon - padLon)..(it.maxLon + padLon) }
            .mapNotNull { axis ->
                val hit = axis.locator.project(lat, lon) ?: return@mapNotNull null
                if (abs(hit.offsetM) > maxDistanceM) null else SectionMatch(axis.sectionId, abs(hit.offsetM), hit.kmM / 1000.0)
            }
            .sortedBy { it.distanceM }
            .take(limit)
            .toList()
    }

    /**
     * Одно ли название станции для сверки с полем «Плечо».
     * Кроме точного совпадения понимает дорожные сокращения слов: «Гатчина ТБ» =
     * «Гатчина-Товарная-Балтийская». Сопоставление локальное, без сетевого запроса.
     */
    fun sameStation(a: String, b: String): Boolean {
        return StationNameMatcher.sameStation(a, b)
    }

    /** Упоминается ли [name] в тексте [text] (без регистра, ё=е, пробелов и знаков): «Белогорск — Завитая — Архара» упоминает «Завитая». */
    fun mentions(text: String, name: String): Boolean = norm(name).let { it.isNotEmpty() && norm(text).contains(it) }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

}

/** Локальное сопоставление названий станции и вариантов с сокращением/номером. */
object StationNameMatcher {
    fun sameStation(a: String, b: String): Boolean {
        val left = words(a)
        val right = words(b)
        if (left.isEmpty() || right.isEmpty()) return false
        if (norm(a) == norm(b)) return true
        if (matchesAbbreviation(left, right) || matchesAbbreviation(right, left)) return true

        // В поиске по короткому названию учитываем номерные варианты: «Узловая» → «Узловая I/II», «Узловая 1/2».
        return hasStationPrefix(left, right) || hasStationPrefix(right, left)
    }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

    // Kotlin/Native cannot initialize the grouped Unicode regex classes used by JVM.
    private fun words(s: String): List<String> {
        val normalized = s.lowercase().replace('ё', 'е')
        return buildList {
            var start = 0
            for (i in normalized.indices) {
                val ch = normalized[i]
                if (ch.isLetterOrDigit() || ch.category == CharCategory.LETTER_NUMBER ||
                    ch.category == CharCategory.OTHER_NUMBER) continue
                if (start < i) add(normalized.substring(start, i))
                start = i + 1
            }
            if (start < normalized.length) add(normalized.substring(start))
        }
    }

    private fun hasStationPrefix(short: List<String>, full: List<String>): Boolean {
        if (short.isEmpty() || full.size <= short.size || full.take(short.size) != short) return false
        val suffix = full.drop(short.size)
        return suffix.all { it in setOf("i", "ii", "iii", "iv", "v", "vi", "1", "2", "3", "4", "5", "6") }
    }

    /** Короткое имя — последовательность полных слов или их инициалов. */
    private fun matchesAbbreviation(short: List<String>, full: List<String>): Boolean {
        if (short.isEmpty() || short.size > full.size) return false
        var fullIndex = 0
        for (part in short) {
            if (part.length > 2) {
                if (fullIndex >= full.size || full[fullIndex] != part) return false
                fullIndex++
                continue
            }
            if (part.length == 1) {
                if (fullIndex >= full.size || full[fullIndex].firstOrNull() != part[0]) return false
                fullIndex++
                continue
            }
            if (fullIndex + part.length > full.size) return false
            val initials = full.subList(fullIndex, fullIndex + part.length).joinToString("") { it.first().toString() }
            if (initials != part) return false
            fullIndex += part.length
        }
        return fullIndex == full.size
    }
}

/** Габарит оси участка (прямоугольник, в который она вписана); приходит в списке участков, ось для него не нужна. */
data class SectionBox(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double) {
    /** Расстояние от точки до прямоугольника, м (0 - внутри). Плоская метрика, для сотен километров достаточно для отсева. */
    fun distanceM(lat: Double, lon: Double): Double {
        val dLat = when {
            lat < minLat -> minLat - lat
            lat > maxLat -> lat - maxLat
            else -> 0.0
        }
        val dLon = when {
            lon < minLon -> minLon - lon
            lon > maxLon -> lon - maxLon
            else -> 0.0
        }
        val dy = dLat * FlatMetric.M_PER_DEG_LAT
        val dx = dLon * FlatMetric.kx(lat)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    companion object {
        /** `[minLat, minLon, maxLat, maxLon]` из ответа сервера; null - нет габарита или он некорректен. */
        fun of(values: List<Double>?): SectionBox? {
            if (values == null || values.size != 4 || values.any { !it.isFinite() }) return null
            val (a, b, c, d) = values
            if (a > c || b > d || a !in -90.0..90.0 || c !in -90.0..90.0 || b !in -180.0..180.0 || d !in -180.0..180.0) return null
            return SectionBox(a, b, c, d)
        }
    }
}

/** Строка списка участков (без оси и профиля): для выбора вручную и поиска. [box] null - сервер габарит не отдал (старый). */
data class SectionSummary(
    val id: String,
    val name: String,
    val fromStation: String,
    val toStation: String,
    val lengthKm: Double,
    val hasProfile: Boolean,
    val updatedAt: Long,
    val box: SectionBox? = null,
)

/** Граница пикета на оси: [axisKm] - место, [absKm] - километровая координата, [isPost] - это столб км (граница целого км). */
data class KmTick(val axisKm: Double, val absKm: Double, val isPost: Boolean)

/** Ячейка пикета: от [fromAxisKm] до [toAxisKm] оси, пикет [picket] 1..10 в километре [km]. */
data class PicketCell(val fromAxisKm: Double, val toAxisKm: Double, val km: Int, val picket: Int)

object KmGrid {
    private const val EPS = 1e-9

    /**
     * Границы пикетов (каждые 100 м) в окне оси [fromAxis; toAxis] по отметкам километража. Внутри отрезка отметки
     * тики идут по той же шкале, что toAbs (интерполяция-уточнение между отметками); на смене нумерации ряд
     * начинается заново. Без отметок — пусто.
     */
    fun ticks(marks: List<KmMark>, fromAxis: Double, toAxis: Double): List<KmTick> {
        if (marks.isEmpty() || toAxis <= fromAxis) return emptyList()
        val sorted = marks.sortedBy { it.km }
        val out = ArrayList<KmTick>()
        for ((i, m) in sorted.withIndex()) {
            val segFrom = if (i == 0) Double.NEGATIVE_INFINITY else m.km
            val segTo = if (i + 1 < sorted.size) sorted[i + 1].km else Double.POSITIVE_INFINITY
            val a = maxOf(fromAxis, segFrom)
            val b = minOf(toAxis, segTo)
            if (b < a) continue
            // Масштаб сегмента — тот же, что в toAbs (slope): на калиброванных отметках (уточнение ±0.5 км)
            // тики обязаны стоять по интерполированной шкале, иначе линейка расходится с подписями
            // и на стыках отметок появляются сдвинутые дубли тиков («вставки» между километрами).
            val rate = KmMarks.slope(m, sorted.getOrNull(i + 1))
            val absA = m.kmAbs + rate * (a - m.km)
            val absB = m.kmAbs + rate * (b - m.km)
            val lo = minOf(absA, absB)
            val hi = maxOf(absA, absB)
            var n = floor(lo * 10 - EPS).toLong() + 1
            while (n / 10.0 <= hi + EPS) {
                val abs = n / 10.0
                val x = m.km + (abs - m.kmAbs) / rate
                val inSeg = x >= a - EPS && x <= b + EPS && (i + 1 >= sorted.size || x < segTo - EPS)
                if (inSeg && x >= fromAxis - EPS && x <= toAxis + EPS) out += KmTick(x, abs, n % 10 == 0L)
                n++
            }
        }
        // На стыке шкал последний вычисленный столб может повторить ближайший
        // размеченный столб с тем же номером. Оставляем размеченную координату.
        val postMarks = sorted.filter { abs(it.kmAbs - kotlin.math.round(it.kmAbs)) < EPS }
            .groupBy { kotlin.math.round(it.kmAbs).toLong() }
        return out.filterNot { tick ->
            tick.isPost && postMarks[tick.absKm.toLong()].orEmpty().let { sameNumber ->
                sameNumber.none { abs(it.km - tick.axisKm) < EPS } &&
                    sameNumber.any { abs(it.km - tick.axisKm) < 0.15 }
            }
        }.sortedBy { it.axisKm }
    }

    /** Ячейки пикетов между соседними границами; километр и пикет по середине ячейки (пк 1 - первые 100 м после столба). */
    fun cells(marks: List<KmMark>, fromAxis: Double, toAxis: Double): List<PicketCell> {
        // На 100 м шире окна: у краёв ячейка видна частично, её границы лежат за окном.
        val ticks = ticks(marks, fromAxis - 0.1, toAxis + 0.1)
        if (ticks.size < 2) return emptyList()
        return ticks.zipWithNext().filter { (a, b) -> b.axisKm > fromAxis && a.axisKm < toAxis }.mapNotNull { (a, b) ->
            if (b.axisKm - a.axisKm > 0.25) return@mapNotNull null // разрыв нумерации: между границами смена отметки
            val mid = KmMarks.toAbs(marks, (a.axisKm + b.axisKm) / 2) ?: return@mapNotNull null
            val km = floor(mid + EPS).toInt()
            val pk = floor((mid - floor(mid)) * 10 + EPS).toInt().coerceIn(0, 9) + 1
            PicketCell(a.axisKm, b.axisKm, km, pk)
        }
    }
}
