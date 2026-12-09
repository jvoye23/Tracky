package com.jvcs.tracky.core.data.networking

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.jvcs.tracky.core.domain.auth.FakeSessionStorage
import com.jvcs.tracky.core.domain.auth.authInfo
import com.jvcs.tracky.core.domain.logging.FakeTrackyLogger
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test

/** The app's one HTTP client: it signs requests with the session and renews the session on a 401. */
class HttpClientFactoryTest {

    private val requests = mutableListOf<HttpRequestData>()

    private val refreshed =
        """{"accessToken":"new-access","refreshToken":"new-refresh",""" +
            """"user":{"id":"user-1","email":"user@example.com","username":"user","hasVerifiedEmail":true}}"""

    private fun client(
        sessionStorage: FakeSessionStorage,
        refreshStatus: HttpStatusCode = HttpStatusCode.OK,
        refreshBody: String = refreshed,
        refreshIsOffline: Boolean = false,
    ) = HttpClientFactory(FakeTrackyLogger(), sessionStorage).create(
        MockEngine { request ->
            requests += request
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when {
                request.url.encodedPath == "/api/v1/auth/refresh" -> {
                    if (refreshIsOffline) throw IOException("offline")
                    respond(refreshBody, refreshStatus, json)
                }

                request.headers[HttpHeaders.Authorization] == "Bearer new-access" -> {
                    respond(
                        "[]",
                        HttpStatusCode.OK,
                        json,
                    )
                }

                else -> {
                    respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, "Bearer"))
                }
            }
        },
    )

    private val HttpRequestData.bearer get() = headers[HttpHeaders.Authorization]

    @Test
    fun aRejectedTokenIsRenewedWithTheRefreshTokenAndTheRequestRetried() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            val response = client(session).get("https://tracky.test/api/v1/projects")

            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(requests.map { it.url.encodedPath to it.bearer }).containsExactly(
                "/api/v1/projects" to "Bearer old-access",
                "/api/v1/auth/refresh" to null,
                "/api/v1/projects" to "Bearer new-access",
            )
            assertThat(session.current?.accessToken).isEqualTo("new-access")
            assertThat(session.current?.refreshToken).isEqualTo("new-refresh")
        }

    @Test
    fun aRefreshTheServerRefusesEndsTheSession() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            val response =
                client(
                    session,
                    refreshStatus = HttpStatusCode.Unauthorized,
                ).get("https://tracky.test/api/v1/projects")

            assertThat(response.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(session.current).isNull()
        }

    @Test
    fun aRefreshTokenRejectedWithAProblemEndsTheSession() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            client(
                session,
                refreshStatus = HttpStatusCode.Unauthorized,
                refreshBody = problem(401, "INVALID_TOKEN"),
            ).get("https://tracky.test/api/v1/projects")

            assertThat(session.current).isNull()
        }

    @Test
    fun aRefreshRequestTheServerRefusesEndsTheSession() =
        runTest {
            // A 400 on refresh is about the request itself, so sending it again would never succeed.
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            client(
                session,
                refreshStatus = HttpStatusCode.BadRequest,
                refreshBody = problem(400, "VALIDATION_FAILED"),
            ).get("https://tracky.test/api/v1/projects")

            assertThat(session.current).isNull()
        }

    @Test
    fun aRateLimitedRefreshKeepsTheSession() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            val response =
                client(
                    session,
                    refreshStatus = HttpStatusCode.TooManyRequests,
                    refreshBody = problem(429, "RATE_LIMIT_EXCEEDED"),
                ).get("https://tracky.test/api/v1/projects")

            assertThat(response.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(session.current?.refreshToken).isEqualTo("old-refresh")
        }

    @Test
    fun aRefreshTheServerCannotAnswerKeepsTheSession() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            client(session, refreshStatus = HttpStatusCode.ServiceUnavailable, refreshBody = "")
                .get("https://tracky.test/api/v1/projects")

            assertThat(session.current?.refreshToken).isEqualTo("old-refresh")
        }

    @Test
    fun aRefreshWhileOfflineKeepsTheSession() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            runCatching { client(session, refreshIsOffline = true).get("https://tracky.test/api/v1/projects") }

            assertThat(session.current?.refreshToken).isEqualTo("old-refresh")
        }

    private fun problem(status: Int, code: String) =
        """{"type":"about:blank","title":"t","status":$status,"detail":"d",""" +
            """"instance":"/api/v1/auth/refresh","code":"$code"}"""

    @Test
    fun aSessionWithoutARefreshTokenIsEndedWithoutAsking() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = ""))

            client(session).get("https://tracky.test/api/v1/projects")

            assertThat(requests.map { it.url.encodedPath }).containsExactly("/api/v1/projects")
            assertThat(session.current).isNull()
        }

    @Test
    fun aRejectedLoginIsNeverAnsweredWithARefresh() =
        runTest {
            val session = FakeSessionStorage(authInfo(accessToken = "old-access", refreshToken = "old-refresh"))

            val response = client(session).post("https://tracky.test/api/v1/auth/login")

            // A wrong password is a 401 too; refreshing on it would loop. (Ktor's bearer plugin does
            // retry the unsigned request once with the cached token before it gives up.)
            assertThat(response.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(requests.map { it.url.encodedPath }.distinct()).containsExactly("/api/v1/auth/login")
            assertThat(requests.first().bearer).isNull()
            assertThat(session.current?.accessToken).isEqualTo("old-access")
        }
}
