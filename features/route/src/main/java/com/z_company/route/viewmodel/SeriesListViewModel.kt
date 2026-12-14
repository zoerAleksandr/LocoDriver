package com.z_company.route.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.domain.entities.setting.selectLoco
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.use_cases.SettingsUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class SeriesListViewModel : ViewModel(), KoinComponent {
    private val repository: LocomotiveSeriesRepository by inject()
    private val settingsUseCase: SettingsUseCase by inject()
    private val sharedPreferenceStorage: SharedPreferencesRepositories by inject()

    private val _series = MutableStateFlow<List<LocomotiveSeries>>(emptyList())
    val seriesFlow = _series.asStateFlow()

    /** Постоянные локомотивы: выбранный подставляется в новые маршруты. */
    private val _permanentLocos = MutableStateFlow<List<PermanentLoco>>(emptyList())
    val permanentLocos = _permanentLocos.asStateFlow()

    val electricSeries get() = _series.value.filter { it.type == LocoType.ELECTRIC }
    val dieselSeries get() = _series.value.filter { it.type == LocoType.DIESEL }

    init {
        repository.getAllFlow()
            .onEach { _series.value = it }
            .launchIn(viewModelScope)
        settingsUseCase.getUserSettingFlow()
            .onEach { _permanentLocos.value = it.permanentLocos }
            .launchIn(viewModelScope)
    }

    /** Добавить постоянный локомотив и сделать его выбранным.
     *  Пустая серия не сохраняется (защита от пустых данных). */
    fun addPermanent(series: String, number: String) {
        val trimmed = series.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val current = settingsUseCase.getUserSetting().permanentLocos
            settingsUseCase.setPermanentLocos(
                current.selectLoco(trimmed, number.trim().ifEmpty { null })
            ).collect {}
            sharedPreferenceStorage.setSettingsSyncPending(true)
        }
    }

    /** Быстро выбрать другой локомотив из списка постоянных. */
    fun selectPermanent(item: PermanentLoco) {
        viewModelScope.launch {
            val current = settingsUseCase.getUserSetting().permanentLocos
            settingsUseCase.setPermanentLocos(
                current.selectLoco(item.series, item.number)
            ).collect {}
            sharedPreferenceStorage.setSettingsSyncPending(true)
        }
    }

    /** Убрать из списка; удаление выбранного снимает подстановку. */
    fun removePermanent(item: PermanentLoco) {
        viewModelScope.launch {
            val current = settingsUseCase.getUserSetting().permanentLocos
            settingsUseCase.setPermanentLocos(
                current.filterNot { it.sameLoco(item.series, item.number) }
            ).collect {}
            sharedPreferenceStorage.setSettingsSyncPending(true)
        }
    }

    fun delete(series: LocomotiveSeries) {
        viewModelScope.launch {
            val updated = _series.value.filter { it.seriesId != series.seriesId }
            repository.replaceAll(updated).collect {}
        }
    }
}
