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
 * Состояние повторов одного объекта: [shouldSpeak] получает оставшееся расстояние и время последнего GPS-фикса.
 */
class VoiceRepeatState(private val settings: VoiceCategorySettings) {
    private val steps = (settings.repeat as? VoiceRepeat.Distance)?.steps.orEmpty()
        .filter { it in 1 until settings.distanceM }.distinct().sortedDescending()
    private var spoken = false
    private var lastSpokenMs = 0L
    private var passedSteps = 0

    /**
     * Надо ли говорить сейчас. [nowMs] — время фикса в мс, [dM] — расстояние до объекта по ходу (null — позади/не определено).
     * Смена объекта — новый [VoiceRepeatState].
     */
    fun shouldSpeak(nowMs: Long, dM: Double?): Boolean {
        if (dM == null || !dM.isFinite() || dM < 0.0) return false
        // Объект ушёл за пределы зоны предупреждения — состояние сбрасывается (войдём заново — скажем сначала).
        if (dM > settings.distanceM * 1.15) { reset(); return false }
        if (dM > settings.distanceM) return false
        val answer = when (val r = settings.repeat) {
            VoiceRepeat.Once -> !spoken
            is VoiceRepeat.Time -> !spoken ||
                (r.intervalSec > 0 && nowMs - lastSpokenMs >= r.intervalSec * 1000L)
            is VoiceRepeat.Distance -> {
                val nextStep = steps.getOrNull(passedSteps)
                val due = !spoken || (nextStep != null && dM <= nextStep)
                if (due) {
                    // Учитываем пороги, уже достигнутые или названные в текущей фразе после округления.
                    val announcedDistanceM = minOf(dM, TrackWarnings.roundedMeters(dM).toDouble())
                    while (passedSteps < steps.size && announcedDistanceM <= steps[passedSteps]) passedSteps++
                }
                due
            }
        }
        if (answer) {
            spoken = true
            lastSpokenMs = nowMs
        }
        return answer
    }

    /** Начать новый подход к объекту. */
    fun reset() { spoken = false; lastSpokenMs = 0L; passedSteps = 0 }
}

/** Что видит счётчик стоянки: движение, стоянка или фикса нет/несвежий (время не идёт и не сбрасывается). */
enum class DwellFix { MOVING, STANDING, UNKNOWN }

/**
 * Оповещение о стоянке: «Мы стоим уже N минут» по выбранным порогам (5/20/30). Стоянка начинается с первого свежего
 * фикса «стоит» (медленнее [VoiceTriggers.MOVEMENT_SPEED_KMH]) после движения; каждый порог срабатывает один раз
 * за стоянку, движение сбрасывает счётчик. [DwellFix.UNKNOWN] держит состояние: пропадание фиксов не останавливает
 * и не обнуляет счётчик. Время - поступления фикса (те же часы, что у свежести).
 */
class DwellAnnouncements {
    private var standingSinceMs: Long? = null
    private val spoken = mutableSetOf<Int>()

    /** Один такт; возвращает минуты выбранных порогов, о которых сказать сейчас (по возрастанию). */
    fun update(state: DwellFix, nowMs: Long, thresholdsMin: Collection<Int>): List<Int> {
        when (state) {
            DwellFix.MOVING -> {
                standingSinceMs = null
                spoken.clear()
                return emptyList()
            }
            DwellFix.UNKNOWN -> return emptyList()
            DwellFix.STANDING -> Unit
        }
        val since = standingSinceMs
        if (since == null) {
            standingSinceMs = nowMs
            return emptyList()
        }
        val elapsed = nowMs - since
        if (elapsed < 0L) return emptyList()
        return thresholdsMin.filter { it > 0 && elapsed >= it * 60_000L && spoken.add(it) }.sorted()
    }
}

/**
 * Тормозные пробы и константные скорости — решения, что озвучивать при отправлении со станции. Чистые функции.
 */
object VoiceTriggers {

    /** Нижняя граница движения для оповещений и верхняя граница стоянки для пробы при отправлении. */
    const val MOVEMENT_SPEED_KMH = 5.0

    fun canAnnounce(speedKmh: Double?): Boolean =
        speedKmh != null && speedKmh.isFinite() && speedKmh >= MOVEMENT_SPEED_KMH

    /** Фикс для оповещений свежий, пока с его поступления прошло меньше этого. */
    const val FIX_TIMEOUT_MS = 3_000L

    /**
     * Свежесть фикса считается только по времени его ПОСТУПЛЕНИЯ ([receivedAtMs]) и часам телефона ([nowMs]) - одни часы.
     * Время самого фикса ставит GNSS: это другие часы. Часы телефона уходят вперёд (синхронизация правит их раз в сутки и
     * только при расхождении больше 2 с), и тогда каждый живой фикс оказывается старше лимита - озвучка молчит всю
     * поездку, хотя «Проверить» звучит.
     */
    fun fixIsFresh(receivedAtMs: Long, nowMs: Long): Boolean = nowMs - receivedAtMs < FIX_TIMEOUT_MS

    /** Поезд идёт по свежему фиксу: фикс есть, он поступил только что ([fixIsFresh]) и скорость не ниже [MOVEMENT_SPEED_KMH]. */
    fun isMoving(hasFix: Boolean, speedKmh: Double?, receivedAtMs: Long, nowMs: Long): Boolean =
        hasFix && fixIsFresh(receivedAtMs, nowMs) && canAnnounce(speedKmh)

    /**
     * С этой скорости и выше пауза GPS-фиксов до 3 секунд не прерывает начатую фразу: поезд не успеет остановиться даже
     * экстренным торможением (около 5 секунд с 30 км/ч до 5 км/ч). Медленнее пауза прерывает фразу, как и стоянка.
     */
    const val FIX_GAP_KEEPS_SPEAKING_KMH = 30.0

    fun keepsSpeakingAcrossFixGap(lastSpeedKmh: Double?): Boolean =
        lastSpeedKmh != null && lastSpeedKmh.isFinite() && lastSpeedKmh >= FIX_GAP_KEEPS_SPEAKING_KMH

    /**
     * Повтор оборванной фразы ждёт уверенного движения: сразу после трогания скорость держится у порога и фраза оборвалась бы
     * снова. [movingSinceMs] - время первого фикса непрерывного движения, null - поезд не в движении.
     */
    const val REPLAY_AFTER_MOVING_MS = 2_000L

    fun readyToReplay(movingSinceMs: Long?, nowMs: Long): Boolean =
        movingSinceMs != null && nowMs - movingSinceMs >= REPLAY_AFTER_MOVING_MS

    /**
     * Порог стоянки, после которого при отправлении объявляется проба: [passenger] — 20 минут, остальные — 30. Миллисекунды.
     */
    fun dwellThresholdMs(passenger: Boolean): Long = (if (passenger) 20 else 30) * 60_000L

    /**
     * Доступные расстояния повторов для главного предупреждения [distanceM] (решение владельца): главное 500 м — повтор
     * 200 м; 1 км — 500 и/или 300 м; 1,5 км — 1 км, 0,5, 0,3; 2 км — 1,5/1/0,5 км; 3 км — 2/1,5/1 км.
     */
    fun repeatOptions(distanceM: Int): List<Int> = repeatDistances[distanceM].orEmpty()

    fun leadOptions(): List<Int> = repeatDistances.keys.toList()

    /** Меняем дистанцию, не переключая режим повтора; прежние шаги пересчитываются только в режиме расстояния. */
    fun withLeadDistance(settings: VoiceCategorySettings, distanceM: Int): VoiceCategorySettings {
        val options = repeatOptions(distanceM)
        if (options.isEmpty() || settings.distanceM == distanceM) return settings
        return settings.copy(
            distanceM = distanceM,
            repeat = when (settings.repeat) {
                is VoiceRepeat.Distance -> VoiceRepeat.Distance(listOf(options.first()))
                else -> settings.repeat
            },
        )
    }

    private val repeatDistances = linkedMapOf(
        500 to listOf(200),
        1000 to listOf(500, 300),
        1500 to listOf(1000, 500, 300),
        2000 to listOf(1500, 1000, 500),
        3000 to listOf(2000, 1500, 1000),
    )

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
     * Фраза на перегоне с местом пробы: «На этом перегоне нужна проба тормозов, после отправления с начальной станции…»
     * ([BrakeTestAnnouncements.Reason.INITIAL]), «…после сокращенного опробования…» (AFTER_DWELL) или «На этом перегоне
     * место опробования тормозов…» (MARKED, постоянное место). Километр и пикет - из места пробы (шкала режимной карты),
     * иначе по отметкам оси участка; отметок нет - фраза не строится.
     */
    fun brakeStretchPhrase(
        reason: BrakeTestAnnouncements.Reason,
        test: SectionBrakeTest,
        kmMarks: List<KmMark>,
    ): WarnPhrase? {
        val abs = KmMarks.toAbs(kmMarks, test.km) ?: return null
        val (km, pk) = TrackWarnings.split(abs)
        val railKm = test.railKm ?: km
        val railPk = test.picket ?: pk
        return when (reason) {
            BrakeTestAnnouncements.Reason.INITIAL -> WarnPhrases.brakeDeparture(railKm, railPk)
            BrakeTestAnnouncements.Reason.AFTER_DWELL -> WarnPhrases.brakeShort(railKm, railPk)
            BrakeTestAnnouncements.Reason.MARKED -> WarnPhrases.brakePlace(railKm, railPk)
        }
    }

    /** Фраза подхода к месту опробования: «Через N метров место опробования тормозов» (N из настроек, округление — на вызывающем). */
    fun brakeApproachPhrase(meters: Int): WarnPhrase = WarnPhrases.brakeApproach(meters)

    /**
     * Сводка перегона после станции для фразы «На этом перегоне постоянная скорость…»: ограничения ДУ-61, начинающиеся
     * на перегоне впереди, добавляются к скорости первого отрезка - «…на 87 километре 5 пикете ограничение скорости на
     * 60» (одно) или «…ещё будет 3 ограничения скорости, первое на 96 километре 1 пикете…» (несколько). [limits] -
     * по возрастанию расстояния ([TrackWarnings.speedRestrictionsAheadOnStretch]). Ограничений нет - обычная фраза
     * скорости; постоянная скорость неизвестна - только ограничения с «Внимание.».
     */
    fun duSummaryPhrase(
        constSpeedKmh: Int?,
        limits: List<ResolvedWarning>,
        direction: Int,
        kmMarks: List<KmMark>,
    ): WarnPhrase? {
        if (limits.isEmpty()) return null
        val first = limits.sortedBy { if (direction >= 0) it.fromKm else it.toKm }.first()
        val startAxisKm = if (direction >= 0) first.fromKm else first.toKm
        val place = KmMarks.toAbs(kmMarks, startAxisKm)?.let { TrackWarnings.split(it) }
        return WarnPhrases.duPeregon(constSpeedKmh, limits.size, place?.first, place?.second, first.warning.speedKmh)
    }
}
