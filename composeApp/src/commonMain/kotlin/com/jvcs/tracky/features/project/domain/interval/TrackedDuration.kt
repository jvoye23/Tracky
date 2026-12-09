package com.jvcs.tracky.features.project.domain.interval

import com.jvcs.tracky.features.project.domain.models.SubTaskInterval
import com.jvcs.tracky.features.project.domain.models.TaskInterval
import kotlin.jvm.JvmName

/**
 * A task's tracked duration: the sum of its closed intervals (ADR 0006).
 *
 * The same definition RunningTimer.bankedDuration counts a running timer from, so the number a
 * paused timer shows is the one it was ticking up from. An open interval has banked nothing yet.
 * The row's own durationMillis is only a cache of this sum, kept for the wire.
 */
@JvmName("taskClosedDurationMillis")
fun List<TaskInterval>.closedDurationMillis(): Long = filter { it.endDateTimeUtc != null }.sumOf { it.durationMillis }

/** A subtask's tracked duration; see the task overload. */
@JvmName("subTaskClosedDurationMillis")
fun List<SubTaskInterval>.closedDurationMillis(): Long =
    filter { it.endDateTimeUtc != null }.sumOf { it.durationMillis }
