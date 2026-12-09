@file:OptIn(ExperimentalTime::class)

package com.jvcs.tracky.features.project.data.mappers

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.jvcs.tracky.core.database.entity.ProjectTaskEntity
import com.jvcs.tracky.core.database.entity.SubTaskIntervalEntity
import com.jvcs.tracky.core.database.entity.TaskIntervalEntity
import com.jvcs.tracky.core.database.relation.SubTaskWithIntervals
import com.jvcs.tracky.core.database.relation.TaskWithSubTasks
import com.jvcs.tracky.features.project.domain.models.ProjectSubTask
import com.jvcs.tracky.features.project.domain.models.SubTaskInterval
import kotlin.test.Test
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Round-trips the subtask mappers. Every field crosses an epoch-millis/[Instant] boundary or a
 * name change, so a silently dropped or swapped one is exactly the kind of bug that survives
 * compilation — the round-trip is what pins it down.
 */
class SubTaskMapperTest {

    private val t100 = Instant.fromEpochMilliseconds(100)
    private val t300 = Instant.fromEpochMilliseconds(300)

    private fun subTask(
        durationMillis: Long? = 5_000,
        description: String? = "notes",
        endDateTimeUtc: Instant? = t300,
        ownUpdatedAt: Instant? = t300,
        intervals: List<SubTaskInterval> = emptyList(),
    ) = ProjectSubTask(
        projectSubTaskId = "s1",
        parentProjectTaskId = "t1",
        parentProjectId = "p1",
        title = "title",
        description = description,
        durationMillis = durationMillis,
        isTimerRunning = true,
        startDateTimeUtc = t100,
        endDateTimeUtc = endDateTimeUtc,
        isFinished = true,
        subTaskIntervals = intervals,
        ownUpdatedAt = ownUpdatedAt,
    )

    private fun interval(id: String = "si1", endDateTimeUtc: Instant? = t300) =
        SubTaskInterval(
            subTaskIntervalId = id,
            parentSubTaskId = "s1",
            parentTaskIntervalId = "i1",
            parentProjectId = "p1",
            startDateTimeUtc = t100,
            endDateTimeUtc = endDateTimeUtc,
            durationMillis = 200L,
        )

    @Test
    fun subTaskSurvivesARoundTrip() {
        val original = subTask()

        assertThat(original.toProjectSubTaskEntity().toProjectSubTask()).isEqualTo(original)
    }

    @Test
    fun subTaskKeepsItsNullsApart() {
        // A null duration is "never timed" and a null stamp is "never edited" — neither may be
        // flattened to a zero on the way through the entity, which is what updatedAtEpochMs = 0
        // used to mean before migration 10->11.
        val original = subTask(durationMillis = null, description = null, endDateTimeUtc = null, ownUpdatedAt = null)

        val roundTripped = original.toProjectSubTaskEntity().toProjectSubTask()

        assertThat(roundTripped).isEqualTo(original)
        assertThat(roundTripped.durationMillis).isNull()
        assertThat(roundTripped.description).isNull()
        assertThat(roundTripped.endDateTimeUtc).isNull()
        assertThat(roundTripped.ownUpdatedAt).isNull()
    }

    @Test
    fun subTaskIntervalSurvivesARoundTrip() {
        val original = interval()

        assertThat(original.toSubTaskIntervalEntity().toSubTaskInterval()).isEqualTo(original)
    }

    @Test
    fun anOpenSubTaskIntervalStaysOpen() {
        // A null end time is what marks the timer as running on this device; losing it would make
        // a pull think the interval was closed.
        val roundTripped = interval(endDateTimeUtc = null).toSubTaskIntervalEntity().toSubTaskInterval()

        assertThat(roundTripped.endDateTimeUtc).isNull()
    }

    @Test
    fun subTaskCarriesItsIntervalsWhenReadAsARelation() {
        val relation =
            SubTaskWithIntervals(
                subTask = subTask().toProjectSubTaskEntity(),
                intervals = listOf(interval("si1"), interval("si2")).map { it.toSubTaskIntervalEntity() },
            )

        val mapped = relation.toProjectSubTask()

        // The duration is the closed intervals' sum, not the row's 5000.
        assertThat(
            mapped,
        ).isEqualTo(subTask(durationMillis = 400L, intervals = listOf(interval("si1"), interval("si2"))))
    }

    /** The drift seen on a device: an 81 s interval never reached the stored total. */
    @Test
    fun aRelationReadsItsDurationFromTheClosedIntervalsNotTheDriftedColumn() {
        val relation =
            SubTaskWithIntervals(
                subTask = subTask(durationMillis = 981_000L).toProjectSubTaskEntity(),
                intervals =
                    listOf(
                        interval("si1").copy(durationMillis = 982_000L),
                        interval("si2").copy(durationMillis = 81_000L),
                        interval("si3", endDateTimeUtc = null).copy(durationMillis = 7_000L),
                    ).map { it.toSubTaskIntervalEntity() },
            )

        assertThat(relation.toProjectSubTask().durationMillis).isEqualTo(1_063_000L)
    }

    /** A subtask interval carries no stamp of its own, so the task rolls up to the subtask's. */
    @Test
    fun taskRelationCarriesBothItsIntervalsAndItsSubTasks() {
        val relation =
            TaskWithSubTasks(
                task =
                    ProjectTaskEntity(
                        projectTaskId = "t1",
                        parentProjectId = "p1",
                        title = "task title",
                        description = null,
                        durationMillis = 0,
                        startDateTimeEpochMs = 0,
                        endDateTimeEpochMs = null,
                        isFinished = false,
                        isTimerRunning = false,
                        updatedAtEpochMs = 100,
                    ),
                intervals =
                    listOf(
                        TaskIntervalEntity("i1", "t1", "p1", 0, 60_000, 60_000),
                    ),
                subTasks =
                    listOf(
                        SubTaskWithIntervals(
                            subTask = subTask().toProjectSubTaskEntity(),
                            intervals = listOf(interval().toSubTaskIntervalEntity()),
                        ),
                    ),
            )

        val mapped = relation.toProjectTask()

        assertThat(mapped.title).isEqualTo("task title") // the entity column is named `description`
        assertThat(mapped.intervals.map { it.intervalId }).isEqualTo(listOf("i1"))
        assertThat(mapped.subTasks?.map { it.projectSubTaskId }).isEqualTo(listOf("s1"))
        assertThat(
            mapped.subTasks
                ?.single()
                ?.subTaskIntervals
                ?.map { it.subTaskIntervalId },
        ).isEqualTo(listOf("si1"))
        // Both branches stay visible to the Timestamped roll-up.
        assertThat(mapped.children.size).isEqualTo(2)
        assertThat(mapped.lastUpdatedAt).isEqualTo(t300)
    }
}
