package com.z_company.route.navigation

import com.z_company.core.ui.perf.ScreenOpenTrace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.z_company.domain.navigation.Router
import com.z_company.route.ui.ProfileScreen
import com.z_company.route.viewmodel.ProfileViewModel
import com.z_company.route.viewmodel.PullToSyncViewModel
import com.z_company.route.viewmodel.TrashViewModel

/** Открывает штатный экран аккаунта из вложенных экранов, включая карту и профиль пути. */
val LocalOpenAccountProfile = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
fun ProfileDestination(
    router: Router
){
    ScreenOpenTrace("profile")
    val viewModel: ProfileViewModel = viewModel()
    val pullToSyncViewModel: PullToSyncViewModel = viewModel()
    val trashViewModel: TrashViewModel = viewModel()
    val pullToSyncState by pullToSyncViewModel.uiState.collectAsState()
    val showPurchasesScreen = rememberShowPurchasesScreen(router)
    ProfileScreen(
        viewModel = viewModel,
        trashViewModel = trashViewModel,
        onBillingClick = showPurchasesScreen,
        onOpenTrackHistory = router::showTrackHistory,
        onOpenOfflineSections = router::showOfflineSections,
        onOpenMyCertificates = router::showMyCertificates,
        onOpenDataPrivacy = router::showDataPrivacy,
        isPullRefreshing = pullToSyncState.isRefreshing,
        onPullRefresh = { pullToSyncViewModel.refresh(viewModel::refresh) },
        pullSyncMessage = pullToSyncState.message,
        onPullSyncMessageShown = pullToSyncViewModel::consumeMessage,
//        onLogOut = router::showSignIn,
    )
}
