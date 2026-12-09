package com.jvcs.tracky.core.data.networking

import kotlinx.serialization.Serializable

/** Body for PUT /api/v1/projects/{projectId}/tasks/{taskId}/subtasks/{id}. The id lives in the path. */
@Serializable
data class UpdateSubTaskRequest(
    val title: String,
    val description: String? = null,
    val durationMillis: Long?,
    val startDateTimeUtc: String,
    val endDateTimeUtc: String?,
    val isFinished: Boolean,
    val isTimerRunning: Boolean,
    // Nullable manual order. The server stores and echoes it verbatim without ordering by it,
    // exactly as it does for a project's — the client applies the order itself.
    val sortIndex: Long? = null,
)
