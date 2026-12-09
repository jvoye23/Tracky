package com.jvcs.tracky.core.domain.util

sealed interface DataError : Error {

    enum class Remote : DataError {
        REQUEST_TIMEOUT,
        UNAUTHORIZED,

        /** 402: the account is not Pro, as far as the server knows. */
        PAYMENT_REQUIRED,
        FORBIDDEN,
        CONFLICT,
        TOO_MANY_REQUESTS,
        NO_INTERNET,
        PAYLOAD_TOO_LARGE,
        SERVER_ERROR,
        SERVICE_UNAVAILABLE,
        SERIALIZATION,
        BAD_REQUEST,
        NOT_FOUND,

        /** 409 `EMAIL_ALREADY_IN_USE` at registration. */
        EMAIL_ALREADY_IN_USE,

        /** 409 `USERNAME_ALREADY_IN_USE` at registration. */
        USERNAME_ALREADY_IN_USE,

        /** 400: an emailed verification or reset link that is unknown, already used or expired. */
        LINK_TOKEN_INVALID,
        UNKNOWN,
    }

    enum class Local : DataError {
        DISK_FULL,
        NOT_FOUND,
        UNKNOWN,
    }
}

/**
 * True when the same request may well succeed later, so a local change is kept and queued.
 *
 * A 402 does not count. The backend contract (Requirements/backend-pro-entitlement-api.md §4) makes
 * it terminal: the server promises never to send it for a temporary condition, such as a purchase
 * whose webhook has not arrived yet, so the client drops the operation instead of re-sending it
 * forever. Queuing it would let a lapsed account's outbox grow without bound. The local change is
 * kept either way. Only [LocalDataImporter][com.jvcs.tracky.core.domain.sync.LocalDataImporter]
 * waits a 402 out, because it runs right after a purchase.
 */
fun DataError.Remote.isTransient(): Boolean =
    when (this) {
        DataError.Remote.NO_INTERNET,
        DataError.Remote.REQUEST_TIMEOUT,
        DataError.Remote.SERVER_ERROR,
        DataError.Remote.SERVICE_UNAVAILABLE,
        DataError.Remote.TOO_MANY_REQUESTS,
        DataError.Remote.UNKNOWN,
        -> true

        else -> false
    }

/**
 * True when the server is saying "that row is not there for you" — it never existed, it was already
 * deleted, or it belongs to someone else.
 *
 * API v1 answers all three with `404` and a resource code such as `TASK_NOT_FOUND`, so a response
 * never confirms that a stranger's id exists (tracky-shared-specs/docs/backend-v1-project-api.md §2).
 * `403` still counts: the devices routes keep it, the old API used it for the same case, and the
 * timer data source reports an interval id held by another user as `FORBIDDEN`.
 *
 * Sync cannot tell the three apart and does not need to: the local row is authoritative for what
 * happens next either way. A delete is already done, and a write whose parent is missing gets one
 * more attempt through the queue before the drain gives up on it.
 */
fun DataError.Remote.isMissingOrForbidden(): Boolean =
    this == DataError.Remote.NOT_FOUND || this == DataError.Remote.FORBIDDEN
