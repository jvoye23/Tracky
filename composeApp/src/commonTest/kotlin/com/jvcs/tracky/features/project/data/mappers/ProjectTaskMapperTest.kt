package com.jvcs.tracky.features.project.data.mappers

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.jvcs.tracky.core.database.entity.TaskIntervalEntity
import com.jvcs.tracky.core.database.relation.TaskWithIntervals
import com.jvcs.tracky.core.database.relation.TaskWithSubTasks
import com.jvcs.tracky.features.project.domain.models.ProjectTask
import kotlin.test.Test
import kotlin.time.Instant

internal class ProjectTaskMapperTest {

    @Test
    fun aTaskSurvivesTheRoundTripThroughItsEntityWithItsIntervals() {
        val interval =
            TaskIntervalEntity(
                intervalId = "i1",
                parentTaskId = "t1",
                parentProjectId = "p1",
                startDateTimeEpochMs = 0L,
                endDateTimeEpochMs = 60_000L,
                durationMillis = 60_000L,
            )

        val mapped = TaskWithIntervals(task.toProjectTaskEntity(), listOf(interval)).toProjectTask()

        assertThat(mapped.copy(intervals = emptyList())).isEqualTo(task)
        assertThat(mapped.intervals.single().intervalId).isEqualTo("i1")
    }

    /** The drift seen on a device: an 81 s interval never reached the stored total. */
    @Test
    fun aRelationReadsItsDurationFromTheClosedIntervalsNotTheDriftedColumn() {
        val entity = task.copy(durationMillis = 981_000L).toProjectTaskEntity()
        val intervals =
            listOf(
                TaskIntervalEntity("i1", "t1", "p1", 0L, 982_000L, 982_000L),
                TaskIntervalEntity("i2", "t1", "p1", 1_000_000L, 1_081_000L, 81_000L),
                // Open: banked nothing yet, whatever its row says.
                TaskIntervalEntity("i3", "t1", "p1", 2_000_000L, null, 7_000L),
            )

        assertThat(TaskWithIntervals(entity, intervals).toProjectTask().durationMillis).isEqualTo(1_063_000L)
        assertThat(TaskWithSubTasks(entity, intervals, emptyList()).toProjectTask().durationMillis)
            .isEqualTo(1_063_000L)
    }

    @Test
    fun anUnknownDurationIsStoredAsZero() {
        assertThat(task.copy(durationMillis = null).toProjectTaskEntity().durationMillis).isEqualTo(0L)
    }

    private companion object {
        val task =
            ProjectTask(
                projectTaskId = "t1",
                title = "Dig beds",
                description = "Before April",
                durationMillis = 60_000L,
                startDateTimeUtc = Instant.parse("2026-08-01T09:00:00Z"),
                endDateTimeUtc = Instant.parse("2026-08-02T09:00:00Z"),
                isFinished = true,
                parentProjectId = "p1",
                isTimerRunning = false,
                ownUpdatedAt = Instant.parse("2026-08-03T09:00:00Z"),
                sortIndex = 2L,
            )
    }
}
