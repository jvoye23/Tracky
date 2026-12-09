package com.jvcs.tracky.core.data.networking

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.jvcs.tracky.core.domain.util.DataError
import com.jvcs.tracky.core.domain.util.Result
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test

/**
 * Error responses become a [DataError.Remote] from their problem `code` where the client reacts to
 * it, and from their status otherwise (tracky-shared-specs/docs/backend-v1-user-api.md §2).
 */
class ProblemDetailsTest {

    @Test
    fun eachDistinguishedCodeMapsToItsError() {
        val expected =
            mapOf(
                (409 to "EMAIL_ALREADY_IN_USE") to DataError.Remote.EMAIL_ALREADY_IN_USE,
                (409 to "USERNAME_ALREADY_IN_USE") to DataError.Remote.USERNAME_ALREADY_IN_USE,
                (409 to "USER_ID_ALREADY_IN_USE") to DataError.Remote.CONFLICT,
                (400 to "INVALID_VERIFICATION_TOKEN") to DataError.Remote.LINK_TOKEN_INVALID,
                (400 to "VERIFICATION_TOKEN_ALREADY_USED") to DataError.Remote.LINK_TOKEN_INVALID,
                (400 to "VERIFICATION_TOKEN_EXPIRED") to DataError.Remote.LINK_TOKEN_INVALID,
                (400 to "INVALID_RESET_TOKEN") to DataError.Remote.LINK_TOKEN_INVALID,
                (400 to "RESET_TOKEN_ALREADY_USED") to DataError.Remote.LINK_TOKEN_INVALID,
                (400 to "RESET_TOKEN_EXPIRED") to DataError.Remote.LINK_TOKEN_INVALID,
            )

        assertThat(
            expected.mapValues { (key, _) -> problemCodeToRemoteError(key.first, key.second) },
        ).isEqualTo(expected)
    }

    @Test
    fun anUnknownOrMissingCodeFallsBackToTheStatus() {
        assertThat(problemCodeToRemoteError(404, "TASK_NOT_FOUND")).isEqualTo(DataError.Remote.NOT_FOUND)
        assertThat(problemCodeToRemoteError(409, "PROJECT_ALREADY_EXISTS")).isEqualTo(DataError.Remote.CONFLICT)
        assertThat(problemCodeToRemoteError(400, "VALIDATION_FAILED")).isEqualTo(DataError.Remote.BAD_REQUEST)
        assertThat(problemCodeToRemoteError(429, null)).isEqualTo(DataError.Remote.TOO_MANY_REQUESTS)
    }

    @Test
    fun everyV1NotFoundCodeIsAMissAndEveryAlreadyExistsCodeIsAConflict() {
        // The offline-first repositories rely on these two statuses meaning "not there for you" and
        // "already landed"; the resource-specific codes must not be refined away from them.
        listOf("PROJECT", "TASK", "SUBTASK", "TASK_INTERVAL", "SUBTASK_INTERVAL").forEach { resource ->
            assertThat(problemCodeToRemoteError(404, "${resource}_NOT_FOUND")).isEqualTo(DataError.Remote.NOT_FOUND)
            assertThat(problemCodeToRemoteError(409, "${resource}_ALREADY_EXISTS")).isEqualTo(DataError.Remote.CONFLICT)
        }
    }

    @Test
    fun aProblemJsonBodyIsReadByTheSharedHelpers() =
        runTest {
            val result =
                call(
                    HttpStatusCode.Conflict,
                    """{"type":"about:blank","title":"Conflict","status":409,"detail":"taken",""" +
                        """"instance":"/api/v1/auth/register","code":"USERNAME_ALREADY_IN_USE"}""",
                    contentType = "application/problem+json",
                )

            assertThat(result).isEqualTo(Result.Error(DataError.Remote.USERNAME_ALREADY_IN_USE))
        }

    @Test
    fun aProblemWithExtensionMembersIsStillReadByItsCode() =
        runTest {
            // RFC 9457 lets a problem carry members of its own; they must not cost the client the code.
            val result =
                call(
                    HttpStatusCode.Conflict,
                    """{"type":"about:blank","title":"Conflict","status":409,"code":"EMAIL_ALREADY_IN_USE",""" +
                        """"timestamp":"2026-12-09T08:00:00Z","traceId":"abc"}""",
                    contentType = "application/problem+json",
                )

            assertThat(result).isEqualTo(Result.Error(DataError.Remote.EMAIL_ALREADY_IN_USE))
        }

    @Test
    fun aBare401WithoutABodyIsUnauthorized() =
        runTest {
            assertThat(call(HttpStatusCode.Unauthorized, "")).isEqualTo(Result.Error(DataError.Remote.UNAUTHORIZED))
        }

    @Test
    fun aNonJsonBodyFallsBackToTheStatus() =
        runTest {
            assertThat(
                call(HttpStatusCode.BadRequest, "<html>gateway said no</html>", contentType = "text/html"),
            ).isEqualTo(Result.Error(DataError.Remote.BAD_REQUEST))
        }

    private suspend fun call(
        status: HttpStatusCode,
        body: String,
        contentType: String = "application/json",
    ): Result<Unit, DataError.Remote> {
        val client =
            HttpClient(
                MockEngine {
                    respond(content = body, status = status, headers = headersOf("Content-Type", contentType))
                },
            ) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            }
        return client.get<Unit>(route = "https://example.com$API_PREFIX/auth/register")
    }
}
