package com.jvcs.tracky.features.project.data.subtask

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.jvcs.tracky.core.database.TrackyDatabase
import com.jvcs.tracky.core.database.entity.ProjectEntity
import com.jvcs.tracky.core.database.entity.ProjectSubTaskEntity
import com.jvcs.tracky.core.database.entity.ProjectTaskEntity
import com.jvcs.tracky.core.database.entity.SubTaskIntervalEntity
import com.jvcs.tracky.core.database.entity.TaskIntervalEntity
import com.jvcs.tracky.core.database.inMemoryTrackyDatabase
import com.jvcs.tracky.core.domain.device.FakeDeviceIdProvider
import com.jvcs.tracky.core.domain.util.FakeTimeProvider
import com.jvcs.tracky.core.domain.util.Result
import com.jvcs.tracky.core.domain.util.testServerClock
import com.jvcs.tracky.features.project.data.task.RoomLocalTaskDataSource
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Instant

/**
 * The subtask-stop invariant, against a real (in-memory) database.
 *
 * Stopping crosses the two levels in both directions: a subtask that started its parent's timer has
 * to stop it again, and a task can never stop while a subtask under it is still running — that would
 * strand an open subtask interval inside a closed task interval, a state the foreign key permits but
 * nothing could reconcile.
 */
internal class RoomLocalSubTaskDataSourceStopTest {

    private lateinit var db: TrackyDatabase
    private lateinit var subTasks: RoomLocalSubTaskDataSource
    private lateinit var tasks: RoomLocalTaskDataSource
    private val timeProvider = FakeTimeProvider()

    @BeforeTest
    fun setUp() {
        db =
            inMemoryTrackyDatabase()
        subTasks =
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
        tasks =
            RoomLocalTaskDataSource(
                db.sortOrderDao,
                db.taskDao,
                db.subTaskDao,
                db.subTaskIntervalDao,
                db.taskIntervalDao,
                FakeDeviceIdProvider(),
                testServerClock(timeProvider),
            )
    }

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private suspend fun seed(vararg subTaskIds: String) {
        db.projectDao.upsertProject(
            ProjectEntity(
                projectId = "p1",
                title = "title",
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
                title = "task",
                description = null,
                durationMillis = 0,
                startDateTimeEpochMs = 0,
                endDateTimeEpochMs = null,
                isFinished = false,
                isTimerRunning = false,
                updatedAtEpochMs = null,
            ),
        )
        subTaskIds.forEach { id ->
            db.subTaskDao.upsertProjectSubTask(
                ProjectSubTaskEntity(
                    projectSubTaskId = id,
                    parentProjectTaskId = "t1",
                    parentProjectId = "p1",
                    title = "sub-$id",
                    description = null,
                    durationMillis = null,
                    isTimerRunning = false,
                    startDateTimeEpochMs = 0,
                    endDateTimeEpochMs = null,
                    isFinished = false,
                    updatedAtEpochMs = null,
                ),
            )
        }
    }

    private suspend fun taskIsRunning() = db.taskDao.getTaskById("t1")!!.isTimerRunning

    private suspend fun subTaskIsRunning(id: String) = db.subTaskDao.getSubTaskById(id)!!.isTimerRunning

    @Test
    fun stoppingASubTaskThatStartedTheTaskStopsTheTaskToo() =
        runBlocking {
            seed("s1")
            subTasks.startSubTask("s1")
            timeProvider.now = Instant.fromEpochMilliseconds(60_000)

            val result = subTasks.stopSubTask("s1")

            assertThat(result is Result.Success).isTrue()
            assertThat(db.subTaskIntervalDao.getOpenSubTaskInterval("s1")).isNull()
            assertThat(db.taskIntervalDao.getOpenIntervalBySessionId("t1")).isNull()
            assertThat(subTaskIsRunning("s1")).isFalse()
            assertThat(taskIsRunning()).isFalse()
            assertThat(db.subTaskDao.getSubTaskById("s1")!!.durationMillis).isEqualTo(60_000L)
            assertThat(db.taskDao.getTaskById("t1")!!.durationMillis).isEqualTo(60_000L)
        }

    @Test
    fun stoppingASubTaskLeavesATaskTheUserStartedRunning() =
        runBlocking {
            seed("s1")
            db.taskIntervalDao.upsertTaskInterval(
                TaskIntervalEntity("i-manual", "t1", "p1", 0, null, 0),
            )
            db.taskDao.updateSessionTimerStatus("t1", true)
            subTasks.startSubTask("s1")
            timeProvider.now = Instant.fromEpochMilliseconds(60_000)

            subTasks.stopSubTask("s1")

            assertThat(db.subTaskIntervalDao.getOpenSubTaskInterval("s1")).isNull()
            // The task timer was not this subtask's to stop.
            assertThat(db.taskIntervalDao.getOpenIntervalBySessionId("t1")).isNotNull()
            assertThat(taskIsRunning()).isTrue()
        }

    @Test
    fun stoppingTheSiblingThatNestedDoesNotStopTheTask() =
        runBlocking {
            seed("s1", "s2")
            subTasks.startSubTask("s1") // this one opens the task interval
            timeProvider.now = Instant.fromEpochMilliseconds(10_000)
            subTasks.startSubTask("s2") // this one only nests inside it
            timeProvider.now = Instant.fromEpochMilliseconds(30_000)

            subTasks.stopSubTask("s2")

            assertThat(db.taskIntervalDao.getOpenIntervalBySessionId("t1")).isNotNull()
            assertThat(taskIsRunning()).isTrue()
        }

    /**
     * Seeds an 81 s interval on both levels that the stored totals never banked, the drift seen
     * on a device. A stop has to land on the intervals' sum, not on the drifted total plus the stop.
     */
    private suspend fun seedDriftedHistory() {
        db.taskIntervalDao.upsertTaskInterval(TaskIntervalEntity("i-old", "t1", "p1", 0, 81_000, 81_000))
        db.subTaskIntervalDao.upsertSubTaskInterval(
            SubTaskIntervalEntity("si-old", "s1", "i-old", "p1", 0, 81_000, 81_000),
        )
        timeProvider.now = Instant.fromEpochMilliseconds(100_000)
    }

    @Test
    fun aSubTaskStopLeavesBothTotalsEqualToTheirClosedIntervals_evenAfterDrift() =
        runBlocking {
            seed("s1")
            seedDriftedHistory()
            subTasks.startSubTask("s1")
            timeProvider.now = Instant.fromEpochMilliseconds(160_000)

            subTasks.stopSubTask("s1")

            assertThat(db.subTaskDao.getSubTaskById("s1")!!.durationMillis).isEqualTo(141_000L)
            assertThat(db.taskDao.getTaskById("t1")!!.durationMillis).isEqualTo(141_000L)
            // A derived total is not an edit, so it must not win last-write-wins over a real one.
            assertThat(db.subTaskDao.getSubTaskById("s1")!!.updatedAtEpochMs).isNull()
            assertThat(db.taskDao.getTaskById("t1")!!.updatedAtEpochMs).isNull()
        }

    @Test
    fun aTaskStopLeavesBothTotalsEqualToTheirClosedIntervals_evenAfterDrift() =
        runBlocking {
            seed("s1")
            seedDriftedHistory()
            subTasks.startSubTask("s1")
            timeProvider.now = Instant.fromEpochMilliseconds(160_000)

            tasks.stopTask("t1")

            assertThat(db.subTaskDao.getSubTaskById("s1")!!.durationMillis).isEqualTo(141_000L)
            assertThat(db.taskDao.getTaskById("t1")!!.durationMillis).isEqualTo(141_000L)
        }

    @Test
    fun stoppingASubTaskThatIsNotRunningIsANoOp() =
        runBlocking {
            seed("s1")

            val result = subTasks.stopSubTask("s1")

            check(result is Result.Success)
            assertThat(result.data).isNull()
            assertThat(taskIsRunning()).isFalse()
        }

    @Test
    fun stoppingTheTaskClosesTheSubTaskRunningInsideIt() =
        runBlocking {
            seed("s1")
            subTasks.startSubTask("s1")
            timeProvider.now = Instant.fromEpochMilliseconds(60_000)

            tasks.stopTask("t1")

            // Neither may be left open — and both are banked at the same instant.
            assertThat(db.subTaskIntervalDao.getOpenSubTaskInterval("s1")).isNull()
            assertThat(db.taskIntervalDao.getOpenIntervalBySessionId("t1")).isNull()
            assertThat(subTaskIsRunning("s1")).isFalse()
            assertThat(taskIsRunning()).isFalse()
            assertThat(db.subTaskDao.getSubTaskById("s1")!!.durationMillis).isEqualTo(60_000L)
            assertThat(db.taskDao.getTaskById("t1")!!.durationMillis).isEqualTo(60_000L)
        }

    @Test
    fun stoppingATaskWithNoRunningSubTaskStillWorks() =
        runBlocking {
            seed("s1")
            db.taskIntervalDao.upsertTaskInterval(TaskIntervalEntity("i1", "t1", "p1", 0, null, 0))
            db.taskDao.updateSessionTimerStatus("t1", true)
            timeProvider.now = Instant.fromEpochMilliseconds(60_000)

            val result = tasks.stopTask("t1")

            check(result is Result.Success)
            assertThat(result.data?.durationMillis).isEqualTo(60_000L)
            assertThat(taskIsRunning()).isFalse()
        }
}
