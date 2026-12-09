package com.jvcs.tracky.core.data.networking

import co.touchlab.kermit.Logger
import com.jvcs.tracky.core.data.networking.dto.ProblemDetailDto
import com.jvcs.tracky.core.domain.util.DataError
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Decodes error bodies.
 *
 * Its own instance rather than the client's content negotiation, which is registered for
 * `application/json` only: a v1 error arrives as `application/problem+json`, and `body<T>()` would
 * refuse it.
 */
@PublishedApi
internal val problemJson: Json = Json { ignoreUnknownKeys = true }

/**
 * The response body decoded as [T], or null when there is none or it does not decode.
 *
 * For error responses only: a bare `401` has no body at all, and a proxy may answer with HTML.
 */
@PublishedApi
internal suspend inline fun <reified T> HttpResponse.decodeErrorBody(): T? {
    val text =
        try {
            bodyAsText()
        } catch (exception: CancellationException) {
            throw exception
        } catch (
            @Suppress("TooGenericExceptionCaught") exception: Exception,
        ) {
            Logger.withTag(PROBLEM_DETAILS_TAG).w(exception) { "decodeErrorBody: unreadable error body" }
            return null
        }
    if (text.isBlank()) return null
    return try {
        problemJson.decodeFromString<T>(text)
    } catch (exception: SerializationException) {
        Logger
            .withTag(
                PROBLEM_DETAILS_TAG,
            ).w(exception) { "decodeErrorBody: not a problem detail (SerializationException)" }
        null
    } catch (exception: IllegalArgumentException) {
        Logger
            .withTag(
                PROBLEM_DETAILS_TAG,
            ).w(exception) { "decodeErrorBody: not a problem detail (IllegalArgumentException)" }
        null
    }
}

@PublishedApi
internal const val PROBLEM_DETAILS_TAG = "ProblemDetails"

/**
 * The client's error for a non-2xx response: the problem `code` where it changes what the client
 * does, otherwise the status mapping (tracky-shared-specs/docs/backend-v1-user-api.md §2).
 */
@PublishedApi
internal suspend fun HttpResponse.toRemoteError(): DataError.Remote =
    problemCodeToRemoteError(status.value, decodeErrorBody<ProblemDetailDto>()?.code)

/**
 * Refines [httpStatusToRemoteError] with the few problem codes the client reacts to on their own.
 * Any other code, or none, falls back to the status.
 */
fun problemCodeToRemoteError(status: Int, code: String?): DataError.Remote =
    when (code) {
        ProblemCode.EMAIL_ALREADY_IN_USE -> DataError.Remote.EMAIL_ALREADY_IN_USE
        ProblemCode.USERNAME_ALREADY_IN_USE -> DataError.Remote.USERNAME_ALREADY_IN_USE
        in ProblemCode.LINK_TOKEN_CODES -> DataError.Remote.LINK_TOKEN_INVALID
        else -> httpStatusToRemoteError(status)
    }

/** The v1 problem codes the client tells apart. Codes are stable once shipped. */
object ProblemCode {
    const val EMAIL_ALREADY_IN_USE = "EMAIL_ALREADY_IN_USE"
    const val USERNAME_ALREADY_IN_USE = "USERNAME_ALREADY_IN_USE"
    const val TIMER_CONFLICT = "TIMER_CONFLICT"
    const val TASK_INTERVAL_ALREADY_EXISTS = "TASK_INTERVAL_ALREADY_EXISTS"
    const val SUBTASK_INTERVAL_ALREADY_EXISTS = "SUBTASK_INTERVAL_ALREADY_EXISTS"

    /** Unknown, already used or expired emailed links: verification and password reset. */
    val LINK_TOKEN_CODES =
        setOf(
            "INVALID_VERIFICATION_TOKEN",
            "VERIFICATION_TOKEN_ALREADY_USED",
            "VERIFICATION_TOKEN_EXPIRED",
            "INVALID_RESET_TOKEN",
            "RESET_TOKEN_ALREADY_USED",
            "RESET_TOKEN_EXPIRED",
        )
}
