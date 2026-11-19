package com.z_company.route.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.domain.brake.BrakeHolding
import com.z_company.domain.brake.BrakePrefill
import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.brake.storage.BrakeCertificateUseCase
import com.z_company.domain.brake.HoldingInput
import com.z_company.domain.brake.HoldingRadioData
import com.z_company.domain.brake.HoldingLoad
import com.z_company.domain.util.toFiniteDoubleOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Состояние инструмента «Закрепление поезда» (SCREEN_SPECS §27). Поля - текст, как ввёл пользователь. */
data class BrakeHoldingUiState(
    val weightText: String = "",
    val locoWeightText: String = "",
    val axlesText: String = "",
    val slopeText: String = "",
    val shoesText: String = "",
    /** Груженый/порожний, выбранный вручную; null - определяется по нагрузке на ось. */
    val loadManual: HoldingLoad? = null,
    val locoSeries: String = "",
    /** Поезд подставлен из раздела «Поезд» (для подписи). */
    val fromTrain: Boolean = false,
    val routeId: String? = null,
    val trainId: String? = null,
    val fillPick: FillPick? = null,
    val fillDialog: String? = null,
    val filling: Boolean = false,
    /** Момент остановки (мс, «Остановились» на вкладке «Порядок действий»); null - таймер не запущен. Хранится в SharedPreferences. */
    val stopStartMs: Long? = null,
    /** Срок запроса вспомогательного локомотива: 5 мин только для МВПС на участке из установленного перечня, иначе 10 мин. */
    val helpLocoDeadlineMin: Int = 10,
    /** Номера отмеченных шагов порядка действий. */
    val doneSteps: Set<Int> = emptySet(),
    /** Поля радиосообщений (вкладка «Порядок действий»). */
    val radio: HoldingRadioData = HoldingRadioData(),
)

/** Груженый/порожний по нагрузке на ось (вес без локомотива / оси); null - вычислить нельзя. */
fun BrakeHoldingUiState.autoLoad(): HoldingLoad? = BrakeHolding.loadByAxleLoad(weightText.toFiniteDoubleOrNull(), axlesText.trim().toIntOrNull())

/** Ручной выбор, иначе автоопределение; null - ещё не определено (пользователь выберет сам). */
fun BrakeHoldingUiState.load(): HoldingLoad? = loadManual ?: autoLoad()

fun BrakeHoldingUiState.toInput(): HoldingInput? {
    val weight = weightText.toFiniteDoubleOrNull()?.takeIf { it > 0.0 } ?: return null
    val slope = slopeText.toFiniteDoubleOrNull()?.takeIf { it >= 0.0 } ?: return null
    val load = load() ?: return null
    return HoldingInput(
        trainWeight = weight,
        locoWeight = locoWeightText.toFiniteDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0,
        load = load,
        slopePermille = slope,
        shoesAvailable = shoesText.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0,
        trainAxles = axlesText.trim().toIntOrNull()?.takeIf { it > 0 },
    )
}

class BrakeHoldingViewModel(application: Application) : AndroidViewModel(application), KoinComponent {
    private val routeUseCase: com.z_company.domain.use_cases.RouteUseCase by inject()
    private val settingsUseCase: com.z_company.domain.use_cases.SettingsUseCase by inject()
    private val certificateUseCase: BrakeCertificateUseCase by inject()
    private val locoSeriesRepository: com.z_company.domain.repositories.LocomotiveSeriesRepository by inject()
    private val prefs = application.getSharedPreferences("brake_holding_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        BrakeHoldingUiState(
            stopStartMs = prefs.getLong(KEY_STOP, 0L).takeIf { it > 0L },
            helpLocoDeadlineMin = prefs.getInt(KEY_HELP_DEADLINE, 10).takeIf { it == 5 } ?: 10,
            doneSteps = prefs.getStringSet(KEY_DONE, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet(),
            // место остановки (километр/пикет по GPS) хранится вместе с остановкой; остальное в сообщениях - из поезда и локомотива
            radio = HoldingRadioData(
                km = prefs.getString(KEY_KM, "").orEmpty(),
                picket = prefs.getString(KEY_PICKET, "").orEmpty(),
                stretch = prefs.getString(KEY_STRETCH, "").orEmpty(),
                // поезд и локомотив запомнены только на время идущей остановки (иначе подставляются из «Поезда»)
                trainNumber = if (prefs.getLong(KEY_STOP, 0L) > 0L) prefs.getString(KEY_TRAIN, "").orEmpty() else "",
                locoSeries = if (prefs.getLong(KEY_STOP, 0L) > 0L) prefs.getString(KEY_SERIES, "").orEmpty() else "",
                locoNumber = if (prefs.getLong(KEY_STOP, 0L) > 0L) prefs.getString(KEY_NUMBER, "").orEmpty() else "",
            ),
        ),
    )
    val state: StateFlow<BrakeHoldingUiState> = _state.asStateFlow()
    private var prefilled = false
    private var pendingRoute: com.z_company.domain.entities.route.Route? = null

    /** Кеш справочника серий: вес локомотива пользователя приоритетнее каталога; грузится вне главного потока. */
    @Volatile
    private var seriesCache: List<com.z_company.domain.entities.norma_time.LocomotiveSeries> = emptyList()
    private var seriesLoadJob: kotlinx.coroutines.Job? = null

    /** Вес локомотива серии, т: запись справочника пользователя, иначе каталог (как в справке ВУ-45). */
    private fun locoWeightText(series: String?): String? {
        val name = series?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val user = seriesCache.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
        val weight = LocoSeriesDefaults.passportFor(name, user).weightT ?: return null
        return fmt(weight)
    }

    /** Грузит справочник серий один раз; после загрузки дозаполняет вес локомотива, если поле ещё пустое. */
    private fun startSeriesLoad(): kotlinx.coroutines.Job {
        seriesLoadJob?.let { return it }
        val job = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            seriesCache = runCatching { locoSeriesRepository.getAll() }.getOrDefault(emptyList())
            _state.update { st ->
                if (st.locoWeightText.isNotBlank()) st
                else st.copy(locoWeightText = locoWeightText(st.locoSeries) ?: st.locoWeightText)
            }
        }
        seriesLoadJob = job
        return job
    }

    /** Подстановка данных поезда (один раз за открытие экрана): вес, оси, локомотив (вес - справочник пользователя, иначе каталог). */
    fun prefill(p: BrakePrefill?) {
        if (prefilled) return
        prefilled = true
        val s = p?.sanitized() ?: return
        startSeriesLoad()
        _state.update {
            it.copy(
                weightText = s.weight ?: it.weightText,
                axlesText = s.axles ?: it.axlesText,
                locoSeries = s.locoSeries.orEmpty(),
                locoWeightText = locoWeightText(s.locoSeries) ?: it.locoWeightText,
                fromTrain = s.weight != null || s.axles != null,
                routeId = s.routeId,
                trainId = s.trainId,
                // реквизиты радиосообщений: из поезда и локомотива маршрута (при запущенной остановке не затираем)
                radio = if (it.stopStartMs != null) it.radio else it.radio.copy(
                    trainNumber = s.trainNumber ?: it.radio.trainNumber,
                    locoSeries = s.locoSeries ?: it.radio.locoSeries,
                    locoNumber = s.locoNumber ?: it.radio.locoNumber,
                ),
            )
        }
    }

    fun setWeight(v: String) = _state.update { it.copy(weightText = v) }
    fun setLocoWeight(v: String) = _state.update { it.copy(locoWeightText = v) }
    fun setAxles(v: String) = _state.update { it.copy(axlesText = v) }
    fun setSlope(v: String) = _state.update { it.copy(slopeText = v) }
    fun setShoes(v: String) = _state.update { it.copy(shoesText = v) }
    fun setLoad(v: HoldingLoad?) = _state.update { it.copy(loadManual = v) }

    /** Заполняет расчёт актуальными данными текущего маршрута. */
    fun onFillClicked() {
        viewModelScope.launch {
            _state.update { it.copy(filling = true, fillDialog = null, fillPick = null) }
            val route = _state.value.routeId?.let { id ->
                routeUseCase.getListRoutesAsFlow().first().firstOrNull { it.basicData.id == id }
            } ?: runCatching {
                val routes = routeUseCase.getListRoutesAsFlow().first()
                val settings = settingsUseCase.getUserSettingFlow().first()
                with(com.z_company.domain.entities.route.UtilsForEntities) { routes.findCurrentRoute(System.currentTimeMillis(), settings) }
            }.getOrNull()
            if (route == null) {
                _state.update { it.copy(filling = false, fillDialog = "Нет текущего маршрута") }
                return@launch
            }
            when {
                route.trains.isEmpty() -> _state.update { it.copy(filling = false, fillDialog = "В текущем маршруте нет поезда") }
                route.trains.size > 1 && _state.value.routeId == null -> {
                    pendingRoute = route
                    _state.update { it.copy(filling = false, fillPick = FillPick(FillPick.Kind.TRAIN, trains = route.trains)) }
                }
                else -> fillFrom(route, route.trains.firstOrNull { it.trainId == _state.value.trainId } ?: route.trains.first())
            }
        }
    }

    fun pickTrain(train: com.z_company.domain.entities.route.Train) {
        val route = pendingRoute ?: return
        _state.update { it.copy(fillPick = null, filling = true) }
        viewModelScope.launch { fillFrom(route, train) }
    }

    fun dismissFillPick() { pendingRoute = null; _state.update { it.copy(fillPick = null, filling = false) } }
    fun dismissFillDialog() = _state.update { it.copy(fillDialog = null) }

    private fun fillFrom(route: com.z_company.domain.entities.route.Route, train: com.z_company.domain.entities.route.Train) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val loco = route.locomotives.lastOrNull()
            val cert = certificateUseCase.loadForTrain(train.trainId)
            val slope = cert?.slope?.let { it.slopeText.filter { c -> c.isDigit() }.toIntOrNull()?.toString() }
            // Вес локомотива: справочник пользователя, иначе каталог; ждём загрузку справочника -
            // иначе подставится каталоговое значение и справочное не заменит его.
            startSeriesLoad().join()
            val locoWeight = locoWeightText(loco?.series)
            _state.update {
                it.copy(
                    weightText = train.weight?.takeIf { v -> v.toDoubleOrNull()?.let { n -> n > 0 } == true } ?: it.weightText,
                    axlesText = train.axle?.takeIf { v -> v.toIntOrNull()?.let { n -> n > 0 } == true } ?: it.axlesText,
                    locoSeries = loco?.series.orEmpty().ifBlank { it.locoSeries },
                    locoWeightText = locoWeight ?: it.locoWeightText,
                    slopeText = slope ?: it.slopeText,
                    routeId = route.basicData.id,
                    trainId = train.trainId,
                    fromTrain = true,
                    radio = if (it.stopStartMs != null) it.radio else it.radio.copy(
                        trainNumber = train.number ?: it.radio.trainNumber,
                        locoSeries = loco?.series ?: it.radio.locoSeries,
                        locoNumber = loco?.number ?: it.radio.locoNumber,
                    ),
                    filling = false,
                )
            }
            pendingRoute = null
        }
    }

    /** «Остановились»: запуск таймера от текущего момента (повторное нажатие не перезапускает). */
    fun startStop(nowMs: Long = System.currentTimeMillis()) {
        if (_state.value.stopStartMs != null) return
        _state.update { it.copy(stopStartMs = nowMs) }
        prefs.edit().putLong(KEY_STOP, nowMs)
            .putString(KEY_TRAIN, _state.value.radio.trainNumber).putString(KEY_SERIES, _state.value.radio.locoSeries).putString(KEY_NUMBER, _state.value.radio.locoNumber)
            .apply()
    }

    fun setHelpLocoDeadline(minutes: Int) {
        val value = if (minutes == 5) 5 else 10
        _state.update { it.copy(helpLocoDeadlineMin = value) }
        prefs.edit().putInt(KEY_HELP_DEADLINE, value).apply()
    }

    /** Сброс остановки: таймер, отметки шагов и место остановки. */
    fun resetStop() {
        _state.update { it.copy(stopStartMs = null, helpLocoDeadlineMin = 10, doneSteps = emptySet(), radio = it.radio.copy(km = "", picket = "", stretch = "")) }
        prefs.edit().remove(KEY_STOP).remove(KEY_DONE).remove(KEY_KM).remove(KEY_PICKET).remove(KEY_STRETCH).remove(KEY_HELP_DEADLINE).apply()
    }

    fun toggleStep(i: Int) {
        val next = _state.value.doneSteps.let { if (i in it) it - i else it + i }
        _state.update { it.copy(doneSteps = next) }
        prefs.edit().putStringSet(KEY_DONE, next.map(Int::toString).toSet()).apply()
    }

    /** Место остановки по GPS: километр и пикет для радиосообщений. */
    fun setPlace(km: String, picket: String, stretch: String?) {
        val name = stretch.orEmpty()
        _state.update { it.copy(radio = it.radio.copy(km = km, picket = picket, stretch = name)) }
        prefs.edit().putString(KEY_KM, km).putString(KEY_PICKET, picket).putString(KEY_STRETCH, name).apply()
    }

    private companion object {
        const val KEY_STOP = "stop_start_ms"; const val KEY_DONE = "done_steps"; const val KEY_HELP_DEADLINE = "help_loco_deadline_min"
        const val KEY_KM = "r_km"; const val KEY_PICKET = "r_picket"; const val KEY_STRETCH = "r_stretch"
        const val KEY_TRAIN = "r_train"; const val KEY_SERIES = "r_series"; const val KEY_NUMBER = "r_number"
    }

    private fun fmt(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString().replace('.', ',')
}
