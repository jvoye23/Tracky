package com.jvcs.tracky.core.database

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import com.jvcs.tracky.core.database.dao.ProjectDao
import com.jvcs.tracky.core.database.entity.PendingSyncEntity
import com.jvcs.tracky.core.database.entity.ProjectEntity
import com.jvcs.tracky.core.database.entity.ProjectSubTaskEntity
import com.jvcs.tracky.core.database.entity.ProjectTaskEntity
import com.jvcs.tracky.core.database.entity.SubTaskIntervalEntity
import com.jvcs.tracky.core.database.entity.TaskIntervalEntity
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Exercises [ServerTreeWriter.upsertServerTree] against a real (in-memory) database.
 *
 * The repository-level tests run against a fake that reimplements the same merge rules, so this is
 * the only place the production transaction itself — the flattening, the per-row decisions and the
 * fact that nothing gets deleted — is actually executed.
 */
class ServerTreeWriterPullMergeTest {

    private lateinit var db: TrackyDatabase
    private lateinit var dao: ProjectDao
    private lateinit var writer: ServerTreeWriter

    @BeforeTest
    fun setUp() {
        db =
            inMemoryTrackyDatabase()
        dao = db.projectDao
        writer = ServerTreeWriter(db)
    }

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private fun projectEntity(id: String, updatedAt: Long?) =
        ProjectEntity(
            projectId = id,
            title = "title-$id",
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
            updatedAtEpochMs = updatedAt,
            sortIndex = null,
        )

    private fun taskEntity(
        id: String,
        projectId: String,
        title: String,
        updatedAt: Long?,
    ) = ProjectTaskEntity(
        projectTaskId = id,
        parentProjectId = projectId,
        title = title,
        description = null,
        durationMillis = 0,
        startDateTimeEpochMs = 0,
        endDateTimeEpochMs = null,
        isFinished = false,
        isTimerRunning = false,
        updatedAtEpochMs = updatedAt,
    )

    private fun intervalEntity(
        id: String,
        taskId: String,
        end: Long?,
        projectId: String = "p1",
    ) = TaskIntervalEntity(
        intervalId = id,
        parentTaskId = taskId,
        parentProjectId = projectId,
        startDateTimeEpochMs = 0,
        endDateTimeEpochMs = end,
        durationMillis = end ?: 0L,
    )

    @Test
    fun writesTheWholeTree() =
        runBlocking {
            writer.upsertServerTree(
                projects = listOf(projectEntity("p1", updatedAt = 100)),
                tasks = listOf(taskEntity("t1", "p1", "from server", updatedAt = 100)),
                intervals = listOf(intervalEntity("i1", "t1", end = 60_000)),
            )

            assertThat(dao.getProjectById("p1")).isNotNull()
            assertThat(db.taskDao.getTaskById("t1")).isNotNull()
            // Intervals are the whole point: this is what a fresh install could not recover before.
            assertThat(db.taskIntervalDao.getIntervalById("i1")?.durationMillis).isEqualTo(60_000L)
        }

    /** Queues an outbox row, which is what makes a local interval defend itself against a pull. */
    private suspend fun queuePush(intervalId: String, entityType: String = "task_interval") {
        db.pendingSyncDao.enqueueDeduped(
            PendingSyncEntity(
                operationId = "op-$intervalId",
                entityId = intervalId,
                entityType = entityType,
                operationType = "UPDATE",
                createdAtEpochMs = 0,
                parentEntityId = null,
            ),
        )
    }

    private suspend fun seedProject(id: String = "p1") {
        dao.upsertProject(projectEntity(id, updatedAt = 0))
    }

    /** task_intervals cascades from both project_tasks and projects, so seed the whole chain. */
    private suspend fun seedTask(taskId: String = "t1", projectId: String = "p1") {
        seedProject(projectId)
        db.taskDao.upsertProjectTask(taskEntity(taskId, projectId, "seeded", updatedAt = 0))
    }

    @Test
    fun keepsALocalTaskThatIsNewerThanTheServer() =
        runBlocking {
            seedProject()
            db.taskDao.upsertProjectTask(taskEntity("t1", "p1", "edited offline", updatedAt = 500))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = listOf(taskEntity("t1", "p1", "stale server copy", updatedAt = 100)),
                intervals = emptyList(),
            )

            assertThat(db.taskDao.getTaskById("t1")?.title).isEqualTo("edited offline")
        }

    @Test
    fun takesTheServerTaskWhenItIsNewer() =
        runBlocking {
            seedProject()
            db.taskDao.upsertProjectTask(taskEntity("t1", "p1", "old local copy", updatedAt = 100))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = listOf(taskEntity("t1", "p1", "fresh from server", updatedAt = 500)),
                intervals = emptyList(),
            )

            assertThat(db.taskDao.getTaskById("t1")?.title).isEqualTo("fresh from server")
        }

    @Test
    fun closesAnIntervalTheServerSaysWasStoppedElsewhere() =
        runBlocking {
            seedTask()
            db.taskIntervalDao.upsertTaskInterval(intervalEntity("i1", "t1", end = null)) // still ticking here

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = listOf(intervalEntity("i1", "t1", end = 60_000)),
            )

            // The user stopped it on their other device. Nothing is queued here, so this device has
            // no unsent change to defend and the server is canonical.
            assertThat(db.taskIntervalDao.getIntervalById("i1")?.endDateTimeEpochMs).isEqualTo(60_000L)
        }

    @Test
    fun doesNotCloseAnIntervalWhoseOwnChangeIsStillQueued() =
        runBlocking {
            seedTask()
            db.taskIntervalDao.upsertTaskInterval(intervalEntity("i1", "t1", end = null))
            queuePush("i1")

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = listOf(intervalEntity("i1", "t1", end = 60_000)),
            )

            assertThat(db.taskIntervalDao.getIntervalById("i1")?.endDateTimeEpochMs).isNull()
        }

    @Test
    fun doesNotReopenAClosedIntervalTheServerStillHasOpen() =
        runBlocking {
            seedTask()
            db.taskIntervalDao.upsertTaskInterval(intervalEntity("i1", "t1", end = 60_000))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = listOf(intervalEntity("i1", "t1", end = null)),
            )

            // Reopening would discard the banked duration; a server copy still open is just the
            // server not having heard the stop yet.
            assertThat(db.taskIntervalDao.getIntervalById("i1")?.endDateTimeEpochMs).isEqualTo(60_000L)
        }

    @Test
    fun keepsTheLocalDeviceIdWhenTheServerCloseWins() =
        runBlocking {
            seedTask()
            db.taskIntervalDao.upsertTaskInterval(
                intervalEntity("i1", "t1", end = null).copy(startedByDeviceId = "device-a"),
            )

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = listOf(intervalEntity("i1", "t1", end = 60_000)),
            )

            // Every row written before the column existed comes back with a null, so a blind
            // overwrite would blank it and the next start-up would read this device's own rows as
            // foreign.
            assertThat(db.taskIntervalDao.getIntervalById("i1")?.startedByDeviceId).isEqualTo("device-a")
        }

    @Test
    fun takesTheServersDeviceIdForAnIntervalItHasNeverSeen() =
        runBlocking {
            seedTask()

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals =
                    listOf(
                        intervalEntity("i-foreign", "t1", end = null)
                            .copy(startedByDeviceId = "device-b"),
                    ),
            )

            // The timer another device is running right now. Storing null instead would read as "this
            // device", so StrandedTimerReconciler would park a live timer and ask the user to reclaim
            // it, and phase 2's isForeign would be false for every foreign timer.
            assertThat(db.taskIntervalDao.getIntervalById("i-foreign")?.startedByDeviceId).isEqualTo("device-b")
        }

    @Test
    fun leavesRowsTheServerDoesNotKnowAbout() =
        runBlocking {
            seedProject()
            db.taskDao.upsertProjectTask(taskEntity("local-only", "p1", "created offline", updatedAt = null))
            db.taskIntervalDao.upsertTaskInterval(intervalEntity("i-local", "local-only", end = 1_000))

            writer.upsertServerTree(projects = emptyList(), tasks = emptyList(), intervals = emptyList())

            assertThat(db.taskDao.getTaskById("local-only")).isNotNull()
            assertThat(db.taskIntervalDao.getIntervalById("i-local")).isNotNull()
            Unit
        }

    private fun subTaskEntity(
        id: String,
        taskId: String,
        title: String,
        updatedAt: Long?,
        projectId: String = "p1",
    ) = ProjectSubTaskEntity(
        projectSubTaskId = id,
        parentProjectTaskId = taskId,
        parentProjectId = projectId,
        title = title,
        description = null,
        durationMillis = 0,
        isTimerRunning = false,
        startDateTimeEpochMs = 0,
        endDateTimeEpochMs = null,
        isFinished = false,
        updatedAtEpochMs = updatedAt,
    )

    @Test
    fun writesSubTasksNestedTwoLevelsDown() =
        runBlocking {
            writer.upsertServerTree(
                projects = listOf(projectEntity("p1", updatedAt = 100)),
                tasks = listOf(taskEntity("t1", "p1", "from server", updatedAt = 100)),
                intervals = emptyList(),
                subTasks = listOf(subTaskEntity("s1", "t1", "from server", updatedAt = 100)),
            )

            assertThat(db.subTaskDao.getSubTaskById("s1")?.title).isEqualTo("from server")
        }

    @Test
    fun keepsALocalSubTaskThatIsNewerThanTheServer() =
        runBlocking {
            seedTask()
            db.subTaskDao.upsertProjectSubTask(subTaskEntity("s1", "t1", "edited offline", updatedAt = 500))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = listOf(subTaskEntity("s1", "t1", "stale server copy", updatedAt = 100)),
            )

            assertThat(db.subTaskDao.getSubTaskById("s1")?.title).isEqualTo("edited offline")
        }

    @Test
    fun takesTheServerSubTaskWhenItIsNewer() =
        runBlocking {
            seedTask()
            db.subTaskDao.upsertProjectSubTask(subTaskEntity("s1", "t1", "old local copy", updatedAt = 100))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = listOf(subTaskEntity("s1", "t1", "renamed elsewhere", updatedAt = 900)),
            )

            assertThat(db.subTaskDao.getSubTaskById("s1")?.title).isEqualTo("renamed elsewhere")
        }

    @Test
    fun neverDeletesALocalOnlySubTask() =
        runBlocking<Unit> {
            seedTask()
            db.subTaskDao.upsertProjectSubTask(subTaskEntity("local-only", "t1", "created offline", updatedAt = null))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = emptyList(),
            )

            // Still queued for upload — a pull must never delete it.
            assertThat(db.subTaskDao.getSubTaskById("local-only")).isNotNull()
        }

    @Test
    fun skipsAnOrphanSubTaskInsteadOfLosingTheWholePull() =
        runBlocking<Unit> {
            // project_sub_tasks has a CASCADE foreign key onto project_tasks. Without the filter this
            // row throws inside the transaction and takes the project and task rows down with it — the
            // whole pull, not just the bad row.
            writer.upsertServerTree(
                projects = listOf(projectEntity("p1", updatedAt = 100)),
                tasks = listOf(taskEntity("t1", "p1", "from server", updatedAt = 100)),
                intervals = emptyList(),
                subTasks =
                    listOf(
                        subTaskEntity("orphan", "missing-task", "no parent here", updatedAt = 100),
                        subTaskEntity("s1", "t1", "fine", updatedAt = 100),
                    ),
            )

            assertThat(db.subTaskDao.getSubTaskById("orphan")).isNull()
            // Everything around it survived.
            assertThat(dao.getProjectById("p1")).isNotNull()
            assertThat(db.taskDao.getTaskById("t1")).isNotNull()
            assertThat(db.subTaskDao.getSubTaskById("s1")).isNotNull()
        }

    private fun subTaskIntervalEntity(
        id: String,
        subTaskId: String,
        taskIntervalId: String,
        end: Long?,
        startedParentTimer: Boolean = false,
        projectId: String = "p1",
    ) = SubTaskIntervalEntity(
        subTaskIntervalId = id,
        parentSubTaskId = subTaskId,
        parentTaskIntervalId = taskIntervalId,
        parentProjectId = projectId,
        startDateTimeEpochMs = 0,
        endDateTimeEpochMs = end,
        durationMillis = end ?: 0L,
        startedParentTimer = startedParentTimer,
    )

    /** sub_task_intervals cascades from project_sub_tasks AND task_intervals — seed both. */
    private suspend fun seedSubTask(subTaskId: String = "s1", taskId: String = "t1") {
        seedTask(taskId)
        db.subTaskDao.upsertProjectSubTask(subTaskEntity(subTaskId, taskId, "seeded", updatedAt = 0))
        db.taskIntervalDao.upsertTaskInterval(intervalEntity("ti1", taskId, end = null))
    }

    @Test
    fun writesSubTaskIntervalsNestedThreeLevelsDown() =
        runBlocking {
            writer.upsertServerTree(
                projects = listOf(projectEntity("p1", updatedAt = 100)),
                tasks = listOf(taskEntity("t1", "p1", "from server", updatedAt = 100)),
                intervals = listOf(intervalEntity("ti1", "t1", end = 60_000)),
                subTasks = listOf(subTaskEntity("s1", "t1", "from server", updatedAt = 100)),
                subTaskIntervals = listOf(subTaskIntervalEntity("si1", "s1", "ti1", end = 600)),
            )

            // The last thing a fresh install could not recover.
            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("si1")?.durationMillis).isEqualTo(600L)
        }

    @Test
    fun preservesTheLocalStartedParentTimerFlagAcrossAPull() =
        runBlocking {
            seedSubTask()
            db.subTaskIntervalDao.upsertSubTaskInterval(
                subTaskIntervalEntity("si1", "s1", "ti1", end = 600, startedParentTimer = true),
            )

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = emptyList(),
                // The server has no column for the flag, so its copy always reads false.
                subTaskIntervals = listOf(subTaskIntervalEntity("si1", "s1", "ti1", end = 900)),
            )

            // Losing this would break "stopping this subtask also stops its parent task".
            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("si1")?.startedParentTimer).isEqualTo(true)
            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("si1")?.endDateTimeEpochMs).isEqualTo(900L)
        }

    @Test
    fun closesASubTaskIntervalTheServerSaysWasStoppedElsewhere() =
        runBlocking {
            seedSubTask()
            db.subTaskIntervalDao.upsertSubTaskInterval(subTaskIntervalEntity("si1", "s1", "ti1", end = null))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = emptyList(),
                subTaskIntervals = listOf(subTaskIntervalEntity("si1", "s1", "ti1", end = 60_000)),
            )

            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("si1")?.endDateTimeEpochMs).isEqualTo(60_000L)
        }

    @Test
    fun doesNotCloseASubTaskIntervalWhoseOwnChangeIsStillQueued() =
        runBlocking {
            seedSubTask()
            db.subTaskIntervalDao.upsertSubTaskInterval(subTaskIntervalEntity("si1", "s1", "ti1", end = null))
            queuePush("si1", entityType = "sub_task_interval")

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = emptyList(),
                subTaskIntervals = listOf(subTaskIntervalEntity("si1", "s1", "ti1", end = 60_000)),
            )

            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("si1")?.endDateTimeEpochMs).isNull()
        }

    @Test
    fun aQueuedTaskIntervalDoesNotShieldAnUnrelatedSubTaskInterval() =
        runBlocking {
            seedSubTask()
            db.subTaskIntervalDao.upsertSubTaskInterval(subTaskIntervalEntity("si1", "s1", "ti1", end = null))
            // Same id space, different level: the guard is per id, and these must not collide.
            queuePush("unrelated")

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = emptyList(),
                subTaskIntervals = listOf(subTaskIntervalEntity("si1", "s1", "ti1", end = 60_000)),
            )

            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("si1")?.endDateTimeEpochMs).isEqualTo(60_000L)
        }

    @Test
    fun skipsASubTaskIntervalWithEitherParentMissing() =
        runBlocking<Unit> {
            seedSubTask()

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = emptyList(),
                subTaskIntervals =
                    listOf(
                        subTaskIntervalEntity("no-subtask", "missing-subtask", "ti1", end = 1),
                        subTaskIntervalEntity("no-interval", "s1", "missing-interval", end = 1),
                        subTaskIntervalEntity("fine", "s1", "ti1", end = 1),
                    ),
            )

            // Either dangling reference would throw inside the transaction and lose the whole pull.
            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("no-subtask")).isNull()
            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("no-interval")).isNull()
            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("fine")).isNotNull()
        }

    @Test
    fun neverDeletesALocalOnlySubTaskInterval() =
        runBlocking<Unit> {
            seedSubTask()
            db.subTaskIntervalDao.upsertSubTaskInterval(subTaskIntervalEntity("local-only", "s1", "ti1", end = 1))

            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = emptyList(),
                subTasks = emptyList(),
                subTaskIntervals = emptyList(),
            )

            assertThat(db.subTaskIntervalDao.getSubTaskIntervalById("local-only")).isNotNull()
        }

    // ---- The cached total (ADR 0006) --------------------------------------------------------

    @Test
    fun aServerTaskRowWithAStaleTotalThatWinsLastWriteWins_endsAtTheIntervalSum() =
        runBlocking {
            seedTask()
            db.taskIntervalDao.upsertTaskInterval(intervalEntity("i1", "t1", end = 60_000))

            writer.upsertServerTree(
                projects = emptyList(),
                // Newer than the local row, so it wins, but its total never banked i1.
                tasks = listOf(taskEntity("t1", "p1", "from server", updatedAt = 100).copy(durationMillis = 10_000)),
                intervals = emptyList(),
            )

            val task = db.taskDao.getTaskById("t1")!!
            assertThat(task.title).isEqualTo("from server")
            assertThat(task.durationMillis).isEqualTo(60_000L)
        }

    @Test
    fun aClosedIntervalArrivingByPull_isBankedOnTaskAndSubTask() =
        runBlocking {
            seedTask()
            db.subTaskDao.upsertProjectSubTask(subTaskEntity("s1", "t1", "seeded", updatedAt = 0))
            db.taskIntervalDao.upsertTaskInterval(intervalEntity("i1", "t1", end = null))
            db.subTaskIntervalDao.upsertSubTaskInterval(
                SubTaskIntervalEntity("si1", "s1", "i1", "p1", 0, null, 0),
            )

            // Another device stopped the timer: the server sends both intervals closed.
            writer.upsertServerTree(
                projects = emptyList(),
                tasks = emptyList(),
                intervals = listOf(intervalEntity("i1", "t1", end = 81_000)),
                subTaskIntervals = listOf(SubTaskIntervalEntity("si1", "s1", "i1", "p1", 0, 81_000, 81_000)),
            )

            assertThat(db.taskDao.getTaskById("t1")!!.durationMillis).isEqualTo(81_000L)
            assertThat(db.subTaskDao.getSubTaskById("s1")!!.durationMillis).isEqualTo(81_000L)
            // Derived, so not an edit: the stamps stay where they were.
            assertThat(db.taskDao.getTaskById("t1")!!.updatedAtEpochMs).isEqualTo(0L)
            assertThat(db.subTaskDao.getSubTaskById("s1")!!.updatedAtEpochMs).isEqualTo(0L)
        }
}
