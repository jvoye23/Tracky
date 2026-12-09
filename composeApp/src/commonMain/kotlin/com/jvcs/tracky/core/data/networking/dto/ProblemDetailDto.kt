package com.jvcs.tracky.core.data.networking.dto

import kotlinx.serialization.Serializable

/**
 * An RFC 9457 problem detail, the body of every v1 error (tracky-shared-specs/docs/backend-v1-user-api.md §2).
 *
 * Every field is defaulted: the client switches on [code] only, and a body that lacks any of the
 * rest must still decode. Extra properties such as `trialStartedAt` are ignored by the decoder.
 * [detail] and [title] are for logs and are never shown to the user.
 */
@Serializable
data class ProblemDetailDto(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    val code: String? = null,
    val errors: List<FieldErrorDto>? = null,
)

/** One entry of a `400 VALIDATION_FAILED` problem's `errors` array. */
@Serializable
data class FieldErrorDto(val field: String? = null, val message: String? = null)
