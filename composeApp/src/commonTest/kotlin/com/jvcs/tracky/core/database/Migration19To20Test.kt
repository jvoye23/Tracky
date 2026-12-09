package com.jvcs.tracky.core.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Exercises [TrackyDatabase.MIGRATION_19_20], which repairs stored task and subtask totals that
 * drifted from their intervals (ADR 0006). Data only: every total becomes the sum of its closed
 * intervals, and no interval or stamp changes.
 *
 * The connection is opened raw rather than through Room so the v19 schema can be built verbatim
 * from the exported `19.json`, exactly as [Migration18To19Test] does.
 */
class Migration19To20Test {

    private lateinit var connection: SQLiteConnection

    @BeforeTest
    fun setUp() {
        connection = BundledSQLiteDriver().open(":memory:")
        createSchemaV19()
        seedV19()
    }

    @AfterTest
    fun tearDown() {
        connection.close()
    }

    // The v19 DDL for the tables this migration reads or writes, copied from
    // composeApp/schemas/…/19.json.
    private fun createSchemaV19() {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `projects` (`projectId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`description` TEXT, `color` INTEGER, `totalDuration` INTEGER, " +
                "`startDateTimeEpochMs` INTEGER NOT NULL, `isFinished` INTEGER NOT NULL, " +
                "`useLightTextColor` INTEGER NOT NULL, `endDateTimeEpochMs` INTEGER, " +
                "`isArchived` INTEGER NOT NULL, `trashedAtEpochMs` INTEGER, `isPinned` INTEGER NOT NULL, " +
                "`updatedAtEpochMs` INTEGER, `sortIndex` INTEGER, PRIMARY KEY(`projectId`))",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `project_tasks` (`projectTaskId` TEXT NOT NULL, " +
                "`parentProjectId` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT, " +
                "`durationMillis` INTEGER NOT NULL, `startDateTimeEpochMs` INTEGER NOT NULL, " +
                "`endDateTimeEpochMs` INTEGER, `isFinished` INTEGER NOT NULL, " +
                "`isTimerRunning` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER, `sortIndex` INTEGER, " +
                "PRIMARY KEY(`projectTaskId`), " +
                "FOREIGN KEY(`parentProjectId`) REFERENCES `projects`(`projectId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `task_intervals` (`intervalId` TEXT NOT NULL, " +
                "`parentTaskId` TEXT NOT NULL, `parentProjectId` TEXT NOT NULL, " +
                "`startDateTimeEpochMs` INTEGER NOT NULL, `endDateTimeEpochMs` INTEGER, " +
                "`durationMillis` INTEGER NOT NULL, `startedByDeviceId` TEXT, PRIMARY KEY(`intervalId`), " +
                "FOREIGN KEY(`parentTaskId`) REFERENCES `project_tasks`(`projectTaskId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`parentProjectId`) REFERENCES `projects`(`projectId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `project_sub_tasks` (`projectSubTaskId` TEXT NOT NULL, " +
                "`parentProjectTaskId` TEXT NOT NULL, `parentProjectId` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `description` TEXT, `durationMillis` INTEGER, " +
                "`isTimerRunning` INTEGER NOT NULL, `startDateTimeEpochMs` INTEGER NOT NULL, " +
                "`endDateTimeEpochMs` INTEGER, `isFinished` INTEGER NOT NULL, " +
                "`updatedAtEpochMs` INTEGER, `sortIndex` INTEGER, PRIMARY KEY(`projectSubTaskId`), " +
                "FOREIGN KEY(`parentProjectTaskId`) REFERENCES `project_tasks`(`projectTaskId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`parentProjectId`) REFERENCES `projects`(`projectId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `sub_task_intervals` (`subTaskIntervalId` TEXT NOT NULL, " +
                "`parentSubTaskId` TEXT NOT NULL, `parentTaskIntervalId` TEXT NOT NULL, " +
                "`parentProjectId` TEXT NOT NULL, `startDateTimeEpochMs` INTEGER NOT NULL, " +
                "`endDateTimeEpochMs` INTEGER, `durationMillis` INTEGER NOT NULL, " +
                "`startedParentTimer` INTEGER NOT NULL DEFAULT 0, `startedByDeviceId` TEXT, " +
                "PRIMARY KEY(`subTaskIntervalId`), " +
                "FOREIGN KEY(`parentSubTaskId`) REFERENCES `project_sub_tasks`(`projectSubTaskId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`parentTaskIntervalId`) REFERENCES `task_intervals`(`intervalId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`parentProjectId`) REFERENCES `projects`(`projectId`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }

    /**
     * The drift seen on a device: task t1 and subtask s1 store 981 s, but their closed intervals
     * hold 1063 s — an 81 s interval never banked. Both also have an open interval, which must not
     * count. Task t2 has no intervals and a stray stored total; subtask s2 was never timed (NULL).
     */
    private fun seedV19() {
        connection.execSQL(
            "INSERT INTO projects (projectId, title, startDateTimeEpochMs, isFinished, " +
                "useLightTextColor, isArchived, isPinned) VALUES ('p1', 'Fortbildung', 0, 0, 0, 0, 0)",
        )
        connection.execSQL(
            "INSERT INTO project_tasks (projectTaskId, parentProjectId, title, durationMillis, " +
                "startDateTimeEpochMs, isFinished, isTimerRunning, updatedAtEpochMs) VALUES " +
                "('t1', 'p1', 'Elite Training', 981000, 0, 0, 1, 500), " +
                "('t2', 'p1', 'Untimed', 4000, 0, 0, 0, 600)",
        )
        connection.execSQL(
            "INSERT INTO project_sub_tasks (projectSubTaskId, parentProjectTaskId, parentProjectId, " +
                "title, durationMillis, isTimerRunning, startDateTimeEpochMs, isFinished, updatedAtEpochMs) " +
                "VALUES ('s1', 't1', 'p1', 'Modul 2', 981000, 1, 0, 0, 700), " +
                "('s2', 't1', 'p1', 'Modul 3', NULL, 0, 0, 0, 800)",
        )
        connection.execSQL(
            "INSERT INTO task_intervals (intervalId, parentTaskId, parentProjectId, " +
                "startDateTimeEpochMs, endDateTimeEpochMs, durationMillis) VALUES " +
                "('i1', 't1', 'p1', 0, 982000, 982000), " +
                "('i2', 't1', 'p1', 1000000, 1081000, 81000), " +
                "('i-open', 't1', 'p1', 2000000, NULL, 7000)",
        )
        connection.execSQL(
            "INSERT INTO sub_task_intervals (subTaskIntervalId, parentSubTaskId, parentTaskIntervalId, " +
                "parentProjectId, startDateTimeEpochMs, endDateTimeEpochMs, durationMillis) VALUES " +
                "('si1', 's1', 'i1', 'p1', 0, 982000, 982000), " +
                "('si2', 's1', 'i2', 'p1', 1000000, 1081000, 81000), " +
                "('si-open', 's1', 'i-open', 'p1', 2000000, NULL, 7000)",
        )
    }

    private fun queryLong(sql: String): Long? {
        val statement = connection.prepare(sql)
        try {
            return if (statement.step() && !statement.isNull(0)) statement.getLong(0) else null
        } finally {
            statement.close()
        }
    }

    private fun taskTotal(id: String) =
        queryLong("SELECT durationMillis FROM project_tasks WHERE projectTaskId = '$id'")

    private fun subTaskTotal(id: String) =
        queryLong("SELECT durationMillis FROM project_sub_tasks WHERE projectSubTaskId = '$id'")

    @Test
    fun driftedTotalsAreRepairedToTheirClosedIntervals() {
        TrackyDatabase.MIGRATION_19_20.migrate(connection)

        assertThat(taskTotal("t1")).isEqualTo(1_063_000L)
        assertThat(subTaskTotal("s1")).isEqualTo(1_063_000L)
    }

    @Test
    fun aRowWithNoClosedIntervalsGetsZero() {
        TrackyDatabase.MIGRATION_19_20.migrate(connection)

        assertThat(taskTotal("t2")).isEqualTo(0L)
        assertThat(subTaskTotal("s2")).isEqualTo(0L)
    }

    @Test
    fun intervalsAndStampsAreUnchanged() {
        val intervalsBefore = intervalFingerprint()

        TrackyDatabase.MIGRATION_19_20.migrate(connection)

        assertThat(intervalFingerprint()).isEqualTo(intervalsBefore)
        // A derived total is not an edit, so it must not win last-write-wins against a real one.
        assertThat(queryLong("SELECT updatedAtEpochMs FROM project_tasks WHERE projectTaskId = 't1'")).isEqualTo(500L)
        assertThat(
            queryLong("SELECT updatedAtEpochMs FROM project_sub_tasks WHERE projectSubTaskId = 's1'"),
        ).isEqualTo(700L)
    }

    /** Every interval column that could carry time, summed, so any change to one shows up. */
    private fun intervalFingerprint(): List<Long?> =
        listOf(
            queryLong("SELECT count(*) FROM task_intervals WHERE endDateTimeEpochMs IS NULL"),
            queryLong("SELECT SUM(durationMillis) + SUM(COALESCE(endDateTimeEpochMs, 0)) FROM task_intervals"),
            queryLong("SELECT count(*) FROM sub_task_intervals WHERE endDateTimeEpochMs IS NULL"),
            queryLong("SELECT SUM(durationMillis) + SUM(COALESCE(endDateTimeEpochMs, 0)) FROM sub_task_intervals"),
        )
}
