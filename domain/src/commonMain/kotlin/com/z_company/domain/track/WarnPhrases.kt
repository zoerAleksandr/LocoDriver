package com.z_company.domain.track

/**
 * Голосовое сообщение. [keys] непуст - играются предзаписанные фрагменты (ogg в assets, [WarnPhrases.ASSET_DIR]); [tail] непуст -
 * после фрагментов дополнительно говорится системным TTS (произвольный note). Ключи пусты - весь [text] фолбэчится в TTS.
 * [text] всегда заполнен: полный текст фразы и ключ дедупликации очереди.
 */
data class WarnPhrase(val keys: List<String>, val text: String, val tail: String? = null)

/**
 * Сборка голосовых фраз предупреждений/проб тормозов/постоянной скорости из предзаписанных фрагментов. Эталон логики — python
 * tts/compose.py в рабочем каталоге; тесты сверяют Kotlin с эталоном. Числа раскладываются на части: количественные («две тысячи
 * пять»), составные порядковые в именительном («сорок пятый километр») и предложном («на сорок пятом километре») падежах.
 */
object WarnPhrases {
    /** Каталог ogg-фрагментов в assets модуля features/route. */
    const val ASSET_DIR = "warnings"

    // --- количественные части числа ---
    private fun cardParts(n: Int, accusative: Boolean = false): List<String> {
        require(n in 1..9999) { "число вне диапазона: $n" }
        val keys = ArrayList<String>()
        var rest = n
        val t = rest / 1000
        rest %= 1000
        if (t > 0) keys += if (accusative && t == 1) "acc_1k" else "card_${t}k"
        val h = rest / 100
        rest %= 100
        if (h > 0) keys += "card_${h}00"
        if (rest in 10..19) {
            keys += "card_$rest"
            rest = 0
        } else if (rest >= 20) {
            keys += "card_${rest / 10 * 10}"
            rest %= 10
        }
        if (rest > 0) keys += "card_$rest"
        return keys
    }

    // --- порядковая последняя часть: им.п. (ord_) / предл.п. (ordp_) / род.п. (ordg_) ---
    private fun ordinalParts(n: Int, prefix: String): List<String> {
        require(n in 1..9999) { "число вне диапазона: $n" }
        val keys = ArrayList<String>()
        var rest = n
        val t = rest / 1000
        rest %= 1000
        if (t > 0) keys += "card_${t}k"
        val h = rest / 100
        rest %= 100
        if (h > 0) {
            if (rest == 0) keys += "${prefix}_${h}00" else keys += "card_${h}00"
        }
        if (rest >= 10) {
            if (rest < 20) {
                keys += "${prefix}_$rest"
                rest = 0
            } else {
                val d = rest / 10
                rest %= 10
                if (rest == 0) keys += "${prefix}_${d * 10}" else keys += "card_${d * 10}"
            }
        }
        if (rest > 0) keys += "${prefix}_$rest"
        return keys
    }

    private fun ordinalNom(n: Int) = ordinalParts(n, "ord")
    private fun ordinalPrep(n: Int) = ordinalParts(n, "ordp")
    private fun ordinalGen(n: Int) = ordinalParts(n, "ordg")

    /** «метр/метра/метров» → ключ фрагмента. */
    private fun meterWordKey(n: Int): String {
        val a = n % 100
        val b = n % 10
        val w = if (a in 11..14) "метров"
        else when (b) {
            1 -> "метр"
            2, 3, 4 -> "метра"
            else -> "метров"
        }
        return when (w) {
            "метр" -> "m_1"
            "метра" -> "m_2"
            else -> "m_5"
        }
    }

    private fun kilometerWordKey(n: Int): String {
        val a = n % 100
        val b = n % 10
        val w = if (a in 11..14) "километров"
        else when (b) {
            1 -> "километр"
            2, 3, 4 -> "километра"
            else -> "километров"
        }
        return when (w) {
            "километр" -> "km_1"
            "километра" -> "km_2"
            else -> "km_5"
        }
    }

    /** «Через N метров» одним куском (шаг 50, 50–3000), иначе сборка из частей. */
    private fun apprKeys(meters: Int): List<String> =
        if (meters % 50 == 0 && meters in 50..3000) listOf("appr_$meters")
        else listOf("through") + cardParts(meters, accusative = true) + meterWordKey(meters)

    internal fun approachText(meters: Int): String = phrase(apprKeys(meters)).text

    /** «N километров в час» одним куском (1–250), иначе сборка из частей. */
    private fun kmhKeys(speed: Int): List<String> =
        if (speed in 1..250) listOf("kmh_$speed") else cardParts(speed) + "kmh"

    /** «ограничение скорости на N километров в час» одним куском (1–250) - «на» не обрывается перед числом. */
    private fun duOnKeys(speed: Int): List<String> =
        if (speed in 1..250) listOf("du_on_$speed") else listOf("du_speed_on") + kmhKeys(speed)

    private fun phrase(keys: List<String>): WarnPhrase {
        val missing = keys.firstOrNull { it !in WarnFragmentTexts.TEXTS }
        if (missing != null) throw IllegalStateException("нет фрагмента $missing")
        return WarnPhrase(keys, keys.joinToString(" ") { WarnFragmentTexts.TEXTS[it]!! })
    }

    /** Текстовая фраза без предзаписи (произвольный note, название перегона) — фолбэк в TTS. */
    fun text(value: String): WarnPhrase = WarnPhrase(emptyList(), value)

    // --- ДУ61: предупреждения (миррор TrackWarning.spoken/spokenEnter/spokenExit) ---

    /** Вид предупреждения для [duAhead]/[duEnter]. */
    enum class Kind { SPEED, PANTOGRAPH, POWER_OFF, OTHER }

    /** «Через пятьсот метров опустите токоприёмники» / «…ограничение скорости на сорок километров в час». */
    fun duAhead(kind: Kind, meters: Int, speed: Int? = null): WarnPhrase {
        val keys = ArrayList<String>(apprKeys(meters))
        when (kind) {
            Kind.PANTOGRAPH -> keys += "du_pantograph"
            Kind.POWER_OFF -> keys += "du_power_off"
            Kind.SPEED -> keys += duOnKeys(speed ?: 0)
            Kind.OTHER -> throw IllegalArgumentException("OTHER не озвучивается фрагментами")
        }
        return phrase(keys)
    }

    /** Вход в зону: «Опустите токоприёмники» / «Выключите ток» / «Ограничение скорости на сорок километров в час». */
    fun duEnter(kind: Kind, speed: Int? = null): WarnPhrase = when (kind) {
        Kind.PANTOGRAPH -> phrase(listOf("du_pantograph_cap"))
        Kind.POWER_OFF -> phrase(listOf("du_power_off_cap"))
        Kind.SPEED -> phrase(listOf("du_speed_cap") + kmhKeys(speed ?: 0))
        Kind.OTHER -> throw IllegalArgumentException("OTHER не озвучивается фрагментами")
    }

    /**
     * Выход: «Конец ограничения скорости на шестьдесят километров в час», при заданной постоянной скорости — ещё
     * «Постоянная скорость восемьдесят километров в час».
     */
    fun duExit(speed: Int, constSpeed: Int? = null): WarnPhrase {
        val keys = ArrayList<String>(listOf("du_speed_end") + kmhKeys(speed))
        if (constSpeed != null) keys += listOf("const_after_end") + kmhKeys(constSpeed)
        return phrase(keys)
    }

    /** «Больше предупреждений нет». */
    fun duNoMore(): WarnPhrase = phrase(listOf("du_no_more"))

    /** «Впереди переезд» или «Через N метров переезд». */
    fun crossing(meters: Int): WarnPhrase =
        if (meters <= 0) phrase(listOf("crossing_ahead"))
        else phrase(apprKeys(meters) + "crossing_tail")

    // --- пробы тормозов и постоянная скорость ---

    /** «Внимание. На этом перегоне нужна проба тормозов, после сокращенного опробования, на N километре, M пикете». */
    fun brakeShort(km: Int, pk: Int): WarnPhrase = brakePhrase("brake_short_head", km, pk)

    /** «Внимание. На этом перегоне нужна проба тормозов, после отправления с начальной станции на N километре, M пикете». */
    fun brakeDeparture(km: Int, pk: Int): WarnPhrase = brakePhrase("brake_depart_head", km, pk)

    /** «Внимание. На этом перегоне место опробования тормозов на N километре, M пикете» (отмеченное постоянное место). */
    fun brakePlace(km: Int, pk: Int): WarnPhrase = brakePhrase("brake_place_head", km, pk)

    private fun brakePhrase(head: String, km: Int, pk: Int): WarnPhrase =
        phrase(listOf("warn", head) + "na" + ordinalPrep(km) + "km_prep" + ordinalPrep(pk) + "picket_prep")

    /** «Через N метров проба тормозов» (N — настройка пользователя). */
    fun brakeApproach(meters: Int): WarnPhrase =
        phrase(apprKeys(meters) + "brake_approach_tail")


    /** «На этом перегоне постоянная скорость N километров в час». */
    fun constSpeed(speed: Int): WarnPhrase = phrase(listOf("const_speed_head") + kmhKeys(speed))

    /** «На всём участке постоянная скорость N километров в час» голосом Веры. */
    fun constSpeedWholeSection(speed: Int): WarnPhrase = phrase(listOf("const_whole_head") + kmhKeys(speed))

    /** «Сейчас проба тормозов» голосом Веры. */
    fun brakeAtPlace(): WarnPhrase = phrase(listOf("brake_at_place"))

    /** Доступные пороги оповещения о стоянке, мин (настройка «Стоянка»); для каждого - цельная запись Веры. */
    val DWELL_MINUTES = listOf(5, 20, 30)

    /** «Мы стоим уже N минут» (N - выбранный порог стоянки из [DWELL_MINUTES]). */
    fun dwell(minutes: Int): WarnPhrase =
        if (minutes in DWELL_MINUTES) phrase(listOf("dwell_$minutes")) else text("Мы стоим уже $minutes минут")

    /** «Через N километров смена постоянной скорости на S километров в час». */
    fun constChange(distKm: Int, new: Int): WarnPhrase =
        phrase(listOf("const_change_head") + cardParts(distKm) + kilometerWordKey(distKm) + "const_change_to" + kmhKeys(new))

    /** «Через N метров смена постоянной скорости на S километров в час» (N < 1000). */
    fun constChangeM(meters: Int, new: Int): WarnPhrase =
        phrase(apprKeys(meters) + "const_change_to" + kmhKeys(new))

    /**
     * Предупреждение о смене с точным расстоянием: целые километры - «Через два километра …», остальное (в том числе
     * полтора) - «Через тысячу пятьсот метров …»; раньше 1,5 км превращались в «через один километр».
     */
    fun constChangeExact(meters: Int, new: Int): WarnPhrase =
        if (meters >= 1000 && meters % 1000 == 0) constChange(meters / 1000, new) else constChangeM(meters, new)

    /** «Постоянная скорость N километров в час» - новая скорость уже действует для состава. */
    fun constNewSpeed(speed: Int): WarnPhrase = phrase(listOf("const_after_end") + kmhKeys(speed))

    /**
     * Первый участок перегона с несколькими зонами: «На этом перегоне постоянная скорость шестьдесят километров в час
     * до сорок пятого километра, пятого пикета, далее сорок километров в час».
     */
    fun constZone(km: Int, pk: Int, s1: Int, s2: Int): WarnPhrase =
        phrase(listOf("const_speed_head") + kmhKeys(s1) + "do" + ordinalGen(km) + "km_gen" +
            ordinalGen(pk) + "picket_gen" + "dalee" + kmhKeys(s2))

    /** «Впереди ограничение скорости. S километров в час. K километр P пикет» (пикет опционален). */
    fun speedLimit(km: Int, pk: Int? = null, speed: Int? = null): WarnPhrase {
        val keys = ArrayList<String>(listOf("limit_head"))
        if (speed != null) keys += kmhKeys(speed)
        keys += ordinalNom(km) + "km_nom"
        if (pk != null) keys += ordinalNom(pk) + "picket_nom"
        return phrase(keys)
    }

    /** «На перегоне ограничения скорости: на K1 километре, на K2 километре…» — все километры перегона. */
    fun speedLimitList(kms: List<Int>): WarnPhrase {
        require(kms.isNotEmpty()) { "пустой список километров" }
        val keys = ArrayList<String>(listOf("limit_list_head"))
        kms.forEach { keys += listOf("na") + ordinalPrep(it) + listOf("km_prep") }
        return phrase(keys)
    }

    /**
     * Сводка перегона с ДУ-61 при выходе на него. Одно ограничение: «На этом перегоне постоянная скорость S километров
     * в час, на K километре P пикете ограничение скорости на V километров в час»; несколько: «…, ещё будет три
     * ограничения скорости, первое на K километре P пикете, ограничение скорости на V километров в час». Постоянной
     * скорости нет ([constSpeedKmh] == null) - «Внимание.» вместо неё; километр первого неизвестен ([km]/[pk] == null) -
     * только количество, без места; скорость первого не задана - место без скорости. «Ещё будет N ограничения скорости»
     * (1-10) и «ограничение скорости на N километров в час» - цельными кусками (у livetts у каждого куска своя
     * интонация, мелкие склейки звучат чужим тоном и обрывом; 11+ - сборка «ещё будет» + число + «ограничений»).
     */
    fun duPeregon(constSpeedKmh: Int?, count: Int, km: Int?, pk: Int?, firstSpeedKmh: Int?): WarnPhrase {
        require(count >= 1) { "нет ограничений" }
        val keys = ArrayList<String>()
        if (constSpeedKmh != null) keys += listOf("const_speed_head") + kmhKeys(constSpeedKmh) else keys += "warn"
        val location = if (km != null && pk != null) {
            val parts = ArrayList<String>(listOf("na") + ordinalPrep(km) + "km_prep" + ordinalPrep(pk) + "picket_prep")
            if (firstSpeedKmh != null && firstSpeedKmh > 0) parts += duOnKeys(firstSpeedKmh)
            parts
        } else emptyList()
        if (count == 1 && location.isNotEmpty()) {
            keys += location
        } else {
            keys += when (count) {
                in 1..10 -> listOf("more_cnt_$count")
                else -> listOf("more_limits_head") + cardParts(count) + "limit_5"
            }
            if (count > 1) keys += listOf("limit_first") + location
        }
        return phrase(keys)
    }
}
