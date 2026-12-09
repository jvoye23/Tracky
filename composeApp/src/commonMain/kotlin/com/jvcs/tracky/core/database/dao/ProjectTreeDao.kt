package com.jvcs.tracky.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import com.jvcs.tracky.core.database.relation.ProjectLastTrackedEntity
import com.jvcs.tracky.core.database.relation.ProjectWithTaskTreeEntity
import com.jvcs.tracky.core.database.relation.ProjectWithTasksEntity
import kotlinx.coroutines.flow.Flow

/** Projects read together with the rows under them. */
@Dao
interface ProjectTreeDao {

    @Transaction
    @Query("SELECT * FROM projects")
    fun getProjectsWithTasks(): Flow<List<ProjectWithTasksEntity>>

    /**
     * The overview read: active projects with each task's intervals and subtasks, so a running
     * subtask can tick its task's and project's totals there as it does on the detail screen.
     */
    @Transaction
    @Query("SELECT * FROM projects WHERE isArchived = 0 AND isFinished = 0 AND trashedAtEpochMs IS NULL")
    fun getActiveProjectsWithTaskTree(): Flow<List<ProjectWithTaskTreeEntity>>

    @Query("SELECT * FROM projects WHERE isArchived = 1 AND trashedAtEpochMs IS NULL ORDER BY projectId ASC")
    fun getArchivedProjectsWithTasks(): Flow<List<ProjectWithTasksEntity>>

    @Transaction
    @Query("SELECT * FROM projects WHERE trashedAtEpochMs IS NOT NULL ORDER BY trashedAtEpochMs DESC")
    fun getTrashedProjectsWithTasks(): Flow<List<ProjectWithTasksEntity>>

    @Query(
        "SELECT * FROM projects WHERE isArchived = 0 AND isFinished = 0 AND trashedAtEpochMs IS NULL AND isPinned = 1",
    )
    fun getPinnedProjectsWithTasks(): Flow<List<ProjectWithTasksEntity>>

    /**
     * The end of each project's last closed task interval that banked time; projects that never
     * tracked any are absent. Mirrors lastTrackedEnd, which derives the same from a loaded tree.
     */
    @Query(
        "SELECT parentProjectId AS projectId, MAX(endDateTimeEpochMs) AS lastTrackedEndEpochMs " +
            "FROM task_intervals WHERE endDateTimeEpochMs IS NOT NULL AND durationMillis > 0 " +
            "GROUP BY parentProjectId",
    )
    fun observeLastTrackedEnds(): Flow<List<ProjectLastTrackedEntity>>

    @Transaction
    @Query("SELECT * FROM projects WHERE projectId = :projectId")
    suspend fun getProjectWithTasksById(projectId: String): ProjectWithTasksEntity?

    /** The detail-screen read: tasks arrive hydrated with their intervals and subtasks. */
    @Transaction
    @Query("SELECT * FROM projects WHERE projectId = :projectId")
    suspend fun getProjectWithTaskTreeById(projectId: String): ProjectWithTaskTreeEntity?

    /**
     * The same tree, streamed. A sync writes another device's rows straight into these tables, so
     * the detail screen has to hear about it the way every other screen does — by observing Room
     * rather than by re-reading on a trigger someone has to remember to fire.
     */
    @Transaction
    @Query("SELECT * FROM projects WHERE projectId = :projectId")
    fun observeProjectWithTaskTreeById(projectId: String): Flow<ProjectWithTaskTreeEntity?>

    /**
     * Every project with its whole tree - archived and trashed included - in one transaction, so the
     * read is a consistent snapshot rather than one assembled while timers keep writing.
     */
    @Transaction
    @Query("SELECT * FROM projects")
    suspend fun getAllProjectsWithTaskTree(): List<ProjectWithTaskTreeEntity>
}
