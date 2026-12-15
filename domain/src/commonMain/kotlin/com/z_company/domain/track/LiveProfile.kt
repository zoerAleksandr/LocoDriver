package com.z_company.domain.track

/*
 * Живое положение на профиле участка: выбор участка (ближайший, сверка с плечом), направление, километраж, окно показа.
 * Чистая логика KMP, координаты не логируются.
 */

/** Подбор участка по плечу поезда (поле «Плечо» раздела «Поезд»): названия станций плеча против станций оси. */
object LegMatch {
    /**
     * Участки, на оси которых есть и первая, и последняя станции плеча ([stopNames] по порядку отправление -> прибытие,
     * промежуточные не обязательны). Пусто, если плеча нет (меньше двух названий).
     */
    fun sections(sections: Collection<SectionProfile>, stopNames: List<String>): List<SectionProfile> {
        val from = stopNames.firstOrNull() ?: return emptyList()
        val to = stopNames.lastOrNull()?.takeIf { stopNames.size >= 2 } ?: return emptyList()
        return sections.filter { s -> kmOf(s, from) != null && kmOf(s, to) != null && kmOf(s, from) != kmOf(s, to) }
    }

    /**
     * Участки-кандидаты для плеча [from] - [to] из [sections] (уже подгруженные оси). Сначала строгое правило [fits] (на оси есть обе
     * крайние станции плеча по названию). Нет таких - мягкое: ось проходит рядом (не дальше [RELAXED_M]) и с отправлением, и с прибытием
     * ([fromPoint]/[toPoint], если координаты известны): так же, как карта, которая подбирает участок по положению и показывает ближайший,
     * даже когда названия станций на оси записаны иначе (Луга I / Луга-1 и т.п.).
     */
    fun candidates(
        sections: Collection<SectionProfile>,
        from: String,
        to: String,
        fromPoint: Pair<Double, Double>?,
        toPoint: Pair<Double, Double>?,
    ): List<SectionProfile> {
        val names = listOf(from, to)
        val strict = sections.filter { fits(it, names) == true }
        if (strict.isNotEmpty() || fromPoint == null || toPoint == null) return strict
        fun near(s: SectionProfile, p: Pair<Double, Double>) =
            SectionPicker.nearest(listOf(s.axis), p.first, p.second, maxDistanceM = RELAXED_M, limit = 1).isNotEmpty()
        return sections.filter { near(it, fromPoint) && near(it, toPoint) }
    }

    const val RELAXED_M = 2_000.0

    /** Подходит ли участок плечу: true / false; null - плеча нет, сверять не с чем. */
    fun fits(section: SectionProfile, stopNames: List<String>): Boolean? {
        if (stopNames.size < 2) return null
        return sections(listOf(section), stopNames).isNotEmpty()
    }

    /** Обе крайние станции плеча ([from], [to]) лежат на оси участка - по названию или по координатам станций плеча ([endKm]). */
    fun fits(section: SectionProfile, from: String, to: String, fromPoint: Pair<Double, Double>?, toPoint: Pair<Double, Double>?): Boolean =
        endKm(section, from, fromPoint) != null && endKm(section, to, toPoint) != null

    /**
     * Направление поезда по плечу: false - от начала оси к концу, true - от конца к началу ([SectionProfile] хранит ось в одном
     * направлении, график разворачивается). null - плеча нет или оно не на оси. [fromPoint]/[toPoint] - координаты крайних станций
     * плеча ([endKm]).
     */
    fun reversed(
        section: SectionProfile, stopNames: List<String>,
        fromPoint: Pair<Double, Double>? = null, toPoint: Pair<Double, Double>? = null,
    ): Boolean? {
        if (stopNames.size < 2) return null
        val a = endKm(section, stopNames.first(), fromPoint) ?: return null
        val b = endKm(section, stopNames.last(), toPoint) ?: return null
        if (a == b) return null
        return a > b
    }

    /**
     * Диапазон оси участка, занимаемый плечом: от первой до последней станции плеча ([stopNames]). Нужен, чтобы при плече ВНУТРИ участка
     * показывать профиль плеча, а не всего участка. null - плеча нет, станций нет на оси или плечо занимает весь участок.
     * [fromPoint]/[toPoint] - координаты крайних станций плеча ([endKm]).
     */
    fun axisRange(
        section: SectionProfile, stopNames: List<String>,
        fromPoint: Pair<Double, Double>? = null, toPoint: Pair<Double, Double>? = null,
    ): ClosedFloatingPointRange<Double>? {
        if (stopNames.size < 2) return null
        val a = endKm(section, stopNames.first(), fromPoint) ?: return null
        val b = endKm(section, stopNames.last(), toPoint) ?: return null
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        if (hi - lo < MIN_LEG_RANGE_KM) return null
        val full = section.axis.locator.lengthKm.takeIf { it > 0 } ?: section.lengthKm
        // Плечо почти совпадает с участком (концы в пределах допуска) - режем нечего.
        if (lo <= EDGE_TOLERANCE_KM && hi >= full - EDGE_TOLERANCE_KM) return null
        return lo.coerceAtLeast(0.0)..hi.coerceAtMost(full)
    }

    private const val MIN_LEG_RANGE_KM = 0.3
    private const val EDGE_TOLERANCE_KM = 0.3

    /**
     * Направление по любым двум станциям плеча, лежащим на оси участка ([stops] — «название → координаты» по порядку
     * плеча): крайние станции могут быть вне показанного участка (плечо через несколько участков), а промежуточные —
     * на нём. Порядок первых и последних лежащих на оси станций совпадает с ростом километра — по ходу оси (false),
     * обратный — true; меньше двух на оси — null.
     */
    fun reversedByStops(section: SectionProfile, stops: List<Pair<String, Pair<Double, Double>?>>): Boolean? {
        val kms = stops.mapNotNull { (name, point) -> endKm(section, name, point) }
        if (kms.size < 2) return null
        val first = kms.first()
        val last = kms.last()
        return if (first == last) null else first > last
    }

    /**
     * Направление по цели: касательная оси в позиции [kmAxis] против направления на точку [goal] — станцию прибытия
     * плеча, даже когда она не на этой оси (плечо через несколько участков). false — цель по ходу оси, true — против;
     * null — нет позиции или цели, ось вырождена, цель на месте поезда или сбоку от оси (косинус меньше [MIN_COS] —
     * направление не решаемо, а не «по ходу»; у узла маршрут поворачивает — тогда решают станции на оси,
     * [reversedByStops]). Долгота масштабируется косинусом широты: без этого знак скалярного
     * произведения на северных широтах врёт из-за сплюснутости градусов.
     */
    fun directionByGoal(section: SectionProfile, kmAxis: Double?, goal: Pair<Double, Double>?): Boolean? {
        if (kmAxis == null || goal == null) return null
        val points = section.axis.points
        if (points.size < 2) return null
        val pos = AxisSlice.pointAt(points, kmAxis) ?: return null
        val km = kmAxis.coerceIn(points.first().km, points.last().km)
        var l = 0
        var h = points.size - 1
        while (h - l > 1) {
            val m = (l + h) / 2
            if (points[m].km <= km) l = m else h = m
        }
        val scale = kotlin.math.cos(kotlin.math.PI * pos.first / 180.0)
        fun x(lat: Double, lon: Double) = lon * scale
        val tx = x(points[h].lat, points[h].lon) - x(points[l].lat, points[l].lon)
        val ty = points[h].lat - points[l].lat
        val gx = x(goal.first, goal.second) - x(pos.first, pos.second)
        val gy = goal.first - pos.first
        val axisLen = kotlin.math.hypot(tx, ty)
        val goalLen = kotlin.math.hypot(gx, gy)
        if (axisLen < 1e-12 || goalLen < MIN_GOAL_DEG) return null
        val cos = (tx * gx + ty * gy) / (axisLen * goalLen)
        if (kotlin.math.abs(cos) < MIN_COS) return null
        return cos < 0
    }

    /** Цель ближе ~550 м — направление на неё ни о чём не говорит (станция поезда или та же точка). */
    private const val MIN_GOAL_DEG = 0.005

    /** Цель сбоку от оси (косинус меньше) — направление не решаемо. */
    private const val MIN_COS = 0.3

    private fun kmOf(section: SectionProfile, name: String): Double? =
        section.stations.firstOrNull { SectionPicker.sameStation(it.name, name) }?.km

    /**
     * Километр оси участка, где находится крайняя станция плеча: по названию среди станций участка; такой нет - по координатам
     * станции плеча [point] (проекция на ось не дальше [TrackWarnings.STATION_MAX_OFFSET_M]). Станция бывает не оцифрована в участке:
     * плечо «Лужская — Волосово», а в участке «Лужская — Луга» Волосова нет в списке станций, хотя ось через него проходит.
     */
    fun endKm(section: SectionProfile, name: String, point: Pair<Double, Double>?): Double? {
        kmOf(section, name)?.let { return it }
        val (lat, lon) = point ?: return null
        val hit = section.axis.locator.project(lat, lon) ?: return null
        return hit.kmM.div(1000.0).takeIf { kotlin.math.abs(hit.offsetM) <= TrackWarnings.STATION_MAX_OFFSET_M }
    }
}

/** Кадр для рисования: что под колёсами сейчас. [kmAxis] - позиция на оси участка, км. */
data class LivePosition(
    val kmAxis: Double,
    /** Километровая координата («142 км 5 пк 30 м») по отметкам участка; null - у участка нет отметок. */
    val kmText: String?,
    val element: ProfileElement?,
    val offRoute: Boolean,
    /** Уверенная привязка есть (иначе показывается последнее известное). */
    val locked: Boolean,
)

/** Результат подбора поправки по введённому километру и пикету. */
sealed interface Calibration {
    /** [shiftKm] - новая поправка по оси; [diffKm] - на сколько введённое место отличается от показываемого сейчас. */
    data class Ok(val shiftKm: Double, val diffKm: Double) : Calibration
    /** Нет положения по GPS - не от чего считать поправку. */
    data object NoPosition : Calibration
    /** Такого километра нет на этом участке. */
    data object NotOnSection : Calibration
}

/** Окно показа вдоль профиля в координатах вида (0 = начало вида; вид развёрнут при [reversed]). */
data class ProfileWindow(val fromX: Double, val toX: Double)

class LiveProfile(val section: SectionProfile, val reversed: Boolean) {
    private val tracker = AxisTracker(section.axis.locator)
    private var last: LivePosition? = null
    private var rawKm: Double? = null

    /**
     * Поправка по оси, км: показываемое положение = положение по GPS + поправка. Нужна, когда карта нарисована со сдвигом или
     * километраж не совпадает с реальными столбами; задаётся ручной привязкой ([applyCalibration]).
     */
    var calibrationKm: Double = 0.0
        private set

    val position: LivePosition? get() = last

    /** Длина участка, км (по оси). */
    val lengthKm: Double get() = section.axis.locator.lengthKm.takeIf { it > 0 } ?: section.lengthKm

    /**
     * Показываемая часть участка по оси (плечо внутри участка); null - весь участок. Положение, километраж и разворот считаются
     * по всему участку, меняется только то, что можно показать в окне.
     */
    var legAxisRange: ClosedFloatingPointRange<Double>? = null

    /** Границы показа в координатах вида (при развороте - от конца оси). */
    val viewFrom: Double get() = legAxisRange?.let { minOf(toView(it.start), toView(it.endInclusive)) } ?: 0.0
    val viewTo: Double get() = legAxisRange?.let { maxOf(toView(it.start), toView(it.endInclusive)) } ?: lengthKm

    /** Ширина показываемой части, км. */
    val viewSpanKm: Double get() = viewTo - viewFrom

    /** Ось -> вид: при развороте идём от конца к началу. */
    fun toView(kmAxis: Double): Double = if (reversed) lengthKm - kmAxis else kmAxis

    fun toAxis(viewX: Double): Double = if (reversed) lengthKm - viewX else viewX

    /** Фикс из GPS; возвращает обновлённое положение (или прежнее, если фикс отброшен фильтрами). */
    fun onFix(timeMs: Long, lat: Double, lon: Double, speedKmh: Double?, accuracyM: Float?): LivePosition? {
        return applyFix(tracker.onFix(timeMs, lat, lon, speedKmh, accuracyM))
    }

    /** Как [onFix], с вычислением геометрической проекции вне диспетчера вызывающего кода. */
    suspend fun onFixInBackground(timeMs: Long, lat: Double, lon: Double, speedKmh: Double?, accuracyM: Float?): LivePosition? {
        val result = tracker.onFixInBackground(timeMs, lat, lon, speedKmh, accuracyM) ?: return last
        return applyFix(result)
    }

    private fun applyFix(r: AxisTracker.FixResult): LivePosition? {
        val km = r.displayKmM?.div(1000.0) ?: r.kmM?.div(1000.0)
        if (km == null) {
            last = last?.copy(locked = tracker.isLocked)
            return last
        }
        rawKm = km
        last = positionAt(km, r.offRoute)
        return last
    }

    private fun positionAt(raw: Double, offRoute: Boolean): LivePosition {
        val km = (raw + calibrationKm).coerceIn(0.0, lengthKm)
        return LivePosition(
            kmAxis = km,
            kmText = KmMarks.textToPicket(section.kmMarks, km),
            element = section.elements.at(km),
            offRoute = offRoute,
            locked = tracker.isLocked,
        )
    }

    /** Поправка для места «я на [absKm]» (км + пикет/100): ближайшее к показываемому положению место с такой координатой. */
    fun calibrationFor(absKm: Double): Calibration {
        val raw = rawKm ?: return Calibration.NoPosition
        val shown = (raw + calibrationKm).coerceIn(0.0, lengthKm)
        val target = KmMarks.candidates(section.kmMarks, absKm)
            .filter { it >= -0.05 && it <= lengthKm + 0.05 }
            .minByOrNull { kotlin.math.abs(it - shown) } ?: return Calibration.NotOnSection
        return Calibration.Ok(shiftKm = target - raw, diffKm = kotlin.math.abs(target - shown))
    }

    /** Применить поправку сразу к текущему положению; 0 - сбросить. */
    fun applyCalibration(shiftKm: Double) {
        calibrationKm = shiftKm
        val raw = rawKm ?: return
        last = positionAt(raw, last?.offRoute ?: false)
    }

    /**
     * Окно показа: [behindKm] позади и [aheadKm] впереди по ходу движения вокруг положения (в координатах вида),
     * прижато к краям участка, ширина сохраняется. Без положения - начало участка.
     */
    fun window(behindKm: Double, aheadKm: Double): ProfileWindow {
        val width = (behindKm + aheadKm).coerceAtMost(viewSpanKm)
        val center = last?.let { toView(it.kmAxis) } ?: (viewFrom + behindKm)
        val from = (center - behindKm).coerceIn(viewFrom, (viewTo - width).coerceAtLeast(viewFrom))
        return ProfileWindow(from, from + width)
    }

    /** Окно от начала участка (просмотр участка вне локации): положение поезда не участвует. */
    fun windowFrom(widthKm: Double): ProfileWindow {
        val width = widthKm.coerceAtMost(viewSpanKm)
        return ProfileWindow(viewFrom, viewFrom + width)
    }

    /**
     * Линия поезда вдоль оси для географической карты: от головы назад по ходу на [lengthKm], точки `(lat, lon)` от хвоста к голове.
     * Голова - положение по GPS БЕЗ ручной поправки (поправка двигает положение на профиле, а на карте поезд там, где GPS и значок).
     * У начала/конца участка линия обрезается по участку. Пусто - положения нет, вне оси или длина не больше нуля.
     */
    fun trainPath(lengthKm: Double, tailAhead: Boolean = false): List<Pair<Double, Double>> {
        if (last?.offRoute != false || lengthKm <= 0.0) return emptyList()
        val head = rawKm ?: return emptyList()
        val tail = if (tailAhead) toAxis((toView(head) + lengthKm).coerceAtMost(this.lengthKm))
        else toAxis((toView(head) - lengthKm).coerceAtLeast(0.0))
        val path = AxisSlice.smooth(section.axis.points, tail, head)
        // порядок «хвост -> голова»: при развороте хвост на большем км оси
        return if (tail <= head) path else path.asReversed()
    }

    /**
     * Железнодорожный километр в точке [lat], [lon] по картам участка: проекция на ось + ручная поправка + отметки километража.
     * null - точка дальше [maxOffsetM] от оси или у участка нет отметок километража.
     */
    fun absKmAt(lat: Double, lon: Double, maxOffsetM: Double = 300.0): Double? {
        val hit = section.axis.locator.project(lat, lon) ?: return null
        if (kotlin.math.abs(hit.offsetM) > maxOffsetM) return null
        val km = (hit.kmM / 1000.0 + calibrationKm).coerceIn(0.0, lengthKm)
        return KmMarks.toAbs(section.kmMarks, km)
    }

    /** Уклон в виде: при развороте подъём становится спуском. */
    fun gradeInView(e: ProfileElement): Double = if (reversed) -e.gradePermille else e.gradePermille
}

/** Срез ломаной оси по диапазону километров с интерполяцией концов. */
object AxisSlice {
    /** Точки `(lat, lon)` оси между [fromKm] и [toKm] (в любом порядке) по возрастанию км; пусто - диапазон вырожден или ось короче двух точек. */
    fun between(points: List<AxisPoint>, fromKm: Double, toKm: Double): List<Pair<Double, Double>> {
        if (points.size < 2) return emptyList()
        val lo = minOf(fromKm, toKm).coerceAtLeast(points.first().km)
        val hi = maxOf(fromKm, toKm).coerceAtMost(points.last().km)
        if (hi - lo < 1e-6) return emptyList()
        val out = ArrayList<Pair<Double, Double>>()
        out += at(points, lo)
        for (p in points) if (p.km > lo + 1e-9 && p.km < hi - 1e-9) out += p.lat to p.lon
        out += at(points, hi)
        return out
    }

    /**
     * Сглаженный срез: кривая Катмулла-Рома через точки оси (точки лежат на пути, хорды между ними - нет), так линия повторяет изгиб
     * пути, а не ломается в вершинах. Точки `(lat, lon)` по возрастанию км, шаг не больше [stepKm]; концы - ровно в [fromKm]/[toKm].
     */
    fun smooth(points: List<AxisPoint>, fromKm: Double, toKm: Double, stepKm: Double = 0.02): List<Pair<Double, Double>> {
        if (points.size < 2) return emptyList()
        val lo = minOf(fromKm, toKm).coerceAtLeast(points.first().km)
        val hi = maxOf(fromKm, toKm).coerceAtMost(points.last().km)
        if (hi - lo < 1e-6) return emptyList()
        val n = kotlin.math.ceil((hi - lo) / stepKm).toInt().coerceAtLeast(2)
        return List(n + 1) { i -> splineAt(points, lo + (hi - lo) * i / n) }
    }

    private fun splineAt(points: List<AxisPoint>, km: Double): Pair<Double, Double> {
        var l = 0
        var h = points.size - 1
        while (h - l > 1) {
            val m = (l + h) / 2
            if (points[m].km <= km) l = m else h = m
        }
        val p1 = points[l]
        val p2 = points[h]
        val p0 = points[(l - 1).coerceAtLeast(0)]
        val p3 = points[(h + 1).coerceAtMost(points.size - 1)]
        val t = if (p2.km - p1.km < 1e-9) 0.0 else ((km - p1.km) / (p2.km - p1.km)).coerceIn(0.0, 1.0)
        val t2 = t * t
        val t3 = t2 * t
        fun cr(a: Double, b: Double, c: Double, d: Double) =
            0.5 * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t2 + (-a + 3 * b - 3 * c + d) * t3)
        return cr(p0.lat, p1.lat, p2.lat, p3.lat) to cr(p0.lon, p1.lon, p2.lon, p3.lon)
    }

    /** Точка `(lat, lon)` оси на километре [km] (интерполяция; за пределами оси - её конец); null - ось короче двух точек. */
    fun pointAt(points: List<AxisPoint>, km: Double): Pair<Double, Double>? =
        if (points.size < 2) null else at(points, km.coerceIn(points.first().km, points.last().km))

    private fun at(points: List<AxisPoint>, km: Double): Pair<Double, Double> {
        var l = 0
        var h = points.size - 1
        while (h - l > 1) {
            val m = (l + h) / 2
            if (points[m].km <= km) l = m else h = m
        }
        val a = points[l]
        val b = points[h]
        val t = if (b.km - a.km < 1e-9) 0.0 else ((km - a.km) / (b.km - a.km)).coerceIn(0.0, 1.0)
        return (a.lat + (b.lat - a.lat) * t) to (a.lon + (b.lon - a.lon) * t)
    }
}
