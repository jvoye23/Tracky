package com.jvcs.tracky.features.project.presentation.util

import com.jvcs.tracky.core.domain.util.DataError
import com.jvcs.tracky.designsystem.util.UiText
import org.jetbrains.compose.resources.StringResource
import tracky.composeapp.generated.resources.Res
import tracky.composeapp.generated.resources.error_bad_request
import tracky.composeapp.generated.resources.error_conflict
import tracky.composeapp.generated.resources.error_disk_full
import tracky.composeapp.generated.resources.error_forbidden
import tracky.composeapp.generated.resources.error_no_internet
import tracky.composeapp.generated.resources.error_not_found
import tracky.composeapp.generated.resources.error_payload_too_large
import tracky.composeapp.generated.resources.error_pro_required
import tracky.composeapp.generated.resources.error_request_timeout
import tracky.composeapp.generated.resources.error_serialization
import tracky.composeapp.generated.resources.error_server
import tracky.composeapp.generated.resources.error_service_unavailable
import tracky.composeapp.generated.resources.error_too_many_requests
import tracky.composeapp.generated.resources.error_unauthorized
import tracky.composeapp.generated.resources.error_unknown

fun DataError.toUiText(): UiText = UiText.Resource(toStringResource())

private fun DataError.toStringResource(): StringResource =
    when (this) {
        DataError.Local.DISK_FULL -> Res.string.error_disk_full

        DataError.Local.NOT_FOUND -> Res.string.error_not_found

        DataError.Local.UNKNOWN -> Res.string.error_unknown

        DataError.Remote.BAD_REQUEST -> Res.string.error_bad_request

        DataError.Remote.REQUEST_TIMEOUT -> Res.string.error_request_timeout

        DataError.Remote.UNAUTHORIZED -> Res.string.error_unauthorized

        DataError.Remote.PAYMENT_REQUIRED -> Res.string.error_pro_required

        DataError.Remote.FORBIDDEN -> Res.string.error_forbidden

        DataError.Remote.NOT_FOUND -> Res.string.error_not_found

        DataError.Remote.CONFLICT,
        DataError.Remote.EMAIL_ALREADY_IN_USE,
        DataError.Remote.USERNAME_ALREADY_IN_USE,
        -> Res.string.error_conflict

        DataError.Remote.LINK_TOKEN_INVALID -> Res.string.error_bad_request

        DataError.Remote.TOO_MANY_REQUESTS -> Res.string.error_too_many_requests

        DataError.Remote.NO_INTERNET -> Res.string.error_no_internet

        DataError.Remote.PAYLOAD_TOO_LARGE -> Res.string.error_payload_too_large

        DataError.Remote.SERVER_ERROR -> Res.string.error_server

        DataError.Remote.SERVICE_UNAVAILABLE -> Res.string.error_service_unavailable

        DataError.Remote.SERIALIZATION -> Res.string.error_serialization

        DataError.Remote.UNKNOWN -> Res.string.error_unknown
    }
