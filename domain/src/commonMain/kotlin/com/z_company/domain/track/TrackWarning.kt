package com.z_company.domain.track

import kotlin.math.roundToInt

/*
 * Предупреждения на участке (ограничение скорости, опускание токоприёмников, выключение тока и прочее), которые машинист
 * вносит вручную. Хранятся на устройстве по id участка. Чистая логика KMP.
 */

enum class WarningType(val title: String) {
    SPEED("Ограничение"),
    PANTOGRAPH("Опускание"),
    POWER_OFF("Выключение тока"),
    OTHER("Прочее"),
}

/**
 * Предупреждение. Место задано километрами и пикетами ([startAbsKm], [endAbsKm] - железнодорожные км, 142.4 = 142 км 5 пк);
 * у участка без отметок км - километрами от начала оси ([startRelKm], [endRelKm]).
 */
data class TrackWarning(
    val id: String,
    val sectionId: String,
    val startAbsKm: Double?,
    val endAbsKm: Double?,
    val startRelKm: Double,
    val endRelKm: Double,
    val type: WarningType,
    val speedKmh: Int?,
    val note: String,
    /** Станция или перегон, из которого создано (для списка). */
    val place: String,
    val trackLabel: String? = null,
) {
    /** Короткая подпись на графике и карте. */
    val label: String
        get() = when (type) {
            WarningType.SPEED -> "ограничение ${speedKmh ?: "?"} км/ч"
            WarningType.PANTOGRAPH -> "опустить токоприёмники"
            WarningType.POWER_OFF -> "выключить ток"
            WarningType.OTHER -> note.ifBlank { "предупреждение" }
        }

    /** Подпись на профиле пути: у ограничения скорости - только число («40»), у остальных видов - текст предупреждения. */
    val chartLabel: String
        get() = if (type == WarningType.SPEED) "${speedKmh ?: "?"}" else label

    /** Заголовок карточки на карте: «Ограничение 40 км/ч». */
    val title: String get() = label.replaceFirstChar { it.uppercase() }

    /** Что делать/что за предупреждение - для озвучки (без расстояния). */
    private val instruction: String
        get() = when (type) {
            WarningType.SPEED -> "ограничение скорости на ${speedKmh ?: 0}"
            WarningType.PANTOGRAPH -> "опустите токоприёмники"
            WarningType.POWER_OFF -> "выключите ток"
            WarningType.OTHER -> note.ifBlank { "предупреждение" }
        }

    private val noteSuffix: String get() = if (type != WarningType.OTHER && note.isNotBlank()) ". $note" else ""

    /** Текст для озвучки; [meters] - расстояние до начала. */
    fun spoken(meters: Int): String = "Через $meters ${meterWord(meters)} $instruction$noteSuffix"

    /** Фраза из предзаписанных фрагментов: «Через пятьсот метров ограничение скорости на сорок километров в час». */
    fun spokenPhrase(meters: Int): WarnPhrase = when (type) {
        WarningType.SPEED -> WarnPhrases.duAhead(WarnPhrases.Kind.SPEED, meters, speedKmh)
        WarningType.PANTOGRAPH -> withNoteSuffix(WarnPhrases.duAhead(WarnPhrases.Kind.PANTOGRAPH, meters))
        WarningType.POWER_OFF -> withNoteSuffix(WarnPhrases.duAhead(WarnPhrases.Kind.POWER_OFF, meters))
        WarningType.OTHER -> WarnPhrases.text(
            if (meters in 1..9999) "${WarnPhrases.approachText(meters)} $instruction" else spoken(meters)
        )
    }

    /**
     * Озвучка при заходе головы поезда в зону: у ограничения скорости - «Ограничение скорости на 40» (выход озвучивается
     * отдельно, [spokenExit]); у остальных видов - сама инструкция («Опустите токоприёмники»).
     */
    fun spokenEnter(): String =
        if (type == WarningType.SPEED) "Ограничение скорости на ${speedKmh ?: 0}$noteSuffix" else "${instruction.replaceFirstChar { it.uppercase() }}$noteSuffix"

    /** Фраза из предзаписанных фрагментов для [spokenEnter]; произвольный note добавляется фолбэком-текстом. */
    fun spokenEnterPhrase(): WarnPhrase = when (type) {
        WarningType.SPEED -> withNoteSuffix(WarnPhrases.duEnter(WarnPhrases.Kind.SPEED, speedKmh))
        WarningType.PANTOGRAPH -> withNoteSuffix(WarnPhrases.duEnter(WarnPhrases.Kind.PANTOGRAPH))
        WarningType.POWER_OFF -> withNoteSuffix(WarnPhrases.duEnter(WarnPhrases.Kind.POWER_OFF))
        WarningType.OTHER -> WarnPhrases.text(spokenEnter())
    }

    /** Озвучка выхода: только у ограничения скорости, когда зону проследовал весь поезд; у остальных видов выхода нет. */
    fun spokenExit(): String? =
        if (type == WarningType.SPEED) "Конец ограничения скорости на ${speedKmh ?: 0}" else null

    /** Фраза выхода из предзаписанных фрагментов; [constSpeedKmh] - постоянная скорость после ограничения (если задана). */
    fun spokenExitPhrase(constSpeedKmh: Int? = null): WarnPhrase? =
        if (type == WarningType.SPEED) withNoteSuffix(WarnPhrases.duExit(speedKmh ?: 0, constSpeedKmh)) else null

    /** note у предзаписанной фразы не предзаписан - он добавляется «хвостом», который после фрагментов скажет системный TTS. */
    private fun withNoteSuffix(p: WarnPhrase): WarnPhrase =
        if (note.isNotBlank()) {
            val tail = noteSuffix.trimStart('.', ' ')
            WarnPhrase(p.keys, p.text + ". " + tail, tail)
        } else p

    private fun meterWord(n: Int): String {
        val a = n % 100
        val b = n % 10
        return if (a in 11..14) "метров" else when (b) { 1 -> "метр"; 2, 3, 4 -> "метра"; else -> "метров" }
    }
}

/** Предупреждение, привязанное к оси выбранного участка: [fromKm] <= [toKm] - км оси. */
data class ResolvedWarning(val warning: TrackWarning, val fromKm: Double, val toKm: Double)

object TrackWarnings {
    /** Км и пикет (1..10) -> железнодорожный км. */
    fun absKm(km: Int, picket: Int): Double = km + (picket - 1) / 10.0

    /** Железнодорожный км -> (км, пикет) для полей ввода. */
    fun split(absKm: Double): Pair<Int, Int> {
        val p = KmMarks.position(absKm)
        return p.km to p.picket
    }

    /**
     * Место на оси участка; null - такого километра на участке нет. Если километровая координата на участке встречается несколько раз
     * (смена нумерации), выбирается вхождение, ближайшее к месту предупреждения ([placeRange]: станция или перегон); километр может
     * относиться к соседнему месту - берётся ближайшее, а не только лежащее внутри. Конец зоны - вхождение, ближайшее к началу. Место
     * неизвестно - первое по ходу участка, как раньше.
     */
    fun resolve(section: SectionProfile, w: TrackWarning, legStops: List<com.z_company.domain.util.TrainMapStop> = emptyList()): ResolvedWarning? {
        if (w.sectionId != section.id) return null
        val a: Double
        val b: Double
        if (w.startAbsKm != null && w.endAbsKm != null && section.kmMarks.isNotEmpty()) {
            val ac = KmMarks.candidates(section.kmMarks, w.startAbsKm)
            val bc = KmMarks.candidates(section.kmMarks, w.endAbsKm)
            val range = placeRange(section, w, legStops)
            a = if (ac.size > 1 && range != null) ac.minByOrNull { distanceTo(range, it) }!! else KmMarks.toRel(section.kmMarks, w.startAbsKm) ?: return null
            b = if (bc.size > 1) bc.minByOrNull { kotlin.math.abs(it - a) }!! else KmMarks.toRel(section.kmMarks, w.endAbsKm) ?: return null
        } else {
            a = w.startRelKm
            b = w.endRelKm
        }
        return ResolvedWarning(w, minOf(a, b), maxOf(a, b))
    }

    private fun distanceTo(range: Pair<Double, Double>, km: Double): Double = when {
        km < range.first -> range.first - km
        km > range.second -> km - range.second
        else -> 0.0
    }

    /** Сообщение, когда ограничение попадает туда, где километраж неизвестен. */
    const val UNKNOWN_KM_MESSAGE =
        "На этом участке режимная карта уточняется: километраж здесь неизвестен, поставить ограничение нельзя. Свяжитесь с поддержкой, чтобы уточнить информацию."

    /**
     * Можно ли ставить предупреждение в найденное место: не за пределами оси участка (километр «вытянут» за край продолжением нумерации) и не в
     * серой зоне профиля (`noData`), где километраж неизвестен. null - можно; иначе текст для пользователя.
     */
    fun placementIssue(section: SectionProfile, r: ResolvedWarning): String? {
        if (r.fromKm < -0.05 || r.toKm > section.lengthKm + 0.05) return UNKNOWN_KM_MESSAGE
        if (section.elements.any { it.noData && it.endKm > r.fromKm && it.startKm < r.toKm }) return UNKNOWN_KM_MESSAGE
        return null
    }

    /** Станция плеча дальше этого от оси участка на нём «не лежит» (м). */
    const val STATION_MAX_OFFSET_M = 500.0

    /**
     * Километр оси, где находится станция [name]: сначала по станциям плеча [legStops] (полный список, с координатами - проекция на ось не
     * зависит от написания названия), затем по станциям самого участка (на нём часть станций может отсутствовать). null - станции на оси нет.
     */
    fun stationKm(section: SectionProfile, name: String, legStops: List<com.z_company.domain.util.TrainMapStop>): Double? {
        legStops.firstOrNull { SectionPicker.sameStation(it.name, name) }?.let { stop ->
            val hit = section.axis.locator.project(stop.latitude, stop.longitude)
            if (hit != null && hit.offsetM <= STATION_MAX_OFFSET_M) return hit.kmM / 1000.0
        }
        return section.stations.firstOrNull { SectionPicker.sameStation(it.name, name) }?.km
    }

    /**
     * Диапазон оси, где находится место предупреждения: сохранённые границы места (создано на профиле), иначе по названию - станция
     * («Луга») или перегон («Лужская — Луга») по станциям плеча и участка ([stationKm]). null - место не найдено на участке.
     */
    fun placeRange(section: SectionProfile, w: TrackWarning, legStops: List<com.z_company.domain.util.TrainMapStop> = emptyList()): Pair<Double, Double>? {
        if (w.endRelKm > w.startRelKm + 1e-9) return w.startRelKm to w.endRelKm
        val names = w.place.split(" — ").map { it.trim() }.filter { it.isNotEmpty() }
        if (names.isEmpty() || names.size > 2) return null
        val kms = names.map { n -> stationKm(section, n, legStops) ?: return null }
        return kms.min() to kms.max()
    }

    /** Расстояние до ближнего края зоны впереди по ходу, м; null - зона позади или поезд уже внутри. [dir] = +1 к росту км оси. */
    fun distanceAheadM(r: ResolvedWarning, posKm: Double, dir: Int): Double? {
        val d = if (dir >= 0) r.fromKm - posKm else posKm - r.toKm
        return if (d >= 0) d * 1000.0 else null
    }

    /** Голова поезда внутри зоны (не раньше и не после неё). */
    fun headInsideZone(r: ResolvedWarning, posKm: Double): Boolean = posKm >= r.fromKm - 1e-9 && posKm <= r.toKm + 1e-9

    /**
     * Ограничения скорости, начинающиеся на перегоне впереди по ходу (для сводки при выходе на перегон): начало зоны -
     * впереди головы [headKm] и не дальше оси следующей станции [stretchEndKm]. Уже действующие (голова внутри) и
     * начавшиеся за перегоном не берутся. Список - по возрастанию расстояния до начала.
     */
    fun speedRestrictionsAheadOnStretch(
        zones: List<ResolvedWarning>, headKm: Double, dir: Int, stretchEndKm: Double,
    ): List<ResolvedWarning> {
        if (!headKm.isFinite() || !stretchEndKm.isFinite() || dir == 0) return emptyList()
        return zones.asSequence()
            .filter { it.warning.type == WarningType.SPEED }
            .map { it to if (dir >= 0) it.fromKm else it.toKm }
            .filter { (_, start) -> (start - headKm) * dir > 1e-9 && (start - stretchEndKm) * dir <= 1e-9 }
            .sortedBy { (_, start) -> (start - headKm) * dir }
            .map { it.first }
            .toList()
    }

    /**
     * Поезд находится на действующем ограничении скорости: зона пересекается с занятым им отрезком оси - от головы [headKm] до хвоста
     * на [lengthKm] позади по ходу ([dir] = +1 к росту км оси; длина не указана - только голова). Касание краями - ещё на ограничении.
     */
    fun trainOnSpeedRestriction(zones: List<ResolvedWarning>, headKm: Double, dir: Int, lengthKm: Double?): Boolean {
        if (!headKm.isFinite() || dir == 0) return false
        val length = lengthKm?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val front = maxOf(headKm, headKm - dir * length)
        val back = minOf(headKm, headKm - dir * length)
        return zones.any { r ->
            r.warning.type == WarningType.SPEED && minOf(r.fromKm, r.toKm) <= front + 1e-9 && maxOf(r.fromKm, r.toKm) >= back - 1e-9
        }
    }

    fun roundedMeters(m: Double): Int = ((m / 50.0).roundToInt() * 50).coerceAtLeast(50)
}

/** Событие проезда зоны предупреждения. */
enum class WarningEvent { ENTER, EXIT }

/**
 * Следит за проездом предупреждений: «зашли головой» ([WarningEvent.ENTER]) и «проследовали всей длиной» ([WarningEvent.EXIT],
 * только у ограничения скорости; у остальных видов событие одно - заход). Состояние на предупреждение: не видели - до зоны -
 * в зоне (ждём выход хвоста) - закончено. Если первый раз головы уже внутри - заход озвучивается; уже за зоной - молчим.
 * Скачок через короткую зону между двумя фиксами даёт оба события сразу. Смена участка или направления - [reset].
 */
class WarningPassTracker {
    private enum class State { BEFORE, INSIDE, DONE }

    private val states = HashMap<String, State>()

    fun reset() = states.clear()

    fun forget(id: String) { states.remove(id) }

    /** Предупреждение проследовано (заход для видов без выхода, выход всем составом - у ограничения скорости) или осталось позади. */
    fun isDone(id: String): Boolean = states[id] == State.DONE

    data class Events(val passages: List<Pair<TrackWarning, WarningEvent>>, val noMore: Boolean)

    fun updateAll(zones: List<ResolvedWarning>, headKm: Double, dir: Int, lengthKm: Double?): Events {
        val passages = zones.flatMap { zone ->
            update(zone, headKm, dir, lengthKm).map { zone.warning to it }
        }
        return Events(passages, passages.isNotEmpty() && zones.all { isDone(it.warning.id) })
    }

    /**
     * [headKm] - голова на оси участка, [dir] = +1 к росту км оси, [lengthKm] - длина поезда (null - 0, выход по голове).
     * События возвращаются в порядке ENTER, EXIT.
     */
    fun update(r: ResolvedWarning, headKm: Double, dir: Int, lengthKm: Double?): List<WarningEvent> {
        val id = r.warning.id
        val head = headSide(r, headKm, dir)
        val speed = r.warning.type == WarningType.SPEED
        val out = ArrayList<WarningEvent>(2)
        var st = states[id]
        if (st == null) {
            if (head == Side.AFTER) {
                states[id] = if (speed && !tailClear(r, headKm, dir, lengthKm ?: 0.0)) State.INSIDE else State.DONE
                return out
            }
            st = State.BEFORE
        }
        if (st == State.BEFORE && head != Side.BEFORE) {
            out += WarningEvent.ENTER
            st = if (speed) State.INSIDE else State.DONE
        }
        if (st == State.INSIDE && head == Side.AFTER && tailClear(r, headKm, dir, lengthKm ?: 0.0)) {
            out += WarningEvent.EXIT
            st = State.DONE
        }
        states[id] = st
        return out
    }

    private enum class Side { BEFORE, INSIDE, AFTER }

    private fun headSide(r: ResolvedWarning, p: Double, dir: Int): Side =
        if (dir >= 0) when { p < r.fromKm -> Side.BEFORE; p > r.toKm -> Side.AFTER; else -> Side.INSIDE }
        else when { p > r.toKm -> Side.BEFORE; p < r.fromKm -> Side.AFTER; else -> Side.INSIDE }

    /** Хвост (позади головы на длину поезда) вышел за дальний край зоны. */
    private fun tailClear(r: ResolvedWarning, p: Double, dir: Int, lengthKm: Double): Boolean =
        if (dir >= 0) p - lengthKm >= r.toKm else p + lengthKm <= r.fromKm
}

/** Приоритеты голосовых сообщений ДУ-61: меньше число - раньше. */
enum class WarningSpeechPriority {
    ENTER, AHEAD, EXIT,
    /** После выхода всем составом, но до «больше предупреждений нет»: постоянная скорость, отложенная ограничением. */
    AFTER_EXIT,
    NO_MORE,
}

/** [key] - ключ состояния повторов фразы (тот же, что у вызывающего); null - фраза однократная. */
data class WarningSpeech(
    val phrase: WarnPhrase,
    val priority: WarningSpeechPriority,
    val key: String? = null,
    val shouldPlay: (() -> Boolean)? = null,
    val onPlayed: (() -> Unit)? = null,
    /** Говорится и на стоянке: остановка озвучки при фиксе «поезд стоит» её не прерывает (оповещение о стоянке). */
    val acrossStop: Boolean = false,
)

/** Фраза, когда последнее предупреждение проследовано. */
const val WARNING_SPEECH_NO_MORE = "Больше предупреждений нет"

/**
 * Очередь голосовых сообщений: говорится сперва заход головы на место ограничения, потом лежащее впереди, потом выход всем
 * составом, потом отложенная выходом постоянная скорость, потом «больше предупреждений нет»; внутри одного приоритета - в
 * порядке поступления. Одинаковое сообщение, уже стоящее в очереди, повторно не добавляется. Не потокобезопасна.
 */
class WarningSpeechQueue {
    private class Item(val seq: Long, val speech: WarningSpeech)

    private val items = ArrayList<Item>()
    private var seq = 0L

    fun add(phrase: WarnPhrase, priority: WarningSpeechPriority, key: String? = null) =
        add(WarningSpeech(phrase, priority, key))

    fun add(speech: WarningSpeech) {
        if (items.any {
                it.speech.priority == speech.priority && it.speech.phrase.text == speech.phrase.text &&
                    (speech.shouldPlay == null || it.speech.key == speech.key)
            }
        ) return
        items += Item(seq++, speech)
    }

    /** Следующее сообщение или null. */
    fun poll(): WarningSpeech? {
        val next = items.minWithOrNull(compareBy<Item> { it.speech.priority.ordinal }.thenBy { it.seq }) ?: return null
        items.remove(next)
        return next.speech
    }

    /**
     * При остановке оставляет сообщения о выходе и позже (они прозвучат с возобновлением движения) и сообщения,
     * которые звучат и на стоянке ([WarningSpeech.acrossStop]); [playing] - фраза, оборванная
     * на середине, она возвращается в очередь. Сброшенные ожидающие возвращаются: они не прозвучали.
     */
    fun retainCompletion(playing: WarningSpeech?): List<WarningSpeech> {
        fun drops(s: WarningSpeech) = s.priority < WarningSpeechPriority.EXIT && !s.acrossStop
        val dropped = items.filter { drops(it.speech) }.map { it.speech }
        items.removeAll { drops(it.speech) }
        if (playing != null && (playing.priority >= WarningSpeechPriority.EXIT || playing.acrossStop)) add(playing)
        return dropped
    }

    fun clear() = items.clear()

    val isEmpty: Boolean get() = items.isEmpty()
}
