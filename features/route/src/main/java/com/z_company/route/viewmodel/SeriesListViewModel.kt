package com.z_company.route.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.LocoType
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

    /** Постоянный локомотив (серия обязательна, номер — нет; пусто — не задан). */
    private val _permanentSeries = MutableStateFlow("")
    val permanentSeries = _permanentSeries.asStateFlow()
    private val _permanentNumber = MutableStateFlow("")
    val permanentNumber = _permanentNumber.asStateFlow()

    val electricSeries get() = _series.value.filter { it.type == LocoType.ELECTRIC }
    val dieselSeries get() = _series.value.filter { it.type == LocoType.DIESEL }

    init {
        repository.getAllFlow()
            .onEach { _series.value = it }
            .launchIn(viewModelScope)
        settingsUseCase.getUserSettingFlow()
            .onEach {
                _permanentSeries.value = it.permanentLocoSeries.orEmpty()
                _permanentNumber.value = it.permanentLocoNumber.orEmpty()
            }
            .launchIn(viewModelScope)
    }

    /** Сохранить постоянный локомотив. Пустая серия не сохраняется (no-op). */
    fun savePermanent(series: String, number: String) {
        val trimmed = series.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            settingsUseCase.setPermanentLoco(trimmed, number.trim()).collect {}
            sharedPreferenceStorage.setSettingsSyncPending(true)
        }
    }

    fun clearPermanent() {
        viewModelScope.launch {
            settingsUseCase.setPermanentLoco(null, null).collect {}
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
