package com.jvcs.tracky.core.data.auth

import com.jvcs.tracky.core.data.dto.AuthInfoDto
import com.jvcs.tracky.core.data.dto.requests.EmailRequest
import com.jvcs.tracky.core.data.dto.requests.LoginRequest
import com.jvcs.tracky.core.data.dto.requests.RefreshRequest
import com.jvcs.tracky.core.data.dto.requests.RegisterRequest
import com.jvcs.tracky.core.data.dto.requests.ResetPasswordRequest
import com.jvcs.tracky.core.data.dto.requests.SocialLoginRequest
import com.jvcs.tracky.core.data.mappers.toDomain
import com.jvcs.tracky.core.data.networking.API_PREFIX
import com.jvcs.tracky.core.data.networking.get
import com.jvcs.tracky.core.data.networking.post
import com.jvcs.tracky.core.domain.auth.AuthInfo
import com.jvcs.tracky.core.domain.auth.AuthService
import com.jvcs.tracky.core.domain.identity.AppUserIdStore
import com.jvcs.tracky.core.domain.util.DataError
import com.jvcs.tracky.core.domain.util.EmptyResult
import com.jvcs.tracky.core.domain.util.Result
import com.jvcs.tracky.core.domain.util.map
import com.jvcs.tracky.core.domain.util.onSuccess
import io.ktor.client.HttpClient
import io.ktor.client.plugins.auth.authProviders
import io.ktor.client.plugins.auth.providers.BearerAuthProvider

class KtorAuthService(private val httpClient: HttpClient, private val appUserIdStore: AppUserIdStore) : AuthService {

    override fun clearTokenCache() {
        httpClient.authProviders
            .filterIsInstance<BearerAuthProvider>()
            .firstOrNull()
            ?.clearToken()
    }

    override suspend fun login(email: String, password: String): Result<AuthInfo, DataError.Remote> =
        httpClient
            .post<LoginRequest, AuthInfoDto>(
                route = "$API_PREFIX/auth/login",
                body = LoginRequest(email = email, password = password),
            ).map { it.toDomain() }
            .onSuccess { clearTokenCache() }

    override suspend fun register(
        email: String,
        name: String,
        password: String,
    ): Result<AuthInfo, DataError.Remote> =
        httpClient
            .post<RegisterRequest, AuthInfoDto>(
                route = "$API_PREFIX/auth/register",
                body =
                    RegisterRequest(
                        id = appUserIdStore.get(),
                        email = email,
                        username = name,
                        password = password,
                    ),
            ).map { it.toDomain() }
            .onSuccess { clearTokenCache() }

    override suspend fun loginWithGoogle(idToken: String): Result<AuthInfo, DataError.Remote> =
        httpClient
            .post<SocialLoginRequest, AuthInfoDto>(
                route = "$API_PREFIX/auth/google",
                body = SocialLoginRequest(idToken = idToken, id = appUserIdStore.get()),
            ).map { it.toDomain() }
            .onSuccess { clearTokenCache() }

    override suspend fun loginWithApple(idToken: String): Result<AuthInfo, DataError.Remote> =
        httpClient
            .post<SocialLoginRequest, AuthInfoDto>(
                route = "$API_PREFIX/auth/apple",
                body = SocialLoginRequest(idToken = idToken, id = appUserIdStore.get()),
            ).map { it.toDomain() }
            .onSuccess { clearTokenCache() }

    override suspend fun resendVerificationEmail(email: String): EmptyResult<DataError.Remote> =
        httpClient.post<EmailRequest, Unit>(
            route = "$API_PREFIX/auth/resend-verification",
            body = EmailRequest(email),
        )

    override suspend fun verifyEmail(token: String): EmptyResult<DataError.Remote> =
        httpClient.get(
            route = "$API_PREFIX/auth/verify",
            queryParams = mapOf("token" to token),
        )

    override suspend fun forgotPassword(email: String): EmptyResult<DataError.Remote> =
        httpClient.post<EmailRequest, Unit>(
            route = "$API_PREFIX/auth/forgot-password",
            body = EmailRequest(email),
        )

    override suspend fun resetPassword(newPassword: String, token: String): EmptyResult<DataError.Remote> =
        httpClient.post<ResetPasswordRequest, Unit>(
            route = "$API_PREFIX/auth/reset-password",
            body = ResetPasswordRequest(newPassword = newPassword, token = token),
        )

    override suspend fun logout(refreshToken: String): EmptyResult<DataError.Remote> =
        httpClient.post<RefreshRequest, Unit>(
            route = "$API_PREFIX/auth/logout",
            body = RefreshRequest(refreshToken),
        )
}
