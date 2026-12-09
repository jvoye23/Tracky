package com.jvcs.tracky.features.auth.presentation.emailverification

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.jvcs.tracky.core.domain.auth.FakeAuthService
import com.jvcs.tracky.core.domain.util.DataError
import com.jvcs.tracky.core.domain.util.Result
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

internal class EmailVerificationViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val authService = FakeAuthService()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun anUnknownUsedOrExpiredLinkShowsTheFailureState() =
        runTest(dispatcher) {
            // INVALID_VERIFICATION_TOKEN, VERIFICATION_TOKEN_ALREADY_USED and VERIFICATION_TOKEN_EXPIRED.
            authService.verifyEmailResult = Result.Error(DataError.Remote.LINK_TOKEN_INVALID)
            val viewModel = EmailVerificationViewModel(authService, token = "token")

            backgroundScope.launch { viewModel.state.collect {} }
            advanceUntilIdle()

            assertThat(viewModel.state.value.hasFailed).isTrue()
            assertThat(viewModel.state.value.isVerified).isFalse()
            assertThat(viewModel.state.value.isVerifying).isFalse()
        }

    @Test
    fun aValidLinkVerifies() =
        runTest(dispatcher) {
            val viewModel = EmailVerificationViewModel(authService, token = "token")

            backgroundScope.launch { viewModel.state.collect {} }
            advanceUntilIdle()

            assertThat(viewModel.state.value.isVerified).isTrue()
            assertThat(viewModel.state.value.hasFailed).isFalse()
        }
}
