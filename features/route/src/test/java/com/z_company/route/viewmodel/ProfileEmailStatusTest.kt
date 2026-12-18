package com.z_company.route.viewmodel

import com.z_company.core.ErrorEntity
import com.z_company.core.ResultState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

class ProfileEmailStatusTest {
    @Test fun loading_showsStatusInEmailRow() {
        assertEquals(ProfileEmailStatus.LOADING, ProfileUiState().emailStatus())
    }

    @Test fun success_noNetworkStatus() {
        assertNull(ProfileUiState(userDetailsState = ResultState.Success(null)).emailStatus())
    }

    @Test fun networkFailure_isDistinctFromServerFailure() {
        val state = ProfileUiState(userDetailsState = ResultState.Error(ErrorEntity()), sessionChecked = true)
        assertEquals(ProfileEmailStatus.UNAVAILABLE, state.emailStatus())
        assertEquals(ProfileEmailStatus.OFFLINE, state.copy(isProfileNetworkError = true).emailStatus())
    }

    @Test fun sessionGateDoesNotDependOnNetworkStatus() {
        assertFalse(ProfileUiState().sessionChecked)
        val state = ProfileUiState(sessionChecked = true, userDetailsState = ResultState.Loading())
        assertEquals(ProfileEmailStatus.LOADING, state.emailStatus())
    }

    @Test fun singleIndicatorStaysUntilBothRequestsFinish() {
        val settled = ProfileUiState(userDetailsState = ResultState.Success(null), vkUserState = ResultState.Success(null))
        val failed = ResultState.Error(ErrorEntity())
        assertFalse(settled.isAccountLoading())
        assertFalse(settled.copy(userDetailsState = failed, vkUserState = failed).isAccountLoading())
        assertTrue(settled.copy(userDetailsState = ResultState.Loading()).isAccountLoading())
        assertTrue(settled.copy(userDetailsState = failed, vkUserState = ResultState.Loading()).isAccountLoading())
        assertTrue(ProfileUiState().isAccountLoading())
    }

    @Test fun retryTargetsOnlyFailedRequests() {
        val done = ResultState.Success(null)
        val failed = ResultState.Error(ErrorEntity())
        val state = ProfileUiState(userDetailsState = done, vkUserState = done)
        assertFalse(state.accountRetryTargets().any)
        assertEquals(ProfileAccountRetryTargets(true, false), state.copy(userDetailsState = failed).accountRetryTargets())
        assertEquals(ProfileAccountRetryTargets(false, true), state.copy(vkUserState = failed).accountRetryTargets())
        assertEquals(ProfileAccountRetryTargets(true, true), state.copy(userDetailsState = failed, vkUserState = failed).accountRetryTargets())
    }
}
