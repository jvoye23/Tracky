package com.jvcs.tracky.features.project.data.timer

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import com.jvcs.tracky.core.database.TrackyDatabase
import com.jvcs.tracky.core.database.entity.ProjectEntity
import com.jvcs.tracky.core.database.entity.ProjectSubTaskEntity
import com.jvcs.tracky.core.database.entity.ProjectTaskEntity
import com.jvcs.tracky.core.database.entity.SubTaskIntervalEntity
import com.jvcs.tracky.core.database.entity.TaskIntervalEntity
import com.jvcs.tracky.core.database.inMemoryTrackyDatabase
import com.jvcs.tracky.core.domain.device.FakeDeviceIdProvider
import com.jvcs.tracky.core.domain.util.FakeTimeProvider
import com.jvcs.tracky.core.domain.util.testServerClock
import com.jvcs.tracky.features.project.data.project.RoomLocalProjectDataSource
import com.jvcs.tracky.features.project.data.subtask.RoomLocalSubTaskDataSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Instant

/**
 * Regression: pausing set the shown time back by a minute or two.
 *
 * While a timer runs, the screens show RunningTimer.elapsedAt — closed intervals plus the open span.
 * Once paused they showed the row's stored total instead, which had drifted from the intervals (on
 * the device, by one 81 s interval it never banked). Both now come from the closed intervals, so
 * the value right after a pause is the value right before it.
 */
internal class PauseKeepsDurationTest {

    private val db: TrackyDatabase = inMemoryTrackyDatabase()
    private val timeProvider = FakeTimeProvider()
    private val subTasks =
        RoomLocalSubTaskDataSource(
            db.sortOrderDao,
            db.subTaskDao,
            db.taskDao,
            db.subTaskIntervalDao,
            db.taskIntervalDao,
            db.strandedIntervalDao,
            FakeDeviceIdProvider(),
            testServerClock(timeProvider),
        )
    private val runningTimers =
        OfflineFirstRunningTimerRepository(
            db.projectDao,
            db.subTaskDao,
            db.taskDao,
            db.subTaskIntervalDao,
            db.taskIntervalDao,
            FakeDeviceIdProvider(),
        )
    private val projects = RoomLocalProjectDataSource(db.projectDao, db.projectTreeDao)

    @AfterTest
    fun tearDown() = db.close()

    @Test
    fun pausingASubTaskShowsTheDurationItWasTickingAt_evenWithADriftedStoredTotal() =
        runBlocking {
            seedDriftedProject()
            timeProvider.now = Instant.fromEpochMilliseconds(100_000)
            subTasks.startSubTask("s1")
            val timer = runningTimers.observeRunningTimer().first()
            assertThat(timer).isNotNull()
            val stopAt = Instant.fromEpochMilliseconds(160_000)
            val shownBeforePause = timer!!.elapsedAt(stopAt).inWholeMilliseconds

            timeProvider.now = stopAt
            subTasks.stopSubTask("s1")

            val task =
                projects
                    .observeProjectWithTaskTreeById("p1")
                    .first()!!
                    .projectTasks!!
                    .single()
            assertThat(shownBeforePause).isEqualTo(141_000L)
            assertThat(task.subTasks!!.single().durationMillis).isEqualTo(shownBeforePause)
            assertThat(task.durationMillis).isEqualTo(shownBeforePause)
        }

    /** An 81 s session on the subtask that neither stored total ever banked. */
    private suspend fun seedDriftedProject() {
        db.projectDao.upsertProject(
            ProjectEntity(
                projectId = "p1",
                title = "Fortbildung",
                description = null,
                color = null,
                totalDuration = null,
                startDateTimeEpochMs = 0,
                isFinished = false,
                useLightTextColor = false,
                endDateTimeEpochMs = null,
                isArchived = false,
                trashedAtEpochMs = null,
                isPinned = false,
                updatedAtEpochMs = null,
            ),
        )
        db.taskDao.upsertProjectTask(
            ProjectTaskEntity(
                projectTaskId = "t1",
                parentProjectId = "p1",
                title = "Elite Training",
                description = null,
                durationMillis = 0,
                startDateTimeEpochMs = 0,
                endDateTimeEpochMs = null,
                isFinished = false,
                isTimerRunning = false,
            ),
        )
        db.subTaskDao.upsertProjectSubTask(
            ProjectSubTaskEntity(
                projectSubTaskId = "s1",
                parentProjectTaskId = "t1",
                parentProjectId = "p1",
                title = "Modul 2",
                description = null,
                durationMillis = 0,
                isTimerRunning = false,
                startDateTimeEpochMs = 0,
                endDateTimeEpochMs = null,
                isFinished = false,
            ),
        )
        db.taskIntervalDao.upsertTaskInterval(TaskIntervalEntity("i-old", "t1", "p1", 0, 81_000, 81_000))
        db.subTaskIntervalDao.upsertSubTaskInterval(
            SubTaskIntervalEntity("si-old", "s1", "i-old", "p1", 0, 81_000, 81_000),
        )
    }
}
