package com.jvcs.tracky.features.project.domain.interval

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.jvcs.tracky.features.project.domain.models.SubTaskInterval
import com.jvcs.tracky.features.project.domain.models.TaskInterval
import com.jvcs.tracky.features.project.presentation.fakes.interval
import com.jvcs.tracky.features.project.presentation.fakes.subInterval
import kotlin.test.Test

class TrackedDurationTest {

    @Test
    fun noIntervalsTrackedNothing() {
        assertThat(emptyList<TaskInterval>().closedDurationMillis()).isEqualTo(0L)
        assertThat(emptyList<SubTaskInterval>().closedDurationMillis()).isEqualTo(0L)
    }

    @Test
    fun anOpenIntervalIsNotCounted() {
        val intervals =
            listOf(
                interval("2026-08-01T09:00:00Z", minutes = 10),
                // An open interval whose row already carries a duration still banked nothing.
                interval("2026-08-01T10:00:00Z", open = true).copy(durationMillis = 5_000L),
            )

        assertThat(intervals.closedDurationMillis()).isEqualTo(600_000L)
    }

    @Test
    fun closedIntervalsAreSummed() {
        val task = listOf(interval("2026-08-01T09:00:00Z", minutes = 1), interval("2026-08-01T10:00:00Z", seconds = 3))
        val sub =
            listOf(
                subInterval("2026-08-01T09:00:00Z", minutes = 17, seconds = 43),
                subInterval("2026-08-01T10:00:00Z", minutes = 1, seconds = 21),
                subInterval("2026-08-01T11:00:00Z", open = true),
            )

        assertThat(task.closedDurationMillis()).isEqualTo(63_000L)
        assertThat(sub.closedDurationMillis()).isEqualTo(1_144_000L)
    }
}
