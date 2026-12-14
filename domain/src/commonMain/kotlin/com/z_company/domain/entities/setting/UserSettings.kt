@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.z_company.domain.entities.setting

import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.util.generateId
import kotlin.time.Clock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val SETTINGS_KEY = "User_Settings_Key"
val timestamp = Clock.System.now().toEpochMilliseconds()
const val oneHourInMillis = 3_600_000
const val hourInMillis8 = oneHourInMillis * 8L
const val hourInMillis20 = oneHourInMillis * 20L

@Serializable
enum class CrossMonthTimezone { LOCAL, MOSCOW }

@Serializable
data class UserSettings(
    var key: String = SETTINGS_KEY,
    var minTimeRestPointOfTurnover: Long = 10_800_000L,
    val minTimeRestPointOfTurnoverSecond: Long = 14_400_000L,
    var minTimeHomeRest: Long = 57_600_000L,
    var lastEnteredDieselCoefficient: Double = 0.83,
    /** Последнее введённое смещение «явки по прибытию» (мин) — подставляется при включении режима. */
    val lastEnteredWorkStartOffsetMinutes: Int = 1,
    var nightTime: NightTime = NightTime(),
    var defaultLocoType: LocoType = LocoType.ELECTRIC,
    var defaultWorkTime: Long = 43_200_000L,
    var usingDefaultWorkTime: Boolean = false,
    var isConsiderFutureRoute: Boolean = true,
    var updateAt: Long = timestamp,
    var selectMonthOfYear: MonthOfYear = MonthOfYear(),
    val stationList: List<String> = listOf(),
    val locomotiveSeriesList: List<String> = listOf(),
    val timeZone: Long = 0L,
    var servicePhases: List<ServicePhase> = listOf(),
    val standardTimesStartWork: List<Long> = listOf(hourInMillis8, hourInMillis20),
    val subscriptionPeriod: Long = 0,
    val isDecimalTime: Boolean = false,
    val isShowBreak: Boolean = true,
    val isShowOnePersonSwitch: Boolean = true,
    val isShowLocomotive: Boolean = true,
    val isShowTrain: Boolean = true,
    val isShowPassenger: Boolean = true,
    val isShowOtherWork: Boolean = true,
    val otherWorkTypeList: List<String> = listOf(),
    val isShowPartner: Boolean = true,
    val isShowLocoHeating: Boolean = true,
    val isShowLocoAuxiliary: Boolean = true,
    val isConsiderLocoHeatingInTotal: Boolean = true,
    val isConsiderLocoAuxiliaryInTotal: Boolean = true,
    val isShowLocoStatistics: Boolean = true,
    val isShowLocoNorma: Boolean = true,
    val isShowOtherCurrent: Boolean = false,
    val country: String = "RU",
    val crossMonthTimezone: CrossMonthTimezone = CrossMonthTimezone.LOCAL,
    val useStandardTimePicker: Boolean = false,
    /**
     * Региональный код субъекта РФ (или другой страны) в формате ISO 3166-2:
     * "RU-TA" — Татарстан, "RU-BA" — Башкортостан, "RU-CR" — Крым и т.д.
     * null = используется только стандартный календарь по [country].
     */
    val region: String? = null,
    /** Синхронизируемая средняя длина пассажирского вагона для расчёта длины поезда. */
    val passengerWagonLengthMeters: Double = 24.5,
    /**
     * Постоянные локомотивы пользователя (справочник в Настройках → Серии):
     * список «серия (+ номер)»; выбранный ([PermanentLoco.selected])
     * подставляется в новые маршруты. Синхронизируется как остальные настройки.
     */
    val permanentLocos: List<PermanentLoco> = emptyList(),
) {
    /** Выбранный постоянный локомотив — он подставляется в новые маршруты. */
    val selectedPermanentLoco: PermanentLoco?
        get() = permanentLocos.firstOrNull { it.selected }
}

@Serializable
data class ServicePhase(
    val id: String = generateId(),
    val departureStation: String,
    val arrivalStation: String,
    val distance: Int,
    /** Стоимость линейного пробега по этому плечу, рублей за километр. */
    val linearMileageRate: Double = 0.0,
    /** Станции между крайними, по порядку от отправления к прибытию. */
    val intermediateStations: List<ServicePhaseStation> = emptyList(),
    /** Координаты станции отправления; null — неизвестны. */
    val departurePoint: ServicePhasePoint? = null,
    /** Координаты станции прибытия; null — неизвестны. */
    val arrivalPoint: ServicePhasePoint? = null,
    /**
     * «Измерено по карте»: строка «расстояние|подпись координат станций» (SCREEN_SPECS §6.6).
     * Чип «Измерено» показывается, если совпадает с текущими расстоянием и подписью; null — не измерено.
     */
    val measuredSignature: String? = null,
    /**
     * Ступени доплаты за тяжеловесный поезд для этого плеча. Пусто - берётся список из настроек ЗП
     * (на разных направлениях одного участка весовые нормы разные).
     */
    val surchargeHeavyTrainsList: List<SurchargeHeavyTrains> = emptyList(),
    /** Ступени доплаты за длинносоставный поезд для этого плеча. Пусто - берётся список из настроек ЗП. */
    val surchargeLongTrainsList: List<SurchargeLongTrains> = emptyList(),
) {
    /**
     * Координаты станций плеча по порядку (отправление, промежуточные с координатами, прибытие) - «подпись», по которой проверяется
     * «измерено по карте». Формат тот же, что в редакторе плеча.
     */
    fun coordinateSignature(): String {
        val points = buildList {
            add(departurePoint?.let { it.latitude to it.longitude })
            intermediateStations.filter { it.hasCoordinates }.forEach { add(it.latitude!! to it.longitude!!) }
            add(arrivalPoint?.let { it.latitude to it.longitude })
        }
        return points.joinToString(";") { p -> p?.let { "${fixed5(it.first)},${fixed5(it.second)}" } ?: "-" }
    }

    /**
     * Плечо «проверено и найдено на карте» (единое условие для всех экранов): есть координаты обеих крайних станций, есть промежуточные
     * станции и у всех есть координаты, расстояние измерено по карте именно по этим координатам.
     */
    val isMapVerified: Boolean
        get() {
            if (departurePoint == null || arrivalPoint == null) return false
            if (intermediateStations.isEmpty() || intermediateStations.any { !it.hasCoordinates }) return false
            val signature = measuredSignature ?: return false
            val i = signature.indexOf('|')
            if (i <= 0) return false
            return signature.substring(0, i).toIntOrNull() == distance && signature.substring(i + 1) == coordinateSignature()
        }

    /**
     * Станции плеча определены на карте (условие для автоматического определения на карте поезда): есть координаты обеих
     * крайних станций, у всех промежуточных станций есть координаты, и промежуточные станции найдены — либо плечо уже
     * измерено по карте, тогда станции собраны, даже если между крайними их нет. Отличается от [isMapVerified] тем, что
     * не требует совпадения расстояния с измеренным: расстояние, поправленное вручную, не повод определять плечо заново.
     */
    val isStationsDetermined: Boolean
        get() = departurePoint != null && arrivalPoint != null &&
            intermediateStations.all { it.hasCoordinates } &&
            (intermediateStations.isNotEmpty() || measuredSignature != null)

    /** Строка `measuredSignature` для расстояния [km], измеренного по текущим координатам плеча. */
    fun measuredSignatureFor(km: Int): String = "$km|${coordinateSignature()}"

    /**
     * Копия для рейса (`Train.servicePhase`): станции плеча в рейс не кладём —
     * они живут в справочнике и берутся оттуда по [id].
     */
    fun forTrain(): ServicePhase =
        copy(
            intermediateStations = emptyList(),
            departurePoint = null,
            arrivalPoint = null,
            measuredSignature = null,
            // Доплаты плеча живут в настройках и подбираются по id: в рейс (контракт маршрута) не кладём.
            surchargeHeavyTrainsList = emptyList(),
            surchargeLongTrainsList = emptyList(),
        )

    /**
     * Обратное плечо: станции в обратном порядке, км пересчитаны от нового начала
     * (`distance − km`; станции без км остаются без км).
     */
    fun reversed(): ServicePhase = ServicePhase(
        departureStation = arrivalStation,
        arrivalStation = departureStation,
        distance = distance,
        linearMileageRate = linearMileageRate,
        intermediateStations = intermediateStations.asReversed().map { st ->
            st.copy(
                id = generateId(),
                kmFromStart = st.kmFromStart?.let { km -> (distance - km).coerceAtLeast(0.0) },
            )
        },
        departurePoint = arrivalPoint,
        arrivalPoint = departurePoint,
    )
}

/**
 * Число с 5 знаками после точки, как `%.5f` в локали US на JVM (редактор плеча хранит подпись в таком виде): округление «половина вверх»
 * по десятичным цифрам кратчайшей записи числа (59.465865 -> 59.46587), а не по двоичному значению.
 */
private fun fixed5(v: Double): String {
    val text = kotlin.math.abs(v).toString()
    val dot = text.indexOf('.')
    var scaled: Long
    if (dot < 0 || text.contains('E') || text.contains('e')) {
        scaled = kotlin.math.round(kotlin.math.abs(v) * 100000.0).toLong()
    } else {
        val frac = text.substring(dot + 1)
        scaled = (text.substring(0, dot) + frac.padEnd(5, '0').substring(0, 5)).toLong()
        if (frac.length > 5 && frac[5] >= '5') scaled += 1
    }
    val sign = if (v < 0 && scaled != 0L) "-" else ""
    return sign + (scaled / 100000).toString() + "." + (scaled % 100000).toString().padStart(5, '0')
}

@Serializable
data class ServicePhasePoint(
    val latitude: Double,
    val longitude: Double,
    val osmId: Long? = null,
    /** Код ЕСР (6 цифр). */
    val esr: String? = null,
)

@Serializable
enum class ServicePhaseStationKind {
    @SerialName("station") STATION,
    /** Остановочный пункт (о.п.). */
    @SerialName("halt") HALT,
}

@Serializable
enum class ServicePhaseStationSource {
    @SerialName("manual") MANUAL,
    @SerialName("osm") OSM,
    @SerialName("map") MAP,
}

@Serializable
data class ServicePhaseStation(
    val id: String = generateId(),
    val name: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Расстояние от станции отправления плеча по пути, км. */
    val kmFromStart: Double? = null,
    val kind: ServicePhaseStationKind = ServicePhaseStationKind.STATION,
    /** Код ЕСР (6 цифр). */
    val esr: String? = null,
    val osmId: Long? = null,
    val source: ServicePhaseStationSource = ServicePhaseStationSource.MANUAL,
) {
    val hasCoordinates: Boolean get() = latitude != null && longitude != null
}

@Serializable
data class NightTime(
    val startNightHour: Int = 22,
    val startNightMinute: Int = 0,
    val endNightHour: Int = 6,
    val endNightMinute: Int = 0
) {
    override fun toString(): String {
        val startNightHourText = if (this.startNightHour.toString().length == 1) {
            "0${this.startNightHour}"
        } else {
            "${this.startNightHour}"
        }
        val startNightMinuteText = if (this.startNightMinute.toString().length == 1) {
            "0${this.startNightMinute}"
        } else {
            "${this.startNightMinute}"
        }

        val endNightHourText = if (this.endNightHour.toString().length == 1) {
            "0${this.endNightHour}"
        } else {
            "${this.endNightHour}"
        }
        val endNightMinuteText = if (this.endNightMinute.toString().length == 1) {
            "0${this.endNightMinute}"
        } else {
            "${this.endNightMinute}"
        }


        return "$startNightHourText:$startNightMinuteText " +
                "- $endNightHourText:$endNightMinuteText"
    }
}
