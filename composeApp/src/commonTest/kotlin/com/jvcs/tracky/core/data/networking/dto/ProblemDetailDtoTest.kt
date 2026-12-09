package com.jvcs.tracky.core.data.networking.dto

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.serialization.json.Json
import kotlin.test.Test

/** The v1 error body, as tracky-shared-specs/docs/backend-v1-user-api.md §2 documents it. */
class ProblemDetailDtoTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun decodesTheDocumentedExample() {
        val dto =
            json.decodeFromString<ProblemDetailDto>(
                """
                {
                  "type": "about:blank",
                  "title": "Conflict",
                  "status": 409,
                  "detail": "Email already in use",
                  "instance": "/api/v1/auth/register",
                  "code": "EMAIL_ALREADY_IN_USE"
                }
                """.trimIndent(),
            )

        assertThat(dto.code).isEqualTo("EMAIL_ALREADY_IN_USE")
        assertThat(dto.status).isEqualTo(409)
        assertThat(dto.errors).isNull()
    }

    @Test
    fun validationErrorsAreAnArrayOfFieldMessages() {
        val dto =
            json.decodeFromString<ProblemDetailDto>(
                """
                {
                  "type": "about:blank", "title": "Bad Request", "status": 400,
                  "detail": "Validation failed", "instance": "/api/v1/auth/register",
                  "code": "VALIDATION_FAILED",
                  "errors": [ { "field": "email", "message": "Must be a valid email address" } ]
                }
                """.trimIndent(),
            )

        assertThat(dto.errors).isEqualTo(listOf(FieldErrorDto("email", "Must be a valid email address")))
    }

    @Test
    fun extraPropertiesAreIgnored() {
        val dto =
            json.decodeFromString<ProblemDetailDto>(
                """
                {
                  "type": "about:blank", "title": "Conflict", "status": 409,
                  "detail": "Trial already used", "instance": "/api/v1/entitlement/trial",
                  "code": "TRIAL_ALREADY_USED", "trialStartedAt": "2026-11-01T10:00:00Z"
                }
                """.trimIndent(),
            )

        assertThat(dto.code).isEqualTo("TRIAL_ALREADY_USED")
    }

    @Test
    fun aProblemWithOnlyAStatusDecodes() {
        // Every member is optional in RFC 9457, so a sparse body must still decode, never throw.
        val dto =
            json.decodeFromString<ProblemDetailDto>(
                """{"status": 400, "errors": [{"message": "must not be blank"}]}""",
            )

        assertThat(dto.status).isEqualTo(400)
        assertThat(dto.code).isNull()
        assertThat(dto.detail).isNull()
        assertThat(dto.errors?.single()?.field).isNull()
    }
}
