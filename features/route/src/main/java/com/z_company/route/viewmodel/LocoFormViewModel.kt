package com.z_company.route.viewmodel

import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.core.ResultState
import com.z_company.core.util.DateAndTimeConverter
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.domain.entities.setting.selectLoco
import com.z_company.domain.entities.setting.updateSelected
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.entities.norma_time.SectionNumberingType
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.route.SectionDiesel
import com.z_company.domain.entities.route.SectionElectric
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.use_cases.LocomotiveUseCase
import com.z_company.domain.use_cases.PermanentLocoUseCase
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.util.CalculationEnergy
import com.z_company.domain.util.addAllOrSkip
import com.z_company.domain.util.addOrReplace
import com.z_company.domain.util.sanitizeNumericInput
import com.z_company.domain.util.str
import com.z_company.route.Const.NULLABLE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.String
import kotlin.properties.Delegates

class LocoFormViewModel(
    private val locoId: String?,
    private val basicId: String
) : ViewModel(), KoinComponent {
    private val locomotiveUseCase: LocomotiveUseCase by inject()
    private val settingsUseCase: SettingsUseCase by inject()
    private val sharedPreferenceStorage: SharedPreferencesRepositories by inject()
    private val routeUseCase: RouteUseCase by inject()
    private val locomotiveSeriesRepository: LocomotiveSeriesRepository by inject()

    private val _uiState = MutableStateFlow(LocoFormUiState())
    val uiState = _uiState.asStateFlow()

    private val _routeStartWork = MutableStateFlow<Long?>(null)
    val routeStartWork = _routeStartWork.asStateFlow()

    private val _routeEndWork = MutableStateFlow<Long?>(null)
    val routeEndWork = _routeEndWork.asStateFlow()

    private var loadLocoJob: Job? = null
    private var saveLocoJob: Job? = null
    private var saveCoefficientJob: Job? = null
    private var autoSaveJob: Job? = null

    var timeZoneText: String = "GMT+3"

    private val _seriesList = MutableStateFlow(mutableStateListOf<String>())
    val seriesList = _seriesList.asStateFlow()

    private var mutableSeriesList = mutableStateListOf<String>()
        .also {
            it.addAll(seriesList.value)
        }

    var dropDownSeriesList: SnapshotStateList<String>
        get() {
            return mutableSeriesList
        }
        set(value) {
            mutableSeriesList = value
        }

    private var isNewLoco by Delegates.notNull<Boolean>()
    private var savedHeatingExpanded = false
    private var savedAuxiliaryExpanded = false

    private val _currentLoco = MutableStateFlow<Locomotive?>(null)
    val currentLoco = _currentLoco.asStateFlow()

    private val _electricSectionListState =
        MutableStateFlow<SnapshotStateList<ElectricSectionFormState>>(mutableStateListOf())
    val electricSectionListState = _electricSectionListState.asStateFlow()

    private val _dieselSectionListState =
        MutableStateFlow<SnapshotStateList<DieselSectionFormState>>(mutableStateListOf())
    val dieselSectionListState = _dieselSectionListState.asStateFlow()

    private val _settings = MutableStateFlow<UserSettings?>(null)
    val settings = _settings.asStateFlow()

    private val _sectionNumberingType = MutableStateFlow(SectionNumberingType.NUMERIC)
    val sectionNumberingType = _sectionNumberingType.asStateFlow()
    private var shouldSaveSectionNumberingForSeries = false

    init {
        _sectionNumberingType.value = sharedPreferenceStorage.getDefaultLocoSectionNumberingType()
        // Справочник серий — источник для автодополнения. Раньше в выпадающем
        // списке были только legacy-имена из UserSettings, поэтому серии,
        // пришедшие из синхронизации (например тепловоз), не показывались.
        viewModelScope.launch {
            locomotiveSeriesRepository.getAllFlow().collect { records ->
                val names = records.map { it.name.trim() }.filter { it.isNotBlank() }
                val known = seriesList.value.map { it.trim().lowercase() }.toSet()
                val missing = names.filter { it.lowercase() !in known }.distinct()
                if (missing.isNotEmpty()) {
                    _seriesList.update { list -> list.addAllOrSkip(missing); list }
                    settingsUseCase.setLocomotiveSeriesList(missing)
                }
                val expected = seriesList.value
                if (expected.any { candidate ->
                        mutableSeriesList.none { it.equals(candidate, ignoreCase = true) }
                    }
                ) {
                    // Пересобираем SnapshotStateList целиком: некоторые старые
                    // экраны держат ссылку на него и не реагировали на addAll.
                    mutableSeriesList.clear()
                    mutableSeriesList.addAll(expected)
                }
            }
        }
        viewModelScope.launch {
            val isKiloMode = sharedPreferenceStorage.isInputDieselInKilo()
            val savedTime = sharedPreferenceStorage.isLocoSectionTimeExpanded()
            savedHeatingExpanded = sharedPreferenceStorage.isLocoSectionHeatingExpanded()
            savedAuxiliaryExpanded = sharedPreferenceStorage.isLocoSectionAuxiliaryExpanded()
            val savedStatistics = sharedPreferenceStorage.isLocoSectionStatisticsExpanded()
            val savedNorma = sharedPreferenceStorage.isLocoSectionNormaExpanded()

            this.launch {
                val dbSett = settingsUseCase.getUserSettingFlow().first()
                val sett = dbSett.copy(
                    isShowLocoHeating = sharedPreferenceStorage.isShowLocoHeating(),
                    isShowLocoAuxiliary = sharedPreferenceStorage.isShowLocoAuxiliary(),
                    isShowLocoStatistics = sharedPreferenceStorage.isShowLocoStatistics(),
                    isShowLocoNorma = sharedPreferenceStorage.isShowLocoNorma(),
                    isShowOtherCurrent = sharedPreferenceStorage.isShowOtherCurrent()
                )
                _settings.value = sett
                _uiState.update {
                    it.copy(
                        dateAndTimeConverter = DateAndTimeConverter(sett),
                        isKiloMode = isKiloMode,
                        isShowTime = savedTime,
                        isShowHeatingCounter = savedHeatingExpanded,
                        isShowAuxiliaryCounter = savedAuxiliaryExpanded,
                        isShowResults = savedStatistics,
                        isShowNorma = savedNorma
                    )
                }
                _seriesList.update { list ->
                    list.addAllOrSkip(sett.locomotiveSeriesList)
                    list
                }
                mutableSeriesList.addAllOrSkip(sett.locomotiveSeriesList)
                timeZoneText = "GMT+${sett.timeZone}"
            }.join()
            // Load route start/end work times for the time sheet
            this.launch {
                try {
                    val result = routeUseCase.routeDetails(basicId)
                        .first { it is ResultState.Success || it is ResultState.Error }
                    if (result is ResultState.Success) {
                        _routeStartWork.value = result.data?.basicData?.timeStartWork
                        _routeEndWork.value = result.data?.basicData?.timeEndWork
                    }
                } catch (e: Exception) {
                    // Non-critical — time sheet will just show null for явка
                }
            }
            if (locoId == NULLABLE_ID) {
                isNewLoco = true
                val settings = _settings.value
                // Постоянный локомотив: если он задан и в маршруте ещё нет
                // локомотивов — предзаполняем серию/номер/вид тяги и секции
                // по справочнику (как при выборе серии вручную).
                val permanentSelected = settings?.selectedPermanentLoco
                val permanentSeries = permanentSelected?.series?.trim().orEmpty()
                val prefillPermanent = permanentSeries.isNotEmpty() &&
                        locomotiveUseCase.getLocomotiveList(basicId).isEmpty()
                val permanentReference = if (prefillPermanent) {
                    locomotiveSeriesRepository.getAll()
                        .find { it.name.equals(permanentSeries, ignoreCase = true) }
                } else null
                val prefillType = permanentReference?.type
                    ?: settings?.defaultLocoType
                    ?: LocoType.ELECTRIC
                _currentLoco.value = Locomotive(
                    basicId = basicId,
                    series = if (prefillPermanent) permanentSeries else null,
                    number = permanentSelected?.number?.trim()
                        ?.takeIf { prefillPermanent && it.isNotEmpty() },
                    type = prefillType
                )
                if (prefillPermanent) {
                    permanentReference?.sectionNumberingType?.let {
                        _sectionNumberingType.value = it
                    }
                }
                _electricSectionListState.update { list ->
                    list.add(
                        ElectricSectionFormState(
                            sectionId = SectionElectric().sectionId
                        )
                    )
                    list
                }
                val coefficient = settings?.lastEnteredDieselCoefficient
                val refuelCoefficient = sharedPreferenceStorage.getLastRefuelCoefficient()

                _dieselSectionListState.update { list ->
                    list.add(
                        DieselSectionFormState(
                            sectionId = SectionDiesel().sectionId,
                            coefficient = DieselSectionFieldState(
                                coefficient?.str() ?: "",
                                DieselSectionType.COEFFICIENT
                            ),
                            refuelCoefficient = DieselSectionFieldState(
                                refuelCoefficient,
                                DieselSectionType.REFUEL_COEFFICIENT
                            )
                        )
                    )
                    list
                }
                if (prefillPermanent) {
                    // Секции основной тяги — по числу из справочника (или правилу
                    // первой цифры серии), хвостовая секция второй тяги остаётся.
                    val count = (permanentReference?.sectionCount
                        ?: LocoSeriesDefaults.sectionCountFor(permanentSeries))
                        .coerceIn(1, 9)
                    when (prefillType) {
                        LocoType.DIESEL -> fitDieselSections(count)
                        LocoType.ELECTRIC -> fitElectricSections(count)
                    }
                }
                _uiState.update {
                    it.copy(isPermanentLoco = prefillPermanent)
                }
            } else {
                isNewLoco = false
                loadLoco(locoId!!)
            }
        }
    }

    fun toggleIsKiloMode() {
        val isKiloMode = !_uiState.value.isKiloMode
        _uiState.update { it.copy(isKiloMode = isKiloMode) }
        sharedPreferenceStorage.toggleInputDieselInKilo(isKiloMode)
    }

    private fun loadLoco(locoId: String) {
        loadLocoJob?.cancel()
        loadLocoJob = viewModelScope.launch {
            val result = locomotiveUseCase.getLocoById(locoId)
                .first { it is ResultState.Success || it is ResultState.Error }
            if (result is ResultState.Success) {
                result.data?.let { loco ->
                    _currentLoco.value = loco
                    _uiState.update {
                        it.copy(
                            isPermanentLoco = PermanentLocoUseCase.isPermanent(
                                _settings.value, loco.series, loco.number
                            )
                        )
                    }
                    locomotiveSeriesRepository.getAll()
                        .find { it.name.equals(loco.series?.trim(), ignoreCase = true) }
                        ?.sectionNumberingType
                        ?.let { _sectionNumberingType.value = it }
                    setSectionData(loco)
                }
            }
        }
    }

    private fun setSectionData(locomotive: Locomotive) {
        val heating =
            locomotive.heatingCounterAccepted != null || locomotive.heatingCounterDelivery != null
        val auxiliary =
            locomotive.auxiliaryCounterAccepted != null || locomotive.auxiliaryCounterDelivery != null
        var otherCurrent =
            locomotive.normaElectricCurrent2 != null && locomotive.normaElectricCurrent2 != 0.0

        // добавить очистку одного списка при инициализации
        if (locomotive.type == LocoType.DIESEL) {
//            _dieselSectionListState.value.clear()
            locomotive.dieselSectionList.forEach { section ->
                _dieselSectionListState.update { list ->
                    list.addOrReplace(
                        DieselSectionFormState(
                            sectionId = section.sectionId,
                            accepted = DieselSectionFieldState(
                                data = section.acceptedFuel?.str() ?: "",
                                type = DieselSectionType.ACCEPTED
                            ),
                            delivery = DieselSectionFieldState(
                                data = section.deliveryFuel?.str() ?: "",
                                type = DieselSectionType.DELIVERY
                            ),
                            coefficient = DieselSectionFieldState(
                                data = section.coefficient?.str() ?: "",
                                type = DieselSectionType.COEFFICIENT
                            ),
                            refuel = DieselSectionFieldState(
                                data = section.fuelSupply?.str() ?: "",
                                type = DieselSectionType.REFUEL
                            ),
                            refuelInKilo = DieselSectionFieldState(
                                data = section.fuelSupplyInKilo?.str() ?: "",
                                type = DieselSectionType.REFUEL
                            ),
                            refuelCoefficient = DieselSectionFieldState(
                                data = section.coefficientSupply?.str() ?: "",
                                type = DieselSectionType.REFUEL
                            ),
                        )
                    )
                    list
                }
            }
        }
        if (locomotive.type == LocoType.ELECTRIC) {
            locomotive.electricSectionList.forEach { section ->
                _electricSectionListState.update { list ->
                    list.addOrReplace(
                        ElectricSectionFormState(
                            sectionId = section.sectionId,
                            accepted = ElectricSectionFieldState(
                                data = section.acceptedEnergy?.str() ?: "",
                                type = ElectricSectionType.ACCEPTED
                            ),
                            delivery = ElectricSectionFieldState(
                                data = section.deliveryEnergy?.str() ?: "",
                                type = ElectricSectionType.DELIVERY
                            ),
                            recoveryAccepted = ElectricSectionFieldState(
                                data = section.acceptedRecovery?.str() ?: "",
                                type = ElectricSectionType.RECOVERY_ACCEPTED
                            ),
                            recoveryDelivery = ElectricSectionFieldState(
                                data = section.deliveryRecovery?.str() ?: "",
                                type = ElectricSectionType.RECOVERY_DELIVERY
                            ),
                            accepted2 = ElectricSectionFieldState(
                                data = section.acceptedEnergyOtherCurrent?.str() ?: "",
                                type = ElectricSectionType.ACCEPTED2
                            ),
                            delivery2 = ElectricSectionFieldState(
                                data = section.deliveryEnergyOtherCurrent?.str() ?: "",
                                type = ElectricSectionType.DELIVERY2
                            ),
                            recoveryAccepted2 = ElectricSectionFieldState(
                                data = section.acceptedRecoveryOtherCurrent?.str() ?: "",
                                type = ElectricSectionType.RECOVERY_ACCEPTED2
                            ),
                            recoveryDelivery2 = ElectricSectionFieldState(
                                data = section.deliveryRecoveryOtherCurrent?.str() ?: "",
                                type = ElectricSectionType.RECOVERY_DELIVERY2
                            ),

                            resultVisibility = isVisibilityResultElectricSection(
                                section.acceptedEnergy?.str() ?: "",
                                section.deliveryEnergy?.str() ?: "",
                                section.acceptedRecovery?.str() ?: "",
                                section.deliveryRecovery?.str() ?: "",
                                section.acceptedEnergyOtherCurrent?.str() ?: "",
                                section.deliveryEnergyOtherCurrent?.str() ?: "",
                                section.acceptedRecoveryOtherCurrent?.str() ?: "",
                                section.deliveryRecoveryOtherCurrent?.str() ?: "",
                            ),

                            expandItemState = isExpandElectricItem(
                                section.acceptedRecovery,
                                section.deliveryRecovery,
                                section.acceptedRecoveryOtherCurrent,
                                section.deliveryRecoveryOtherCurrent
                            ),
                        )
                    )
                    list
                }

                if (section.acceptedEnergyOtherCurrent != null ||
                    section.deliveryEnergyOtherCurrent != null ||
                    section.acceptedRecoveryOtherCurrent != null ||
                    section.deliveryRecoveryOtherCurrent != null
                ) {
                    otherCurrent = true
                }
            }
        }

        val globalShowOtherCurrent = _settings.value?.isShowOtherCurrent == true
        _uiState.update {
            it.copy(
                isShowHeatingCounter = heating || savedHeatingExpanded,
                isShowAuxiliaryCounter = auxiliary || savedAuxiliaryExpanded,
                isShowOtherCurrent = otherCurrent || globalShowOtherCurrent,
                heatingAcceptedText = locomotive.heatingCounterAccepted?.takeIf { v -> v != 0.0 }?.str() ?: "",
                heatingDeliveryText = locomotive.heatingCounterDelivery?.takeIf { v -> v != 0.0 }?.str() ?: "",
                auxiliaryAcceptedText = locomotive.auxiliaryCounterAccepted?.takeIf { v -> v != 0.0 }?.str() ?: "",
                auxiliaryDeliveryText = locomotive.auxiliaryCounterDelivery?.takeIf { v -> v != 0.0 }?.str() ?: "",
                norma1Text = locomotive.normaElectricCurrent1?.takeIf { v -> v != 0.0 }?.str() ?: "",
                norma2Text = locomotive.normaElectricCurrent2?.takeIf { v -> v != 0.0 }?.str() ?: "",
            )
        }
    }

    fun setNumber(number: String) {
        _currentLoco.update { it?.copy(number = number) }
        changesHave()
    }

    fun setSeries(series: String) {
        _currentLoco.update { it?.copy(series = series) }
        changesHave()
    }

    /** Выбор готовой серии применяет и сохранённый в справочнике вид тяги. */
    fun selectSeries(series: String) {
        val selected = locomotiveSeriesRepository.getAll()
            .find { it.name.equals(series.trim(), ignoreCase = true) }
        selected?.sectionNumberingType?.let { _sectionNumberingType.value = it }
        shouldSaveSectionNumberingForSeries = false
        _currentLoco.update { loco ->
            loco?.copy(series = series, type = selected?.type ?: loco.type)
        }
        // Число секций — из справочника (запись серии, иначе по правилу первой цифры в названии).
        val type = selected?.type ?: _currentLoco.value?.type
        val count = (selected?.sectionCount ?: LocoSeriesDefaults.sectionCountFor(series)).coerceIn(1, 9)
        when (type) {
            LocoType.DIESEL -> fitDieselSections(count)
            LocoType.ELECTRIC -> fitElectricSections(count)
            null -> Unit
        }
        changesHave()
    }

    /** Секций становится ровно [count]; лишние убираются только пустые (заполненные секции не теряются). */
    private fun fitDieselSections(count: Int) {
        while (_dieselSectionListState.value.size < count) addingSectionDiesel()
        while (_dieselSectionListState.value.size > count) {
            val last = _dieselSectionListState.value.last()
            if (!isDieselSectionEmpty(last)) break
            deleteSectionDiesel(last)
        }
    }

    private fun fitElectricSections(count: Int) {
        while (_electricSectionListState.value.size < count) addingSectionElectric()
        while (_electricSectionListState.value.size > count) {
            val last = _electricSectionListState.value.last()
            if (!isElectricSectionEmpty(last)) break
            deleteSectionElectric(last)
        }
    }

    /**
     * Звезда «Постоянный локомотив»: добавляет этот локомотив в список
     * постоянных и делает выбранным (снимая выбор с остальных); снятие —
     * убирает его из списка. Выбранный подставляется в новые маршруты.
     *
     * Защита от пустых данных: включить можно только с непустой серией
     * (номер необязателен). Без серии вызов — no-op.
     */
    fun togglePermanentLoco() {
        val enabled = !_uiState.value.isPermanentLoco
        val loco = _currentLoco.value ?: return
        if (enabled && loco.series.isNullOrBlank()) return
        _uiState.update { it.copy(isPermanentLoco = enabled) }
        viewModelScope.launch {
            val current = settingsUseCase.getUserSetting().permanentLocos
            val updated = if (enabled) {
                current.selectLoco(loco.series!!.trim(), loco.number)
            } else {
                current.filterNot { it.sameLoco(loco.series, loco.number) }
            }
            settingsUseCase.setPermanentLocos(updated).collect {}
            sharedPreferenceStorage.setSettingsSyncPending(true)
        }
    }

    /** Держит выбранный постоянный в актуальном виде при автосейве:
     *  правки серии/номера уходят в него; очистка серии — убирает выбранный. */
    private fun syncPermanentLocoSetting() {
        if (!_uiState.value.isPermanentLoco) return
        val loco = _currentLoco.value ?: return
        viewModelScope.launch {
            val current = settingsUseCase.getUserSetting().permanentLocos
            val updated = if (loco.series.isNullOrBlank()) {
                // Серию очистили при включённой звезде — выбранный постоянный
                // больше не определён, пустые данные не сохраняем.
                _uiState.update { it.copy(isPermanentLoco = false) }
                current.filterNot { it.selected }
            } else {
                val series = loco.series?.trim().orEmpty()
                current.updateSelected(series, loco.number)
            }
            settingsUseCase.setPermanentLocos(updated).collect {}
            sharedPreferenceStorage.setSettingsSyncPending(true)
        }
    }

    /** Переключает подписи всех секций и запоминает выбор для следующих локомотивов. */
    fun toggleSectionNumberingType() {
        val seriesName = _currentLoco.value?.series?.trim().orEmpty()
        val next = when (_sectionNumberingType.value) {
            SectionNumberingType.NUMERIC -> SectionNumberingType.LETTERS
            SectionNumberingType.LETTERS -> SectionNumberingType.NUMERIC
        }
        _sectionNumberingType.value = next
        sharedPreferenceStorage.setDefaultLocoSectionNumberingType(next)
        shouldSaveSectionNumberingForSeries = true
        viewModelScope.launch {
            val all = locomotiveSeriesRepository.getAll().toMutableList()
            val index = all.indexOfFirst { it.name.equals(seriesName, ignoreCase = true) }
            if (index >= 0) {
                all[index] = all[index].copy(sectionNumberingType = next)
                locomotiveSeriesRepository.replaceAll(all).collect {}
                shouldSaveSectionNumberingForSeries = false
                changesHave()
            }
        }
    }

    private suspend fun saveSectionNumberingForExistingSeries(seriesName: String?) {
        if (!shouldSaveSectionNumberingForSeries) return
        val normalizedName = seriesName?.trim().orEmpty()
        if (normalizedName.isNotBlank()) {
            val all = locomotiveSeriesRepository.getAll().toMutableList()
            val index = all.indexOfFirst { it.name.equals(normalizedName, ignoreCase = true) }
            if (index >= 0) {
                all[index] = all[index].copy(sectionNumberingType = _sectionNumberingType.value)
                locomotiveSeriesRepository.replaceAll(all).collect {}
            }
        }
        // Незнакомую серию не добавляем в справочник. После сохранения локомотива
        // её выбранный тип остаётся только значением по умолчанию.
        shouldSaveSectionNumberingForSeries = false
    }

    fun changeLocoType(locoType: LocoType) {
        _currentLoco.update { it?.copy(type = locoType) }
        // Гарантируем минимум одну секцию нового вида тяги, чтобы пользователь
        // сразу мог вводить данные.
        when (locoType) {
            LocoType.DIESEL -> if (_dieselSectionListState.value.isEmpty()) addingSectionDiesel()
            LocoType.ELECTRIC -> if (_electricSectionListState.value.isEmpty()) addingSectionElectric()
        }
        changesHave()
    }

    private fun isBlankOrZero(s: String?): Boolean {
        if (s.isNullOrBlank()) return true
        return s.toDoubleOrNull() == 0.0
    }

    private fun isDieselSectionEmpty(s: DieselSectionFormState): Boolean =
        isBlankOrZero(s.accepted.data) && isBlankOrZero(s.delivery.data) &&
                isBlankOrZero(s.refuel.data) && isBlankOrZero(s.refuelInKilo.data)

    private fun isElectricSectionEmpty(s: ElectricSectionFormState): Boolean =
        isBlankOrZero(s.accepted.data) && isBlankOrZero(s.delivery.data) &&
                isBlankOrZero(s.recoveryAccepted.data) && isBlankOrZero(s.recoveryDelivery.data) &&
                isBlankOrZero(s.accepted2.data) && isBlankOrZero(s.delivery2.data) &&
                isBlankOrZero(s.recoveryAccepted2.data) && isBlankOrZero(s.recoveryDelivery2.data)

    // Норма: допускаем дробные значения. Ввод нормализуем (запятая → точка,
    // один разделитель, только цифры), а в UI показываем именно введённый
    // текст (norma1Text/norma2Text), а не Double.str() — иначе «12.» и «12,5»
    // схлопывались/очищались при наборе.
    fun setNormaElectricCurrent1(value: String) {
        val text = value.sanitizeNumericInput(allowDecimal = true)
        _uiState.update { it.copy(norma1Text = text) }
        _currentLoco.update { it?.copy(normaElectricCurrent1 = text.toDoubleOrNull()) }
    }

    fun setNormaElectricCurrent2(value: String) {
        val text = value.sanitizeNumericInput(allowDecimal = true)
        _uiState.update { it.copy(norma2Text = text) }
        _currentLoco.update { it?.copy(normaElectricCurrent2 = text.toDoubleOrNull()) }
    }

    fun setNormaDiesel(value: String) {
        // Строка уходит на сервер как есть — только с точкой, иначе float() на
        // сервере не разберёт «12,5» и запишет NULL.
        val text = value.sanitizeNumericInput(allowDecimal = true)
        _currentLoco.update { it?.copy(normaDiesel = text.ifBlank { null }) }
    }

    fun setHeatingCounterAccepted(value: String) {
        _uiState.update { it.copy(heatingAcceptedText = value) }
        _currentLoco.update { it?.copy(heatingCounterAccepted = value.toDoubleOrNull()) }
    }

    fun setHeatingCounterDelivery(value: String) {
        _uiState.update { it.copy(heatingDeliveryText = value) }
        _currentLoco.update { it?.copy(heatingCounterDelivery = value.toDoubleOrNull()) }
    }

    fun showHeatingCounter(value: Boolean) {
        _uiState.update { it.copy(isShowHeatingCounter = value) }
    }

    fun setAuxiliaryCounterAccepted(value: String) {
        _uiState.update { it.copy(auxiliaryAcceptedText = value) }
        _currentLoco.update { it?.copy(auxiliaryCounterAccepted = value.toDoubleOrNull()) }
    }

    fun setAuxiliaryCounterDelivery(value: String) {
        _uiState.update { it.copy(auxiliaryDeliveryText = value) }
        _currentLoco.update { it?.copy(auxiliaryCounterDelivery = value.toDoubleOrNull()) }
    }

    fun showAuxiliaryCounter(value: Boolean) {
        _uiState.update { it.copy(isShowAuxiliaryCounter = value) }
    }

    fun toggleHeatingCounter() {
        val newValue = !_uiState.value.isShowHeatingCounter
        _uiState.update { it.copy(isShowHeatingCounter = newValue) }
        sharedPreferenceStorage.setLocoSectionHeatingExpanded(newValue)
    }

    fun toggleAuxiliaryCounter() {
        val newValue = !_uiState.value.isShowAuxiliaryCounter
        _uiState.update { it.copy(isShowAuxiliaryCounter = newValue) }
        sharedPreferenceStorage.setLocoSectionAuxiliaryExpanded(newValue)
    }

    fun toggleTime() {
        val newValue = !_uiState.value.isShowTime
        _uiState.update { it.copy(isShowTime = newValue) }
        sharedPreferenceStorage.setLocoSectionTimeExpanded(newValue)
    }

    fun toggleResults() {
        val newValue = !_uiState.value.isShowResults
        _uiState.update { it.copy(isShowResults = newValue) }
        sharedPreferenceStorage.setLocoSectionStatisticsExpanded(newValue)
    }

    fun toggleNorma() {
        val newValue = !_uiState.value.isShowNorma
        _uiState.update { it.copy(isShowNorma = newValue) }
        sharedPreferenceStorage.setLocoSectionNormaExpanded(newValue)
    }

    /**
     * Перечитывает per-section флаги видимости из SharedPreferences.
     * Вызывается при возврате на экран из настроек локомотива (ON_RESUME),
     * чтобы изменения, внесённые в SettingsViewModel, мгновенно применились
     * в LocoFormViewModel без пересоздания экрана.
     */
    fun reloadSettingsFromPrefs() {
        val current = _settings.value ?: return
        val newIsShowOtherCurrent = sharedPreferenceStorage.isShowOtherCurrent()
        _settings.value = current.copy(
            isShowLocoHeating = sharedPreferenceStorage.isShowLocoHeating(),
            isShowLocoAuxiliary = sharedPreferenceStorage.isShowLocoAuxiliary(),
            isShowLocoStatistics = sharedPreferenceStorage.isShowLocoStatistics(),
            isShowLocoNorma = sharedPreferenceStorage.isShowLocoNorma(),
            isShowOtherCurrent = newIsShowOtherCurrent
        )
        // Сразу обновляем UI-флаг, чтобы поля второго рода тока появились/исчезли
        // без повторного входа на экран. Флаг остаётся true, если в секциях есть данные.
        // Важно: data это String?, но в setSelectedLocomotive он инициализируется через
        // `?: ""` — поэтому НЕ null, а пустая строка. Проверка != null всегда возвращала
        // true → второй счётчик показывался даже без данных и без настройки.
        val hasOtherCurrentData = _electricSectionListState.value.any { section ->
            !section.accepted2.data.isNullOrBlank() ||
            !section.delivery2.data.isNullOrBlank() ||
            !section.recoveryAccepted2.data.isNullOrBlank() ||
            !section.recoveryDelivery2.data.isNullOrBlank()
        }
        _uiState.update { state ->
            state.copy(isShowOtherCurrent = newIsShowOtherCurrent || hasOtherCurrentData)
        }
    }

    fun changeShowLocoHeating(value: Boolean) {
        sharedPreferenceStorage.setShowLocoHeating(value)
        _settings.value = _settings.value?.copy(isShowLocoHeating = value)
    }

    fun changeShowLocoAuxiliary(value: Boolean) {
        sharedPreferenceStorage.setShowLocoAuxiliary(value)
        _settings.value = _settings.value?.copy(isShowLocoAuxiliary = value)
    }

    fun changeShowLocoStatistics(value: Boolean) {
        sharedPreferenceStorage.setShowLocoStatistics(value)
        _settings.value = _settings.value?.copy(isShowLocoStatistics = value)
    }

    fun changeDefaultLocoType() {
        _settings.value?.let { s ->
            _settings.value = when (s.defaultLocoType) {
                com.z_company.domain.entities.route.LocoType.ELECTRIC ->
                    s.copy(defaultLocoType = com.z_company.domain.entities.route.LocoType.DIESEL)
                com.z_company.domain.entities.route.LocoType.DIESEL ->
                    s.copy(defaultLocoType = com.z_company.domain.entities.route.LocoType.ELECTRIC)
            }
            saveSettingsQuietly()
        }
    }

    private fun saveSettingsQuietly() {
        _settings.value?.let { settings ->
            viewModelScope.launch {
                settingsUseCase.saveLocalEdit(settings).collect { }
                sharedPreferenceStorage.setSettingsSyncPending(true)
            }
        }
    }

    fun showOtherCurrent(value: Boolean) {
        _uiState.update {
            it.copy(
                isShowOtherCurrent = value
            )
        }
    }

    fun setStartAcceptanceTime(time: Long?) {
        _currentLoco.update { it?.copy(timeStartOfAcceptance = time) }
        changesHave()
    }

    fun setEndAcceptanceTime(time: Long?) {
        _currentLoco.update { it?.copy(timeEndOfAcceptance = time) }
        changesHave()
    }

    fun setStartDeliveryTime(time: Long?) {
        _currentLoco.update { it?.copy(timeStartOfDelivery = time) }
        changesHave()
    }

    fun setEndDeliveryTime(time: Long?) {
        _currentLoco.update { it?.copy(timeEndOfDelivery = time) }
        changesHave()
    }

    fun setBarrierOut(time: Long?) {
        _currentLoco.update { it?.copy(timeBarrierOut = time) }
        changesHave()
    }

    fun setBarrierIn(time: Long?) {
        _currentLoco.update { it?.copy(timeBarrierIn = time) }
        changesHave()
    }

    fun setAcceptanceStationId(id: String?) {
        _currentLoco.update { it?.copy(acceptanceStationId = id) }
        changesHave()
    }

    fun setDeliveryStationId(id: String?) {
        _currentLoco.update { it?.copy(deliveryStationId = id) }
        changesHave()
    }

    /** Updates route's basicData.timeEndWork and persists via RouteUseCase. */
    fun setTimeEndWork(value: Long?) {
        viewModelScope.launch {
            try {
                val result = routeUseCase.routeDetails(basicId)
                    .first { it is ResultState.Success || it is ResultState.Error }
                if (result is ResultState.Success) {
                    val route = result.data ?: return@launch
                    val updated = route.copy(
                        basicData = route.basicData.copy(timeEndWork = value)
                    )
                    routeUseCase.saveRoute(updated).collect {}
                    _routeEndWork.value = value
                }
            } catch (e: Exception) {
                // Non-critical
            }
        }
    }

    fun saveAcceptanceFromSheet(startTime: Long?, endTime: Long?, barrierOut: Long?, stationId: String?) {
        _currentLoco.update {
            it?.copy(
                timeStartOfAcceptance = startTime,
                timeEndOfAcceptance = endTime,
                timeBarrierOut = barrierOut,
                acceptanceStationId = stationId,
            )
        }
        changesHave()
    }

    fun saveDeliveryFromSheet(barrierIn: Long?, startTime: Long?, endTime: Long?, stationId: String?) {
        _currentLoco.update {
            it?.copy(
                timeBarrierIn = barrierIn,
                timeStartOfDelivery = startTime,
                timeEndOfDelivery = endTime,
                deliveryStationId = stationId,
            )
        }
        changesHave()
    }

    fun setFuelAccepted(index: Int, value: String?) {
        updateDieselSection(index) { copy(accepted = accepted.copy(data = value ?: "")) }
        changesHave()
    }

    fun setFuelDelivery(index: Int, value: String?) {
        updateDieselSection(index) { copy(delivery = delivery.copy(data = value ?: "")) }
        changesHave()
    }

    fun setCoefficient(index: Int, value: String?) {
        updateDieselSection(index) { copy(coefficient = coefficient.copy(data = value ?: "")) }
        changesHave()
    }

    /** История коэффициентов (последние 5) для подсказок в шторке. */
    fun recentCoefficients(): List<String> = sharedPreferenceStorage.getRecentCoefficients()

    fun saveRecentCoefficient(value: String?) {
        value?.toDoubleOrNull() ?: return
        sharedPreferenceStorage.addRecentCoefficient(value)
    }

    /** Запоминает последний коэффициент экипировки — подставится по умолчанию
     *  в новую секцию тепловоза. */
    fun saveLastRefuelCoefficient(value: String?) {
        value?.toDoubleOrNull() ?: return
        sharedPreferenceStorage.setLastRefuelCoefficient(value)
    }

    fun setRefuelDiesel(index: Int, inputValue: String?) {
        updateDieselSection(index) {
            val coeff = refuelCoefficient.data?.toDoubleOrNull()
            val kiloValue = if (coeff != null) {
                // Коэффициент задан — кг пересчитываются из литров.
                // Если литры очищены/невалидны — очищаем и кг (иначе в поле кг
                // оставалось бы значение от предыдущего ввода литров).
                val liters = inputValue?.toDoubleOrNull()
                if (liters != null) {
                    CalculationEnergy.rounding(liters * coeff, 2)?.str() ?: ""
                } else {
                    ""
                }
            } else {
                // Коэффициента нет — связи литры↔кг нет, кг введены вручную,
                // поэтому не трогаем.
                refuelInKilo.data
            }

            copy(
                refuel = DieselSectionFieldState(inputValue, DieselSectionType.REFUEL),
                refuelInKilo = DieselSectionFieldState(kiloValue, DieselSectionType.REFUEL_IN_KILO)
            )
        }
        changesHave()
        val isValid = validateDieselSection(index, inputValue, DieselSectionType.REFUEL)
        updateDieselSection(index) {
            copy(
                formValid = isValid,
                errorMessage = if (!isValid) "Ошибка валидации" else ""
            )
        }
    }

    fun setRefuelInKiloDiesel(index: Int, inputValue: String?) {
        updateDieselSection(index) {
            val coeff = refuelCoefficient.data?.toDoubleOrNull()
            val literValue = if (coeff != null && coeff != 0.0) {
                inputValue?.toDoubleOrNull()?.let { kg ->
                    CalculationEnergy.rounding(kg / coeff, 2)?.str() ?: ""
                }
            } else refuel.data

            copy(
                refuelInKilo = DieselSectionFieldState(
                    inputValue,
                    DieselSectionType.REFUEL_IN_KILO
                ),
                refuel = DieselSectionFieldState(literValue, DieselSectionType.REFUEL)
            )
        }
        changesHave()
        val isValid = validateDieselSection(index, inputValue, DieselSectionType.REFUEL_IN_KILO)
        updateDieselSection(index) {
            copy(
                formValid = isValid,
                errorMessage = if (!isValid) "Ошибка валидации" else ""
            )
        }
    }

    fun setRefuelCoefficientDiesel(index: Int, inputValue: String?) {
        updateDieselSection(index) {
            val coeff = inputValue?.toDoubleOrNull()
            val liters = refuel.data?.toDoubleOrNull()
            val kiloValue = if (coeff != null && liters != null) {
                CalculationEnergy.rounding(liters * coeff, 2)?.str() ?: ""
            } else refuelInKilo.data

            copy(
                refuelCoefficient = DieselSectionFieldState(
                    inputValue,
                    DieselSectionType.REFUEL_COEFFICIENT
                ),
                refuelInKilo = DieselSectionFieldState(kiloValue, DieselSectionType.REFUEL_IN_KILO)
            )
        }
        changesHave()
        val isValid = validateDieselSection(index, inputValue, DieselSectionType.REFUEL_COEFFICIENT)
        updateDieselSection(index) {
            copy(
                formValid = isValid,
                errorMessage = if (!isValid) "Ошибка валидации" else ""
            )
        }
    }

    fun setEnergyAccepted(index: Int, value: String?) {
        updateElectricSection(index) { copy(accepted = accepted.copy(data = value ?: "")) }
        changesHave()
    }

    fun setEnergyDelivery(index: Int, value: String?) {
        updateElectricSection(index) { copy(delivery = delivery.copy(data = value ?: "")) }
        changesHave()
    }

    fun setRecoveryAccepted(index: Int, value: String?) {
        updateElectricSection(index) {
            copy(
                recoveryAccepted = recoveryAccepted.copy(
                    data = value ?: ""
                )
            )
        }
        changesHave()
    }

    fun setRecoveryDelivery(index: Int, value: String?) {
        updateElectricSection(index) {
            copy(
                recoveryDelivery = recoveryDelivery.copy(
                    data = value ?: ""
                )
            )
        }
        changesHave()
    }

    fun setEnergyAccepted2(index: Int, value: String?) {
        updateElectricSection(index) { copy(accepted2 = accepted2.copy(data = value ?: "")) }
        changesHave()
    }

    fun setEnergyDelivery2(index: Int, value: String?) {
        updateElectricSection(index) { copy(delivery2 = delivery2.copy(data = value ?: "")) }
        changesHave()
    }

    fun setRecoveryAccepted2(index: Int, value: String?) {
        updateElectricSection(index) {
            copy(
                recoveryAccepted2 = recoveryAccepted2.copy(
                    data = value ?: ""
                )
            )
        }
        changesHave()
    }

    fun setRecoveryDelivery2(index: Int, value: String?) {
        updateElectricSection(index) {
            copy(
                recoveryDelivery2 = recoveryDelivery2.copy(
                    data = value ?: ""
                )
            )
        }
        changesHave()
    }

    private fun updateDieselSection(
        index: Int,
        block: DieselSectionFormState.() -> DieselSectionFormState
    ) {
        _dieselSectionListState.update { list ->
            val updatedList = list.toMutableList()
            if (index in updatedList.indices) {
                updatedList[index] = updatedList[index].block()
            }
            updatedList.toMutableStateList()
        }
    }

    private fun updateElectricSection(
        index: Int,
        block: ElectricSectionFormState.() -> ElectricSectionFormState
    ) {
        _electricSectionListState.update { list ->
            val updatedList = list.toMutableList()
            if (index in updatedList.indices) {
                val current = updatedList[index]
                val updatedState = current.block()
                // Добавляем расчёт видимости результата
                val resultVisibility = isVisibilityResultElectricSection(
                    accepted = updatedState.accepted.data ?: "",
                    delivery = updatedState.delivery.data ?: "",
                    acceptedRecovery = updatedState.recoveryAccepted.data ?: "",
                    deliveryRecovery = updatedState.recoveryDelivery.data ?: "",
                    accepted2 = updatedState.accepted2.data ?: "",
                    delivery2 = updatedState.delivery2.data ?: "",
                    acceptedRecovery2 = updatedState.recoveryAccepted2.data ?: "",
                    deliveryRecovery2 = updatedState.recoveryDelivery2.data ?: ""
                )

                updatedList[index] = updatedState.copy(resultVisibility = resultVisibility)
            }
            updatedList.toMutableStateList()
        }
        changesHave()
    }

    /** Перестановка секций перетаскиванием: порядок секций = порядок в списке (и нумерация). */
    fun moveDieselSection(from: Int, to: Int) {
        val list = _dieselSectionListState.value
        if (from in list.indices && to in list.indices && from != to) {
            list.add(to, list.removeAt(from))
            changesHave()
        }
    }

    fun moveElectricSection(from: Int, to: Int) {
        val list = _electricSectionListState.value
        if (from in list.indices && to in list.indices && from != to) {
            list.add(to, list.removeAt(from))
            changesHave()
        }
    }

    fun deleteSectionDiesel(section: DieselSectionFormState) {
        _dieselSectionListState.update { list ->
            list.remove(section)
            list
        }
        changesHave()
    }

    /** Свайп секции запрашивает подтверждение, не удаляет напрямую. */
    fun requestDeleteDieselSection(section: DieselSectionFormState) {
        // Пустую секцию (все значения пустые или 0) удаляем сразу, без подтверждения.
        if (isDieselSectionEmpty(section)) {
            deleteSectionDiesel(section)
        } else {
            _uiState.update { it.copy(confirmDeleteDieselSectionId = section.sectionId) }
        }
    }

    fun cancelDeleteDieselSection() {
        _uiState.update { it.copy(confirmDeleteDieselSectionId = null) }
    }

    fun confirmDeleteDieselSection() {
        val id = _uiState.value.confirmDeleteDieselSectionId ?: return
        deleteDieselSectionById(id)
    }

    /** Удалить секцию по id напрямую, без зависимости от state.
     *  Используется UI после захвата sectionId в lambda — обходит проблему с
     *  AppBottomSheet (который сбрасывает confirmDeleteSectionId через
     *  onDismissRequest перед вызовом action). */
    fun deleteDieselSectionById(sectionId: String) {
        val section = _dieselSectionListState.value.find { it.sectionId == sectionId }
        _uiState.update { it.copy(confirmDeleteDieselSectionId = null) }
        section?.let { deleteSectionDiesel(it) }
    }

    fun addingSectionDiesel() {
        val coefficient = settings.value?.lastEnteredDieselCoefficient
        val refuelCoefficient = sharedPreferenceStorage.getLastRefuelCoefficient()
        _dieselSectionListState.update { list ->
            list.add(
                DieselSectionFormState(
                    sectionId = SectionDiesel().sectionId,
                    coefficient = DieselSectionFieldState(
                        coefficient?.str() ?: "",
                        DieselSectionType.COEFFICIENT
                    ),
                    refuelCoefficient = DieselSectionFieldState(
                        refuelCoefficient,
                        DieselSectionType.REFUEL_COEFFICIENT
                    )
                )
            )
            list
        }
        changesHave()
    }

    fun deleteSectionElectric(section: ElectricSectionFormState) {
        _electricSectionListState.update { list ->
            list.remove(section)
            list
        }
        changesHave()
    }

    /** Свайп секции запрашивает подтверждение, не удаляет напрямую.
     *  Пустую секцию (все значения пустые или 0) удаляем сразу. */
    fun requestDeleteElectricSection(section: ElectricSectionFormState) {
        if (isElectricSectionEmpty(section)) {
            deleteSectionElectric(section)
        } else {
            _uiState.update { it.copy(confirmDeleteElectricSectionId = section.sectionId) }
        }
    }

    fun cancelDeleteElectricSection() {
        _uiState.update { it.copy(confirmDeleteElectricSectionId = null) }
    }

    fun confirmDeleteElectricSection() {
        val id = _uiState.value.confirmDeleteElectricSectionId ?: return
        deleteElectricSectionById(id)
    }

    /** Удалить секцию по id напрямую (см. deleteDieselSectionById). */
    fun deleteElectricSectionById(sectionId: String) {
        val section = _electricSectionListState.value.find { it.sectionId == sectionId }
        _uiState.update { it.copy(confirmDeleteElectricSectionId = null) }
        section?.let { deleteSectionElectric(it) }
    }

    fun addingSectionElectric() {
        _electricSectionListState.update { list ->
            list.add(ElectricSectionFormState(sectionId = SectionElectric().sectionId))
            list
        }
        changesHave()
    }

    fun focusChangedDieselSection(index: Int, type: DieselSectionType) {
        val inputValue = when (type) {
            DieselSectionType.ACCEPTED -> _dieselSectionListState.value.getOrNull(index)?.accepted?.data
            DieselSectionType.DELIVERY -> _dieselSectionListState.value.getOrNull(index)?.delivery?.data
            DieselSectionType.COEFFICIENT -> {
                saveCoefficient(_dieselSectionListState.value.getOrNull(index)?.coefficient?.data)
                _dieselSectionListState.value.getOrNull(index)?.coefficient?.data
            }

            DieselSectionType.REFUEL -> _dieselSectionListState.value.getOrNull(index)?.refuel?.data
            DieselSectionType.REFUEL_IN_KILO -> _dieselSectionListState.value.getOrNull(index)?.refuelInKilo?.data
            DieselSectionType.REFUEL_COEFFICIENT -> _dieselSectionListState.value.getOrNull(index)?.refuelCoefficient?.data
        }
        val isValid = validateDieselSection(index, inputValue, type)
        updateDieselSection(index) {
            copy(
                formValid = isValid,
                errorMessage = if (!isValid) "Ошибка валидации" else "" // Адаптировать errorMessage
            )
        }
    }

    fun focusChangedElectricSection(index: Int, type: ElectricSectionType) {
        val inputValue = when (type) {
            ElectricSectionType.ACCEPTED -> _electricSectionListState.value.getOrNull(index)?.accepted?.data
            ElectricSectionType.DELIVERY -> _electricSectionListState.value.getOrNull(index)?.delivery?.data
            ElectricSectionType.RECOVERY_ACCEPTED -> _electricSectionListState.value.getOrNull(index)?.recoveryAccepted?.data
            ElectricSectionType.RECOVERY_DELIVERY -> _electricSectionListState.value.getOrNull(index)?.recoveryDelivery?.data
            ElectricSectionType.ACCEPTED2 -> _electricSectionListState.value.getOrNull(index)?.accepted2?.data
            ElectricSectionType.DELIVERY2 -> _electricSectionListState.value.getOrNull(index)?.delivery2?.data
            ElectricSectionType.RECOVERY_ACCEPTED2 -> _electricSectionListState.value.getOrNull(
                index
            )?.recoveryAccepted2?.data

            ElectricSectionType.RECOVERY_DELIVERY2 -> _electricSectionListState.value.getOrNull(
                index
            )?.recoveryDelivery2?.data

        }
        val isValid = validateElectricSection(index, inputValue, type)
        updateElectricSection(index) {
            copy(
                formValid = isValid,
                errorMessage = if (!isValid) "Ошибка валидации" else ""
            )
        }
    }

    private fun isExpandElectricItem(
        acceptedRecovery: Double?,
        deliveryRecovery: Double?,
        acceptedRecovery2: Double?,
        deliveryRecovery2: Double?,
    ): Boolean {
        return (acceptedRecovery != null || deliveryRecovery != null || acceptedRecovery2 != null || deliveryRecovery2 != null)
    }

    fun isExpandElectricItem(isExpand: Boolean) {
        electricSectionListState.value.forEachIndexed { index, _ ->
            electricSectionListState.value[index] = electricSectionListState.value[index].copy(
                expandItemState = isExpand
            )
        }
    }

    private fun isVisibilityResultElectricSection(
        accepted: String?,
        delivery: String?,
        acceptedRecovery: String?,
        deliveryRecovery: String?,
        accepted2: String?,
        delivery2: String?,
        acceptedRecovery2: String?,
        deliveryRecovery2: String?
    ): Boolean {
        return ((accepted != null && delivery != null) || (acceptedRecovery != null && deliveryRecovery != null)) ||
                ((accepted2 != null && delivery2 != null) || (acceptedRecovery2 != null && deliveryRecovery2 != null))
    }

    private fun validateElectricSection(
        index: Int,
        inputValue: String?,
        type: ElectricSectionType
    ): Boolean {
        // Исходная логика валидации
        when (type) {
            ElectricSectionType.ACCEPTED -> {
                val delivery = _electricSectionListState.value[index].delivery.data
                delivery?.let { del ->
                    inputValue?.let { acc ->
                        if (acc > del) {
                            updateElectricSection(index) { copy(errorMessage = "Принято больше чем сдано") }
                            return false
                        }
                    }
                }
            }

            ElectricSectionType.DELIVERY -> {
                val accepted = electricSectionListState.value[index].accepted.data

                accepted?.let { acc ->
                    inputValue?.let { del ->
                        if (del < acc) {
                            updateElectricSection(index) { copy(errorMessage = "Сдано меньше чем принято") }
                            return false
                        }
                    }
                }
                true
            }

            ElectricSectionType.RECOVERY_ACCEPTED -> {
                val delivery = electricSectionListState.value[index].recoveryDelivery.data

                delivery?.let { del ->
                    inputValue?.let { acc ->
                        if (acc > del) {
                            updateElectricSection(index) { copy(errorMessage = "Принято больше чем сдано") }
                            return false
                        }
                    }
                }
                true
            }

            ElectricSectionType.RECOVERY_DELIVERY -> {
                val accepted = electricSectionListState.value[index].recoveryAccepted.data

                accepted?.let { acc ->
                    inputValue?.let { del ->
                        if (del < acc) {
                            updateElectricSection(index) { copy(errorMessage = "Сдано меньше чем принято") }
                            return false
                        }
                    }
                }
                true
            }

            ElectricSectionType.ACCEPTED2 -> {
                val delivery2 = _electricSectionListState.value[index].delivery2.data
                delivery2?.let { del ->
                    inputValue?.let { acc ->
                        if (acc > del) {
                            updateElectricSection(index) { copy(errorMessage = "Принято больше чем сдано") }
                            return false
                        }
                    }
                }
            }

            ElectricSectionType.DELIVERY2 -> {
                val accepted2 = electricSectionListState.value[index].accepted2.data

                accepted2?.let { acc ->
                    inputValue?.let { del ->
                        if (del < acc) {
                            updateElectricSection(index) { copy(errorMessage = "Сдано меньше чем принято") }
                            return false
                        }
                    }
                }
                true
            }

            ElectricSectionType.RECOVERY_ACCEPTED2 -> {
                val delivery2 = electricSectionListState.value[index].recoveryDelivery2.data

                delivery2?.let { del ->
                    inputValue?.let { acc ->
                        if (acc > del) {
                            updateElectricSection(index) { copy(errorMessage = "Принято больше чем сдано") }
                            return false
                        }
                    }
                }
                true
            }

            ElectricSectionType.RECOVERY_DELIVERY2 -> {
                val accepted2 = electricSectionListState.value[index].recoveryAccepted2.data

                accepted2?.let { acc ->
                    inputValue?.let { del ->
                        if (del < acc) {
                            updateElectricSection(index) { copy(errorMessage = "Сдано меньше чем принято") }
                            return false
                        }
                    }
                }
                true
            }
        }
        return true
    }

    private fun validateDieselSection(
        index: Int,
        inputValue: String?,
        type: DieselSectionType
    ): Boolean {
        // Исходная логика валидации
        when (type) {
            DieselSectionType.ACCEPTED -> {
                val accepted = inputValue?.toDoubleOrNull()
                val delivery = _dieselSectionListState.value[index].delivery.data?.toDoubleOrNull()
                val refuel = _dieselSectionListState.value[index].refuel.data?.toDoubleOrNull()

                val result = CalculationEnergy.getTotalFuelConsumption(accepted, delivery, refuel)
                result?.let {
                    if (it < 0) {
                        updateDieselSection(index) { copy(errorMessage = "Принял меньше чем сдал") }
                        return false
                    }
                }
            }

            DieselSectionType.DELIVERY -> {
                val accepted = dieselSectionListState.value[index].accepted.data?.toDoubleOrNull()
                val delivery = inputValue?.toDoubleOrNull()
                val refuel = dieselSectionListState.value[index].refuel.data?.toDoubleOrNull()

                val result = CalculationEnergy.getTotalFuelConsumption(accepted, delivery, refuel)
                result?.let {
                    if (it < 0) {
                        updateDieselSection(index) { copy(errorMessage = "Сдал больше чем принял") }
                        return false
                    }
                }
                true
            }

            DieselSectionType.COEFFICIENT -> {
                val coefficient = inputValue?.toDoubleOrNull()
                coefficient?.let {
                    if (it > 1) {
                        updateDieselSection(index) { copy(errorMessage = "Коэффициент больше 1.0") }
                        return false
                    }
                }
                true
            }

            DieselSectionType.REFUEL -> {
                val accepted = dieselSectionListState.value[index].accepted.data?.toDoubleOrNull()
                val delivery = dieselSectionListState.value[index].delivery.data?.toDoubleOrNull()
                val refuel = inputValue?.toDoubleOrNull()

                val result = CalculationEnergy.getTotalFuelConsumption(accepted, delivery, refuel)
                result?.let {
                    if (it < 0) {
                        updateDieselSection(index) { copy(errorMessage = "Не хватает экипировки") }
                        return false
                    }
                }
                true
            }

            DieselSectionType.REFUEL_IN_KILO -> {
                val accepted = dieselSectionListState.value[index].accepted.data?.toDoubleOrNull()
                val delivery = dieselSectionListState.value[index].delivery.data?.toDoubleOrNull()
                val refuel = inputValue?.toDoubleOrNull()

                val result = CalculationEnergy.getTotalFuelConsumption(accepted, delivery, refuel)
                result?.let {
                    if (it < 0) {
                        updateDieselSection(index) { copy(errorMessage = "Не хватает экипировки") }
                        return false
                    }
                }
                true
            }

            DieselSectionType.REFUEL_COEFFICIENT -> {
                val coefficient = inputValue?.toDoubleOrNull()
                coefficient?.let {
                    if (it > 1) {
                        updateDieselSection(index) { copy(errorMessage = "Коэффициент больше 1.0") }
                        return false
                    }
                }
                true
            }
        }
        return true
    }

    fun saveCoefficient(coefficient: String?) {
        viewModelScope.launch {
            saveCoefficientJob?.cancel()
            val double = coefficient?.toDoubleOrNull()
            double?.let {
                settingsUseCase.setDieselCoefficient(double).collect {}
            }
        }
    }

    fun changeExpandedMenu(expanded: Boolean) {
        _uiState.update { it.copy(isExpandedDropDownMenuSeries = expanded) }
    }


    fun onChangedDropDownContent(content: String) {
        if (content.isEmpty()) {
            mutableSeriesList.addAllOrSkip(seriesList.value)
        } else {
            val newSeriesList =
                seriesList.value
                    .filter { it.startsWith(prefix = content, ignoreCase = true) }
                    .filterNot { it == content }
            // Список - одним батчем и одно раскрытие меню: пообновлению на каждый элемент
            // ввод серии давал шторм рекомпозиций.
            mutableSeriesList.clear()
            mutableSeriesList.addAll(newSeriesList)
            if (newSeriesList.isNotEmpty()) changeExpandedMenu(true)
        }
    }

    fun removeSeries(series: String) {
        viewModelScope.launch {
            dropDownSeriesList.remove(series)
            _seriesList.update { list ->
                list.removeAll { it.equals(series, ignoreCase = true) }
                list
            }
            // Удаляем только предложение автодополнения. Запись справочника
            // (LocomotiveSeries) остаётся, чтобы не потерять нормы/нумерацию.
            settingsUseCase.removeLocomotiveSeries(series)
            changesHave()
        }
    }

    fun saveLoco() {
        saveLocoJob?.cancel()
        saveLocoJob = viewModelScope.launch(Dispatchers.IO) {
            _currentLoco.value?.let { loco ->
                val updatedLoco = loco.copy(
                    dieselSectionList = _dieselSectionListState.value.map { state ->
                        SectionDiesel(
                            sectionId = state.sectionId,
                            acceptedFuel = state.accepted.data?.toDoubleOrNull(),
                            deliveryFuel = state.delivery.data?.toDoubleOrNull(),
                            coefficient = state.coefficient.data?.toDoubleOrNull(),
                            fuelSupply = state.refuel.data?.toDoubleOrNull(),
                            fuelSupplyInKilo = state.refuelInKilo.data?.toDoubleOrNull(),
                            coefficientSupply = state.refuelCoefficient.data?.toDoubleOrNull(),
                        )
                    }.toMutableStateList(),

                    electricSectionList = _electricSectionListState.value.map { state ->
                        SectionElectric(
                            sectionId = state.sectionId,
                            acceptedEnergy = state.accepted.data?.toDoubleOrNull(),
                            deliveryEnergy = state.delivery.data?.toDoubleOrNull(),
                            acceptedRecovery = state.recoveryAccepted.data?.toDoubleOrNull(),
                            deliveryRecovery = state.recoveryDelivery.data?.toDoubleOrNull(),
                            acceptedEnergyOtherCurrent = state.accepted2.data?.toDoubleOrNull(),
                            deliveryEnergyOtherCurrent = state.delivery2.data?.toDoubleOrNull(),
                            acceptedRecoveryOtherCurrent = state.recoveryAccepted2.data?.toDoubleOrNull(),
                            deliveryRecoveryOtherCurrent = state.recoveryDelivery2.data?.toDoubleOrNull(),
                        )
                    }.toMutableList()
                )
                // Серию в список подсказок (`locomotiveSeriesList`) здесь не добавляем: автосохранение
                // срабатывает через 500 мс после каждого изменения, и при наборе туда попадали бы
                // промежуточные значения («В», «ВЛ», «ВЛ8»). Добавляет onCleared() — при уходе с экрана.
                saveSectionNumberingForExistingSeries(updatedLoco.series)
                syncPermanentLocoSetting()
                locomotiveUseCase.saveLocomotive(updatedLoco).collect { result ->
                    Log.d("zzz", "save loco result $result")
                    _uiState.update { it.copy(saveLocoState = result) }
                }
            }
        }
    }

    fun resetSaveState() {
        _uiState.update { it.copy(saveLocoState = ResultState.Loading()) }
    }

    private fun changesHave() {
        if (!_uiState.value.changesHaveState) {
            _uiState.update { it.copy(changesHaveState = true) }
        }
        triggerAutoSave()
    }

    private fun triggerAutoSave() {
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(500)
            saveLoco()
        }
    }

    /**
     * Пустой ли локомотив: нет серии/номера, времён приёмки/сдачи, станций, норм,
     * счётчиков и данных ни в одной секции. Новая форма всегда содержит одну секцию
     * по умолчанию (с подставленным коэффициентом) — сам по себе коэффициент вводом
     * не считается, поэтому используем isDieselSectionEmpty/isElectricSectionEmpty.
     * Нужно, чтобы не сохранять абсолютно пустой объект, если форму нового локомотива
     * открыли и закрыли без ввода.
     */
    private fun isLocoEmpty(loco: Locomotive): Boolean {
        val sectionsEmpty = _dieselSectionListState.value.all { isDieselSectionEmpty(it) } &&
                _electricSectionListState.value.all { isElectricSectionEmpty(it) }
        return loco.series.isNullOrBlank() &&
                loco.number.isNullOrBlank() &&
                loco.timeStartOfAcceptance == null &&
                loco.timeEndOfAcceptance == null &&
                loco.timeStartOfDelivery == null &&
                loco.timeEndOfDelivery == null &&
                loco.timeBarrierOut == null &&
                loco.timeBarrierIn == null &&
                loco.acceptanceStationId == null &&
                loco.deliveryStationId == null &&
                (loco.normaElectricCurrent1 ?: 0.0) == 0.0 &&
                (loco.normaElectricCurrent2 ?: 0.0) == 0.0 &&
                loco.normaDiesel.isNullOrBlank() &&
                (loco.heatingCounterAccepted ?: 0.0) == 0.0 &&
                (loco.heatingCounterDelivery ?: 0.0) == 0.0 &&
                (loco.auxiliaryCounterAccepted ?: 0.0) == 0.0 &&
                (loco.auxiliaryCounterDelivery ?: 0.0) == 0.0 &&
                sectionsEmpty
    }

    override fun onCleared() {
        autoSaveJob?.cancel()
        saveLocoJob?.cancel()
        // Гарантированное сохранение при уходе с экрана (NonCancellable —
        // save завершится даже после того, как ViewModel уже очищена)
        CoroutineScope(NonCancellable + Dispatchers.IO).launch {
            _currentLoco.value?.let { loco ->
                // Не сохраняем абсолютно пустой новый объект (форма открыта и закрыта
                // без ввода). Существующий локомотив сохраняем всегда.
                if (isNewLoco && isLocoEmpty(loco)) return@let
                val updatedLoco = loco.copy(
                    dieselSectionList = _dieselSectionListState.value.map { state ->
                        SectionDiesel(
                            sectionId = state.sectionId,
                            acceptedFuel = state.accepted.data?.toDoubleOrNull(),
                            deliveryFuel = state.delivery.data?.toDoubleOrNull(),
                            coefficient = state.coefficient.data?.toDoubleOrNull(),
                            fuelSupply = state.refuel.data?.toDoubleOrNull(),
                            fuelSupplyInKilo = state.refuelInKilo.data?.toDoubleOrNull(),
                            coefficientSupply = state.refuelCoefficient.data?.toDoubleOrNull(),
                        )
                    }.toMutableStateList(),
                    electricSectionList = _electricSectionListState.value.map { state ->
                        SectionElectric(
                            sectionId = state.sectionId,
                            acceptedEnergy = state.accepted.data?.toDoubleOrNull(),
                            deliveryEnergy = state.delivery.data?.toDoubleOrNull(),
                            acceptedRecovery = state.recoveryAccepted.data?.toDoubleOrNull(),
                            deliveryRecovery = state.recoveryDelivery.data?.toDoubleOrNull(),
                            acceptedEnergyOtherCurrent = state.accepted2.data?.toDoubleOrNull(),
                            deliveryEnergyOtherCurrent = state.delivery2.data?.toDoubleOrNull(),
                            acceptedRecoveryOtherCurrent = state.recoveryAccepted2.data?.toDoubleOrNull(),
                            deliveryRecoveryOtherCurrent = state.recoveryDelivery2.data?.toDoubleOrNull(),
                        )
                    }.toMutableList()
                )
                updatedLoco.series?.let { series ->
                    settingsUseCase.setLocomotiveSeries(series)
                }
                saveSectionNumberingForExistingSeries(updatedLoco.series)
                if (_uiState.value.isPermanentLoco) {
                    // NonCancellable-контекст: список постоянных переживает
                    // очистку VM. Пустую серию не сохраняем (защита от пустых
                    // данных): выбранный убирается.
                    try {
                        val current = settingsUseCase.getUserSetting().permanentLocos
                        val list = if (updatedLoco.series.isNullOrBlank()) {
                            current.filterNot { it.selected }
                        } else {
                            val series = updatedLoco.series?.trim().orEmpty()
                            current.updateSelected(series, updatedLoco.number)
                        }
                        settingsUseCase.setPermanentLocos(list).collect {}
                        sharedPreferenceStorage.setSettingsSyncPending(true)
                    } catch (e: Exception) {
                        // Non-critical
                    }
                }
                locomotiveUseCase.saveLocomotive(updatedLoco).collect {}
            }
        }
        super.onCleared()
    }
}
