package com.z_company.route.viewmodel

import com.z_company.domain.entities.route.Locomotive

enum class ChildEntityType { LOCOMOTIVE, TRAIN, PASSENGER, OTHER_WORK }

sealed class FormScreenEvent {
    object ActivatedFavoriteRoute: FormScreenEvent()
    object DeactivatedFavoriteRoute: FormScreenEvent()
    object RouteSaved: FormScreenEvent()
    data class NavigateToChildForm(val basicId: String, val entityType: ChildEntityType) : FormScreenEvent()
    /** Открыть существующий локомотив (после гарантированного сохранения маршрута). */
    data class NavigateToLocoForm(val locomotive: Locomotive) : FormScreenEvent()
    /** Открыть экран выбора напарников (мультивыбор из справочника). */
    data class NavigateToPartnerPicker(val basicId: String) : FormScreenEvent()
}
