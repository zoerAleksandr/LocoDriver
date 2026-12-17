package com.z_company.route.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.core.ResultState
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.upsertServicePhase
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.track.LegFit
import com.z_company.domain.track.LegSection
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.use_cases.StationDirectoryUseCase
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.route.component.servicephase.BareMapRestore
import com.z_company.route.component.servicephase.LegSectionResolver
import com.z_company.route.component.servicephase.TrainMapPrefs
import com.z_company.route.component.servicephase.bareMapRestore
import com.z_company.route.component.servicephase.legForSection
import com.z_company.route.component.servicephase.sectionsNearby
import com.z_company.route.component.servicephase.trainLeg
import com.z_company.route.util.DeviceLocation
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
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Плечи карты без поезда (плитка «Карта» с Главного, когда в текущем маршруте нет поезда): список плеч из настроек,
 * сохранение — то же, что в «Поезде». Выбранное плечо относится только к карте (приписать его не к чему): в данных
 * поезда и маршрута ничего не меняется, а сам выбор запоминается на устройстве (`TrainMapPrefs.bareLegId`) — карта
 * снова открывается с этим плечом, пока не выберут другое.
 *
 * По памяти карта открывается с плечом, только пока поезд в его пределах ([restore]); иначе — с участком, выбранным на
 * перегоне раньше ([openSection]), тоже только в пределах; иначе без плеча, и карта предлагает выбрать (SCREEN_SPECS §6.9,
 * «Выбор участка на карте»).
 */
class TrainMapLegViewModel : ViewModel(), KoinComponent {
    private val settingsUseCase: SettingsUseCase by inject()
    private val sharedPreferenceStorage: SharedPreferencesRepositories by inject()
    private val stationDirectory: StationDirectoryUseCase by inject()
    private val appContext: android.content.Context by inject()
    private val repo: SectionProfileRepository by inject()
    private val legSections: LegSectionResolver by inject()

    private val _phases = MutableStateFlow<List<ServicePhase>>(emptyList())
    /** Плечи из настроек с координатами станций из справочника (единый источник), как в «Поезде». */
    val phases: StateFlow<List<ServicePhase>> = _phases.asStateFlow()

    private val _country = MutableStateFlow("RU")
    val country: StateFlow<String> = _country.asStateFlow()

    private val _stationNames = MutableStateFlow<List<String>>(emptyList())

    /** Названия станций справочника и списка станций — подсказки в полях редактора плеча (как в «Поезде»). */
    val stationNames: StateFlow<List<String>> = _stationNames.asStateFlow()

    /** Плечи загружены и решено, что открыть по памяти: до этого неизвестно, выбрано ли плечо — блок «Плечо не выбрано» не показываем. */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** Плечо, которое показывает карта; ставится по памяти ([restore]) или выбором — до решения null. */
    private val selectedId = MutableStateFlow<String?>(null)

    /** Выбранное плечо (полное); null — плечо не выбрано или его больше нет среди плеч. */
    val selected: StateFlow<ServicePhase?> = combine(_phases, selectedId) { list, id -> list.legById(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Участок, выбранный на перегоне, где таких несколько, — с плечом или без: карта показывает его, пока поезд в его
     * пределах, а с плечом — вместо правила о самом свежем участке плеча. null — выбрано только плечо (участок определяет оно).
     */
    private val _openSection = MutableStateFlow<String?>(null)
    val openSection: StateFlow<String?> = _openSection.asStateFlow()

    // Правки плеч и справочника станций — read-modify-write одних настроек: по очереди.
    private val settingsMutex = Mutex()

    /** Решение по памяти принимается один раз — когда плечи загрузились впервые. */
    private var restored = false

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
                restore()
            }
        }
    }

    /**
     * Что открыть по памяти: запомненное плечо — только если поезд в его пределах ([LegSection.contains]); иначе участок,
     * выбранный раньше, — тоже только в пределах; иначе ничего, и карта предлагает выбрать ([bareMapRestore]).
     * Решение — по свежему положению: по прошлой точке «в пределах» вышло бы неверно.
     */
    private suspend fun restore() {
        if (restored) return
        restored = true
        val leg = _phases.value.legById(TrainMapPrefs.bareLegId(appContext).value)
        val sectionId = TrainMapPrefs.chosenSectionId(appContext).value
        val fix = withTimeoutOrNull(RESTORE_FIX_WAIT_MS) { DeviceLocation.freshFix(appContext) }
        val legSection = leg?.let { l -> runCatching { legSections.section(trainLeg(l)) }.getOrNull() }
        val section = sectionId?.let { id -> runCatching { repo.section(id, refresh = false) }.getOrNull() }
        val lat = fix?.latitude
        val lon = fix?.longitude
        val decision = withContext(Dispatchers.Default) {
            val legWithin = if (leg != null && legSection != null && lat != null && lon != null) {
                LegSection.contains(legSection, trainLeg(leg), lat, lon)
            } else null
            val sectionWithin = if (section != null && lat != null && lon != null) LegSection.contains(section, lat, lon) else null
            // Участок, выбранный раньше, держит это плечо, только если плечо по нему идёт (обе крайние станции — на его оси).
            val legSectionId = sectionId?.takeIf {
                section != null && leg != null && LegSection.fit(section, trainLeg(leg)).ends != LegFit.EndFit.NONE
            }
            // Рядом ли участки вообще (по габаритам справочника): рядом ничего — выбранный вручную участок
            // держится и вне его пределов («дома» карту открыли посмотреть выбранный участок).
            val nearby = sectionsNearby(
                runCatching { repo.summaries(refresh = false) }.getOrDefault(emptyList()), lat, lon,
            )
            bareMapRestore(leg, legWithin, legSectionId, sectionId, sectionWithin, section?.let { legForSection(it, _phases.value) }, nearby)
        }
        when (decision) {
            is BareMapRestore.Leg -> { selectedId.value = decision.phase.id; _openSection.value = decision.sectionId }
            is BareMapRestore.Section -> { selectedId.value = decision.leg?.id; _openSection.value = decision.sectionId }
            // Поезд вне запомненного плеча и участка: карта предложит выбрать на том перегоне, где он теперь.
            BareMapRestore.Nothing -> Unit
        }
        _loaded.value = true
    }

    /** Выбрать плечо для карты (запоминается между открытиями); null — снять выбор. Любой выбор сбрасывает «По факту». */
    fun select(phase: ServicePhase?) {
        selectedId.value = phase?.id
        TrainMapPrefs.setBareLegId(appContext, phase?.id)
        _openSection.value = null
        TrainMapPrefs.setSectionFactPreferred(appContext, false)
    }

    /**
     * Показать выбранный на перегоне участок: с плечом — выбирается это плечо, без плеча — выбор снимается. Выбор
     * запоминается: карта снова откроется с этим участком, пока поезд в его пределах.
     */
    fun showSection(sectionId: String, leg: ServicePhase?) {
        TrainMapPrefs.setChosenSectionId(appContext, sectionId)
        _openSection.value = sectionId
        selectedId.value = leg?.id
        TrainMapPrefs.setBareLegId(appContext, leg?.id)
    }

    /**
     * «По факту» выбрано владельцем (17.12.2026, кнопка в шторке выбора): выбор участка снят, блок «Выберите участок»
     * и автопоказ шторки подавлены — участок подбирается по положению молча, пока не выберут другой. Любой выбор
     * участка/плеча сбрасывает.
     */
    fun useFact() {
        TrainMapPrefs.setChosenSectionId(appContext, null)
        TrainMapPrefs.setBareLegId(appContext, null)
        TrainMapPrefs.setSectionFactPreferred(appContext, true)
        selectedId.value = null
        _openSection.value = null
    }

    /** Активно ли «По факту» (кнопкой в шторке); сбрасывается любым выбором участка/плеча. */
    val factPreferred: StateFlow<Boolean> = TrainMapPrefs.sectionFactPreferred(appContext)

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

    private companion object {
        /** Сколько ждать свежего положения, чтобы решить, в пределах ли запомненные плечо и участок. */
        const val RESTORE_FIX_WAIT_MS = 5_000L
    }
}

/** Плечо по запомненному id среди загруженных плеч; id нет или такого плеча больше нет (удалено, другой аккаунт) — null. */
internal fun List<ServicePhase>.legById(id: String?): ServicePhase? = firstOrNull { it.id == id }
