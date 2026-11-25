package com.z_company.loco_driver.di

import com.z_company.loco_driver.viewmodel.MainViewModel
import com.z_company.route.viewmodel.all_route_view_model.AllRouteViewModel
import com.z_company.route.viewmodel.FormViewModel
import com.z_company.route.viewmodel.home_view_model.HomeViewModel
import com.z_company.route.viewmodel.LocoFormViewModel
import com.z_company.route.viewmodel.OtherWorkFormViewModel
import com.z_company.route.viewmodel.PassengerFormViewModel
import com.z_company.route.viewmodel.PdfViewModel
import com.z_company.route.viewmodel.ProfileViewModel
import com.z_company.route.viewmodel.PurchasesViewModel
import com.z_company.route.viewmodel.SubscriptionNoticesViewModel
import com.z_company.route.viewmodel.PullToSyncViewModel
import com.z_company.route.viewmodel.SalaryCalculationViewModel
import com.z_company.route.viewmodel.SearchViewModel
import com.z_company.route.viewmodel.SettingSalaryViewModel
import com.z_company.route.viewmodel.NormMonthViewModel
import com.z_company.route.viewmodel.SettingsViewModel
import com.z_company.route.viewmodel.SeriesListViewModel
import com.z_company.route.viewmodel.SeriesEditorViewModel
import com.z_company.route.viewmodel.StationNormListViewModel
import com.z_company.route.viewmodel.StationNormEditorViewModel
import com.z_company.route.viewmodel.PartnerListViewModel
import com.z_company.route.viewmodel.PartnerEditorViewModel
import com.z_company.route.viewmodel.PartnerPickerViewModel
import com.z_company.route.viewmodel.TrainFormViewModel
import com.z_company.route.viewmodel.TrashViewModel
import org.koin.android.ext.koin.androidApplication
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module

val viewModelModule = module {
    viewModel {(routeId: String, isCopy: Boolean) ->
        FormViewModel(application = androidApplication(), routeId = routeId,  isCopy = isCopy)
    }
    viewModel { HomeViewModel() }
    viewModel { SettingsViewModel() }
    viewModel { NormMonthViewModel() }
    viewModel { MainViewModel() }
    viewModel { (locoId: String?, basicId: String) ->
        LocoFormViewModel(locoId = locoId, basicId = basicId)
    }
    viewModel { (trainId: String?, basicId: String) ->
        TrainFormViewModel(trainId = trainId, basicId = basicId)
    }
    viewModel { (passengerId: String?, basicId: String) ->
        PassengerFormViewModel(passengerId = passengerId, basicId = basicId)
    }
    viewModel { (otherWorkId: String?, basicId: String) ->
        OtherWorkFormViewModel(otherWorkId = otherWorkId, basicId = basicId)
    }
    viewModel { SearchViewModel() }
    viewModel { PurchasesViewModel() }
    viewModel { SubscriptionNoticesViewModel() }
    viewModel { PullToSyncViewModel() }
    // Раньше createdAtStart = true: init (и всё дерево зависимостей: БД, репозитории)
    // выполнялся прямо в startKoin на главном потоке до первого кадра. Теперь создаётся
    // в фоне сразу после старта (см. StartApp.warmUpSingletons).
    single { SalaryCalculationViewModel() }
    viewModel { SettingSalaryViewModel() }
    viewModel { AllRouteViewModel(androidApplication()) }
    viewModel { ProfileViewModel() }
    single { PdfViewModel(androidApplication()) }
    viewModel { SeriesListViewModel() }
    viewModel { StationNormListViewModel() }
    viewModel { (id: String?, name: String?) -> SeriesEditorViewModel(id, name) }
    viewModel { (id: String?, name: String?) -> StationNormEditorViewModel(id, name) }
    viewModel { PartnerListViewModel() }
    viewModel { com.z_company.route.viewmodel.TrackHistoryViewModel() }
    viewModel { com.z_company.route.viewmodel.OfflineSectionsViewModel(get(), androidApplication(), get()) }
    viewModel { TrashViewModel() }
    viewModel { (partnerId: String?) -> PartnerEditorViewModel(partnerId) }
    viewModel { (basicId: String) -> PartnerPickerViewModel(basicId) }
}
