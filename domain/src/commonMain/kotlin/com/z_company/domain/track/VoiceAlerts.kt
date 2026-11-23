package com.z_company.domain.track

/**
 * Категории голосовых оповещений: у каждой свой переключатель, дистанция предупреждения и политика повтора.
 */
enum class VoiceCategory(val title: String) {
    DU61("Предупреждения ДУ-61"),
    CROSSINGS("Переезды"),
    BRAKE_TESTS("Места опробования тормозов"),
    PERMANENT_SPEED("Постоянные скорости"),
}

/** Политика повторов предупреждения, пока объект впереди. */
sealed class VoiceRepeat {
    /** Один раз (перестаём, когда объект остался позади). */
    data object Once : VoiceRepeat()

    /** По времени: не чаще, чем каждые [intervalSec]; 0 — без повтора. */
    data class Time(val intervalSec: Int) : VoiceRepeat()

    /**
     * По расстоянию: повторы, когда впереди осталось [steps] м (выбранные шаги; главный «за сколько предупреждать»
     * задаётся отдельно в [VoiceCategorySettings.distanceM]). Например главный 1500 м и шаги [1000, 500]:
     * «через 1500» при входе в дистанцию, потом «через 1000», «через 500».
     */
    data class Distance(val steps: List<Int>) : VoiceRepeat()
}

/** Настройки одной категории (хранятся в SharedPreferences на Android). */
data class VoiceCategorySettings(
    val enabled: Boolean,
    val distanceM: Int,
    val repeat: VoiceRepeat,
)

/**
 * Состояние повторов одного объекта (переезда/пробы/смены скорости): при каких остатках расстояния и когда говорить.
 * Чистая логика: [shouldSpeak] получает оставшееся расстояние (м, впереди > 0) и время (мс); [spokenAt] — когда говорили.
 */
class VoiceRepeatState(private val settings: VoiceCategorySettings) {
    private var spoken = false
    private var lastSpokenMs = 0L
    private var spokenSteps = 0

    /**
     * Надо ли говорить сейчас. [nowMs] — монотонное время, [dM] — расстояние до объекта по ходу (null — позади/не определено).
     * Смена объекта — новый [VoiceRepeatState].
     */
    fun shouldSpeak(nowMs: Long, dM: Double?): Boolean {
        if (dM == null || dM < -50.0) return false
        // Объект ушёл за пределы зоны предупреждения — состояние сбрасывается (войдём заново — скажем сначала).
        if (dM > settings.distanceM * 1.15) { reset(); return false }
        if (dM > settings.distanceM) return false
        val answer = when (val r = settings.repeat) {
            VoiceRepeat.Once -> !spoken
            is VoiceRepeat.Time -> when {
                !spoken || r.intervalSec <= 0 -> true
                nowMs - lastSpokenMs >= r.intervalSec * 1000L -> true
                else -> false
            }
            is VoiceRepeat.Distance -> {
                val steps = r.steps.filter { it > 0 }.sortedDescending()
                when {
                    !spoken -> { spokenSteps = 1; true }
                    spokenSteps <= steps.size && dM <= steps[spokenSteps - 1] -> { spokenSteps++; true }
                    else -> false
                }
            }
        }
        if (answer && !spoken) spoken = true
        if (answer) lastSpokenMs = nowMs
        return answer
    }

    /** Объект остался позади или пропал из поля зрения — состояние сбрасывается. */
    fun reset() { spoken = false; lastSpokenMs = 0L; spokenSteps = 0 }
}

/**
 * Тормозные пробы и константные скорости — решения, что озвучивать при отправлении со станции. Чистые функции.
 */
object VoiceTriggers {

    /**
     * Порог стоянки, после которого при отправлении объявляется проба: [passenger] — 20 минут, остальные — 30. Миллисекунды.
     */
    fun dwellThresholdMs(passenger: Boolean): Long = (if (passenger) 20 else 30) * 60_000L

    /**
     * Доступные расстояния повторов для главного предупреждения [distanceM] (решение владельца): главное 500 м — повтор
     * 200 м; 1 км — 500 и/или 300 м; 1,5 км — 1 км, 0,5, 0,3; 2 км — 1,5/1/0,5 км; 3 км — 2/1,5/1 км.
     */
    fun repeatOptions(distanceM: Int): List<Int> = when (distanceM) {
        500 -> listOf(200)
        1000 -> listOf(500, 300)
        1500 -> listOf(1000, 500, 300)
        2000 -> listOf(1500, 1000, 500)
        3000 -> listOf(2000, 1500, 1000)
        else -> emptyList()
    }

    /**
     * Место опробования тормозов впереди по ходу: ближайшее по направлению движения. [dir] = +1 к росту км оси (уже
     * учитывает разворот оси); места другого направления и UNASSIGNED (не назначено — не показывается) пропускаются.
     * [maxKm] — дальняя граница перегона (км оси следующей станции): проба за ней не берётся — она на следующем перегоне.
     */
    fun brakeTestAhead(tests: List<SectionBrakeTest>, fromKm: Double, dir: Int, maxKm: Double? = null): SectionBrakeTest? {
        val wanted = if (dir >= 0) BrakeTestDirection.FORWARD else BrakeTestDirection.REVERSE
        return tests.filter { it.direction == wanted }
            .filter { if (dir >= 0) it.km > fromKm else it.km < fromKm }
            .filter { maxKm == null || (if (dir >= 0) it.km <= maxKm + 1e-9 else it.km >= maxKm - 1e-9) }
            .minByOrNull { kotlin.math.abs(it.km - fromKm) }
    }

    /** Расстояние до места опробования по ходу, м (положительное — впереди). */
    fun brakeTestDistanceM(t: SectionBrakeTest, fromKm: Double, dir: Int): Double = (t.km - fromKm) * dir * 1000.0

    /**
     * Формулировка пробы при отправлении. [firstStation] — станция первая в списке плеча: время стоянки там неизвестно
     * (только время отправления) — проба объявляется всегда, «после отправления с начальной станции». Промежуточная
     * станция: объявляется только при стоянке сверх порога ([dwellMs] ≥ 20/30 мин), та же формулировка. Примечание:
     * время стоянки сейчас — GPS; когда в «Поезде» появятся зафиксированные (авто/ручные) времена станций, [dwellMs]
     * будет браться оттуда — вызов менять не нужно.
     */
    fun brakeDeparturePhrase(firstStation: Boolean, dwellMs: Long, passenger: Boolean, test: SectionBrakeTest, kmMarks: List<KmMark>): WarnPhrase? {
        if (!firstStation && dwellMs < dwellThresholdMs(passenger)) return null // промежуточная без превышения — молчим
        val abs = KmMarks.toAbs(kmMarks, test.km) ?: return null
        val (km, pk) = TrackWarnings.split(abs)
        val railKm = test.railKm ?: km
        val railPk = test.picket ?: pk
        return WarnPhrases.brakeDeparture(railKm, railPk)
    }

    /** Фраза подхода к месту опробования: «Через N метров место опробования тормозов» (N из настроек, округление — на вызывающем). */
    fun brakeApproachPhrase(meters: Int): WarnPhrase = WarnPhrases.brakeApproach(meters)
}
