@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.z_company.route.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.brake.SeriesPassportField
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.norma_time.SectionNumberingType
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.util.generateId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

// Четыре нормы на серию: приёмка/сдача × «После отстоя»/«Из рук в руки».
enum class SeriesNormField {
    ACCEPTANCE_PARKING, DELIVERY_PARKING, ACCEPTANCE_HAND, DELIVERY_HAND
}

data class SeriesEditorState(
    val seriesId: String? = null,
    val name: String = "",
    val type: LocoType = LocoType.ELECTRIC,
    val sectionNumberingType: SectionNumberingType = SectionNumberingType.NUMERIC,
    // «После отстоя без бригады» (вариант по умолчанию)
    val acceptanceDurationMin: Int? = null,
    val deliveryDurationMin: Int? = null,
    // «Из рук в руки»
    val acceptanceHandToHandMin: Int? = null,
    val deliveryHandToHandMin: Int? = null,
    // Данные локомотива. Для новой серии (или имени без записи) сюда подставляются значения по умолчанию из каталога.
    val sectionCount: Int? = null,
    val weightT: Double? = null,
    val axleCount: Int? = null,
    val axleLoadTf: Double? = null,
    val brakeVolumeL: Int? = null,
    /** Длина локомотива целиком (все секции, по осям автосцепок), м - для длины поезда на профиле. */
    val lengthM: Int? = null,
    /** Пользователь менял данные локомотива сам: пока false, при смене названия подставляются значения по умолчанию. */
    val brakeEdited: Boolean = false,
    /** Серия ещё не сохранена в справочнике (новая или «старая» — только имя в locomotiveSeriesList). */
    val isNewRecord: Boolean = true,
    val saved: Boolean = false,
    val deleted: Boolean = false,
) {
    fun valueOf(field: SeriesNormField): Int? = when (field) {
        SeriesNormField.ACCEPTANCE_PARKING -> acceptanceDurationMin
        SeriesNormField.DELIVERY_PARKING -> deliveryDurationMin
        SeriesNormField.ACCEPTANCE_HAND -> acceptanceHandToHandMin
        SeriesNormField.DELIVERY_HAND -> deliveryHandToHandMin
    }
}

class SeriesEditorViewModel(
    private val seriesId: String?,
    initialName: String? = null,
) : ViewModel(), KoinComponent {
    private val repository: LocomotiveSeriesRepository by inject()
    private val settingsUseCase: SettingsUseCase by inject()

    // Generate ID once — prevents duplicates on autosave for new series
    private val persistentId: String = seriesId ?: generateId()

    private val _state = MutableStateFlow(
        // Для «старой» серии (только имя в locomotiveSeriesList, без норм) открываем
        // редактор с заполненным названием — пользователь дозадаёт приёмку/сдачу.
        SeriesEditorState(seriesId = persistentId, name = initialName?.trim().orEmpty()).withBrakeDefaults()
    )
    val state = _state.asStateFlow()

    init {
        if (seriesId != null) {
            viewModelScope.launch {
                val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { repository.getAll() }.getOrDefault(emptyList())
                }.find { it.seriesId == seriesId }
                found?.let { s0 ->
                    // Запись без секций (пришла от старого клиента, ещё не дополнена) показываем со значениями по умолчанию.
                    val s = if (LocoSeriesDefaults.needsDefaults(s0)) with(LocoSeriesDefaults) { s0.withDefaults() } else s0
                    _state.update {
                        it.copy(
                            sectionCount = s.sectionCount,
                            weightT = s.weightT,
                            axleCount = s.axleCount,
                            axleLoadTf = s.axleLoadTf,
                            brakeVolumeL = s.brakeVolumeL,
                            lengthM = s.lengthM,
                            brakeEdited = !LocoSeriesDefaults.needsDefaults(s0),
                            isNewRecord = false,
                            seriesId = s.seriesId,
                            name = s.name,
                            type = s.type,
                            sectionNumberingType = s.sectionNumberingType,
                            // 0 из старых данных трактуем как «не задано» (прочерк).
                            acceptanceDurationMin = s.acceptanceDurationMin?.takeIf { it > 0 },
                            deliveryDurationMin = s.deliveryDurationMin?.takeIf { it > 0 },
                            acceptanceHandToHandMin = s.acceptanceHandToHandMin?.takeIf { it > 0 },
                            deliveryHandToHandMin = s.deliveryHandToHandMin?.takeIf { it > 0 },
                        )
                    }
                }
            }
        }
    }

    fun setName(value: String) = _state.update {
        val next = it.copy(name = value)
        if (it.isNewRecord && !it.brakeEdited) next.withBrakeDefaults() else next
    }

    /** Подставляет значения по умолчанию для названия серии; вызывать только пока пользователь данные не менял. */
    private fun SeriesEditorState.withBrakeDefaults(): SeriesEditorState {
        val d = LocoSeriesDefaults.forSeries(name)
        return copy(
            sectionCount = d.sectionCount,
            weightT = d.weightT,
            axleCount = d.axleCount,
            axleLoadTf = d.axleLoadTf,
            brakeVolumeL = d.brakeVolumeL,
            lengthM = d.lengthM,
        )
    }

    /** Ввод значения данных локомотива: пустая строка — «не задано» (для секций — значение по умолчанию). */
    fun setBrakeField(field: SeriesPassportField, text: String) {
        val number = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        _state.update {
            val edited = it.copy(brakeEdited = true)
            when (field) {
                SeriesPassportField.SECTIONS ->
                    edited.copy(sectionCount = number?.toInt()?.coerceIn(1, 9) ?: LocoSeriesDefaults.sectionCountFor(it.name))
                SeriesPassportField.WEIGHT -> edited.copy(weightT = number)
                SeriesPassportField.AXLES -> edited.copy(axleCount = number?.toInt()?.coerceAtMost(99))
                SeriesPassportField.AXLE_LOAD -> edited.copy(axleLoadTf = number)
                SeriesPassportField.VOLUME -> edited.copy(brakeVolumeL = number?.toInt()?.coerceAtMost(9999))
            }
        }
        save()
    }

    /** Длина локомотива, м: пустая строка - «не задано» (каталог при смене названия снова подставит своё, пока данные не менялись). */
    fun setLengthM(text: String) {
        val meters = text.trim().toIntOrNull()?.takeIf { it in 1..1000 }
        _state.update {
            it.copy(brakeEdited = true, lengthM = meters ?: LocoSeriesDefaults.forSeries(it.name).lengthM)
        }
        save()
    }
    fun setType(value: LocoType) = _state.update { it.copy(type = value) }
    fun setSectionNumberingType(value: SectionNumberingType) {
        _state.update { it.copy(sectionNumberingType = value) }
        save()
    }

    private fun SeriesEditorState.withValue(field: SeriesNormField, value: Int?): SeriesEditorState =
        when (field) {
            SeriesNormField.ACCEPTANCE_PARKING -> copy(acceptanceDurationMin = value)
            SeriesNormField.DELIVERY_PARKING -> copy(deliveryDurationMin = value)
            SeriesNormField.ACCEPTANCE_HAND -> copy(acceptanceHandToHandMin = value)
            SeriesNormField.DELIVERY_HAND -> copy(deliveryHandToHandMin = value)
        }

    fun increment(field: SeriesNormField) {
        _state.update {
            it.withValue(field, ((it.valueOf(field) ?: 0) + 1).coerceAtMost(240))
        }
        save()
    }

    fun decrement(field: SeriesNormField) {
        _state.update {
            val cur = it.valueOf(field)
            // 0 = «не задано» (прочерк, не считается нормой) — храним null, а не 0.
            if (cur == null || cur <= 0) it else it.withValue(field, (cur - 1).takeIf { v -> v > 0 })
        }
        save()
    }

    fun setField(field: SeriesNormField, value: Int) {
        _state.update {
            // 0 трактуем как «не задано» → null (иначе серия попадёт в список «с нормами»).
            it.withValue(field, value.coerceIn(0, 240).takeIf { v -> v > 0 })
        }
        save()
    }

    /** Autosave — silent, does NOT set saved = true (no navigation side-effect). */
    fun save() {
        viewModelScope.launch { persistRecord() }
    }

    /**
     * Финальное сохранение при выходе («Готово»/назад): дописывает запись норм
     * и регистрирует имя в справочнике настроек (locomotiveSeriesList), чтобы
     * серия появилась в выпадающих списках при заполнении полей локомотива.
     *
     * Регистрацию имени делаем ТОЛЬКО здесь (не в autosave), иначе debounce во
     * время набора успел бы добавить в справочник частичные имена-мусор.
     */
    fun commit() {
        val name = _state.value.name.trim()
        if (name.isBlank()) return
        viewModelScope.launch { persistRecord() }
        // Отдельная корутина: setLocomotiveSeries в конце вызывает this.cancel().
        viewModelScope.launch { settingsUseCase.setLocomotiveSeries(name) }
    }

    private suspend fun persistRecord() {
        val s = _state.value
        if (s.name.isBlank()) return
        val hasNorm = s.acceptanceDurationMin != null || s.deliveryDurationMin != null ||
            s.acceptanceHandToHandMin != null || s.deliveryHandToHandMin != null ||
            s.sectionNumberingType != SectionNumberingType.NUMERIC || s.brakeEdited
        // Чтение и запись справочника - вне главного потока.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val all = repository.getAll().toMutableList()
            val idx = all.indexOfFirst { it.seriesId == persistentId }
            // Не создаём новую запись без норм: иначе «старая» серия (только имя в
            // locomotiveSeriesList), открытая и закрытая без ввода, сохранилась бы
            // как серия и «переехала» бы из раздела «без норм» наверх.
            if (idx < 0 && !hasNorm) return@withContext
            val updated = LocomotiveSeries(
                seriesId = persistentId,
                name = s.name.trim(),
                type = s.type,
                acceptanceDurationMin = s.acceptanceDurationMin,
                deliveryDurationMin = s.deliveryDurationMin,
                acceptanceHandToHandMin = s.acceptanceHandToHandMin,
                deliveryHandToHandMin = s.deliveryHandToHandMin,
                sectionNumberingType = s.sectionNumberingType,
                brakeVolumeL = s.brakeVolumeL,
                axleCount = s.axleCount,
                axleLoadTf = s.axleLoadTf,
                weightT = s.weightT,
                sectionCount = s.sectionCount,
                lengthM = s.lengthM,
            )
            if (idx >= 0) all[idx] = updated else all.add(updated)
            repository.replaceAll(all).collect {}
        }
    }

    fun delete() {
        val sid = _state.value.seriesId ?: return
        val name = _state.value.name.trim()
        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val updated = repository.getAll().filter { it.seriesId != sid }
                repository.replaceAll(updated).collect {}
            }
            // Ставим deleted ДО removeLocomotiveSeries: тот в конце вызывает
            // this.cancel(), и отмена прервала бы корутину раньше, чем выставится
            // флаг (из-за чего экран не перенаправлялся к списку).
            _state.update { it.copy(deleted = true) }
        }
        // Серия в справочнике = запись норм (LocomotiveSeries) ∪ имя в
        // settings.locomotiveSeriesList. Отдельная корутина — из-за this.cancel().
        if (name.isNotBlank()) {
            viewModelScope.launch { settingsUseCase.removeLocomotiveSeries(name) }
        }
    }
}
