package com.z_company.route.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.core.ResultState
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.upsertServicePhase
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.use_cases.StationDirectoryUseCase
import com.z_company.route.component.servicephase.TrainMapPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Плечи карты без поезда (плитка «Карта» с Главного, когда в текущем маршруте нет поезда): список плеч из настроек,
 * сохранение — то же, что в «Поезде». Выбранное плечо относится только к карте (приписать его не к чему): в данных
 * поезда и маршрута ничего не меняется, а сам выбор запоминается на устройстве (`TrainMapPrefs.bareLegId`) — карта
 * снова открывается с этим плечом, пока не выберут другое.
 */
class TrainMapLegViewModel : ViewModel(), KoinComponent {
    private val settingsUseCase: SettingsUseCase by inject()
    private val sharedPreferenceStorage: SharedPreferencesRepositories by inject()
    private val stationDirectory: StationDirectoryUseCase by inject()
    private val appContext: android.content.Context by inject()

    private val _phases = MutableStateFlow<List<ServicePhase>>(emptyList())
    /** Плечи из настроек с координатами станций из справочника (единый источник), как в «Поезде». */
    val phases: StateFlow<List<ServicePhase>> = _phases.asStateFlow()

    private val _country = MutableStateFlow("RU")
    val country: StateFlow<String> = _country.asStateFlow()

    private val _stationNames = MutableStateFlow<List<String>>(emptyList())

    /** Названия станций справочника и списка станций — подсказки в полях редактора плеча (как в «Поезде»). */
    val stationNames: StateFlow<List<String>> = _stationNames.asStateFlow()

    /** Плечи загружены хотя бы раз: до этого неизвестно, выбрано ли запомненное плечо — блок «Плечо не выбрано» не показываем. */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val selectedId = MutableStateFlow(TrainMapPrefs.bareLegId(appContext).value)

    /** Выбранное плечо (полное); null — плечо не выбрано или его больше нет среди плеч. */
    val selected: StateFlow<ServicePhase?> = combine(_phases, selectedId) { list, id -> list.legById(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // Правки плеч и справочника станций — read-modify-write одних настроек: по очереди.
    private val settingsMutex = Mutex()

    init {
        viewModelScope.launch {
            settingsUseCase.getFlowCurrentSettingsState().collect { state ->
                val settings = (state as? ResultState.Success)?.data ?: return@collect
                _country.value = settings.country
                // Координаты станций плеч — из справочника станций (единый источник), как в форме поезда.
                val (phases, names) = withContext(Dispatchers.Default) {
                    val directory = runCatching { stationDirectory.stations() }.getOrDefault(emptyList())
                    runCatching { stationDirectory.resolve(settings.servicePhases) }.getOrDefault(settings.servicePhases) to
                        (directory.map { it.name.trim() } + settings.stationList.map { it.trim() }).filter { it.isNotEmpty() }.distinct().sorted()
                }
                _phases.value = phases
                _stationNames.value = names
                _loaded.value = true
            }
        }
    }

    /** Выбрать плечо для карты (запоминается между открытиями); null — снять выбор. */
    fun select(phase: ServicePhase?) {
        selectedId.value = phase?.id
        TrainMapPrefs.setBareLegId(appContext, phase?.id)
    }

    /** Сохранить плечо из редактора: новое добавляется, существующее обновляется; [createReverse] — создать и обратное. */
    fun save(phase: ServicePhase, createReverse: Boolean) {
        viewModelScope.launch {
            settingsMutex.withLock {
                val settings = settingsUseCase.getUserSettingFlow().first()
                var phases = settings.servicePhases.upsertServicePhase(phase)
                if (createReverse) phases = phases.upsertServicePhase(phase.reversed())
                settingsUseCase.saveLocalEdit(settings.copy(servicePhases = phases)).first { it !is ResultState.Loading }
            }
            sharedPreferenceStorage.setSettingsSyncPending(true)
        }
    }

    /** Новые названия станций (из определения плеча) — в справочник станций. */
    fun addStationNames(names: List<String>) {
        viewModelScope.launch {
            settingsMutex.withLock {
                val settings = settingsUseCase.getUserSettingFlow().first()
                val existing = settings.stationList.map { it.trim().lowercase() }.toSet()
                val fresh = names.map(String::trim).filter { it.isNotBlank() && it.lowercase() !in existing }.distinct()
                if (fresh.isEmpty()) return@withLock
                settingsUseCase.saveLocalEdit(settings.copy(stationList = fresh + settings.stationList))
                    .first { it !is ResultState.Loading }
                sharedPreferenceStorage.setSettingsSyncPending(true)
            }
        }
    }

    fun removeStationName(value: String) {
        _stationNames.value = _stationNames.value.filterNot { it.equals(value.trim(), ignoreCase = true) }
        viewModelScope.launch { settingsUseCase.removeStation(value) }
    }
}

/** Плечо по запомненному id среди загруженных плеч; id нет или такого плеча больше нет (удалено, другой аккаунт) — null. */
internal fun List<ServicePhase>.legById(id: String?): ServicePhase? = firstOrNull { it.id == id }
