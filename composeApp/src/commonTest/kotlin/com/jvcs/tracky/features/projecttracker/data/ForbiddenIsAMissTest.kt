@file:OptIn(ExperimentalTime::class)

package com.jvcs.tracky.features.projecttracker.data

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.jvcs.tracky.core.domain.sync.PendingSyncOperation
import com.jvcs.tracky.core.domain.util.DataError
import com.jvcs.tracky.core.domain.util.Result
import com.jvcs.tracky.core.domain.util.isMissingOrForbidden
import com.jvcs.tracky.core.domain.util.isTransient
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.ExperimentalTime

/**
 * "Not there, or not yours" is `404 *_NOT_FOUND` in API v1 (tracky-shared-specs/docs/backend-v1-project-api.md §2).
 * The old API answered `403` for the same thing, so every case here runs against both statuses.
 *
 * Sync used to branch on `NOT_FOUND` alone, which made every one of those branches unreachable
 * against the real server. `403` fell through to the permanent-error case instead: a write whose
 * parent was missing was neither retried nor queued, so it silently never reached the server, and a
 * delete of a row the server had already dropped surfaced as a failure. These pin both directions.
 */
internal class ForbiddenIsAMissTest {

    private companion object {
        val MISSES = listOf(DataError.Remote.NOT_FOUND, DataError.Remote.FORBIDDEN)
    }

    @Test
    fun bothStatusesCountAsAMiss() {
        assertThat(DataError.Remote.FORBIDDEN.isMissingOrForbidden()).isTrue()
        assertThat(DataError.Remote.NOT_FOUND.isMissingOrForbidden()).isTrue()
        // A miss is not a reason to retry — the drain still drops it rather than looping.
        assertThat(DataError.Remote.FORBIDDEN.isTransient()).isFalse()
        assertThat(DataError.Remote.CONFLICT.isMissingOrForbidden()).isFalse()
        assertThat(DataError.Remote.BAD_REQUEST.isMissingOrForbidden()).isFalse()
    }

    @Test
    fun aTaskWhoseProjectTheServerDeniesIsQueued_notDropped() =
        runBlocking<Unit> {
            for (miss in MISSES) {
                val f = RepoFixture()
                f.db.seedProject("p1")
                f.remoteTask.failWith = miss

                f.taskRepository.upsertProjectTask(f.db.newTask("t1", "p1"))

                // Before the fix this fell through to the permanent-error branch and the task was lost.
                assertThat(
                    f.queue
                        .all()
                        .single()
                        .operationType,
                ).isEqualTo(PendingSyncOperation.OP_CREATE)
            }
        }

    @Test
    fun aSubTaskWhoseTaskTheServerDeniesIsQueued_notDropped() =
        runBlocking<Unit> {
            for (miss in MISSES) {
                val f = RepoFixture()
                f.seedProjectWithTask()
                f.remoteSubTask.postFailWith = miss

                f.subTaskRepository.upsertSubTask(f.db.newSubTask("s1", "t1", "p1"))

                assertThat(
                    f.queue
                        .all()
                        .single()
                        .entityId,
                ).isEqualTo("s1")
            }
        }

    @Test
    fun aSubTaskIntervalWhoseSubTaskTheServerDeniesIsQueued_notDropped() =
        runBlocking<Unit> {
            for (miss in MISSES) {
                val f = RepoFixture()
                f.seedProjectWithTaskAndSubTask()
                f.remoteSubTaskInterval.postFailWith = miss

                f.subTaskIntervalRepository.createSubTaskInterval(
                    f.db.newSubTaskInterval("si1", "s1", "ti1", "p1"),
                )

                // Tracked time is exactly what must never be dropped on a miss.
                assertThat(
                    f.queue
                        .all()
                        .single()
                        .entityId,
                ).isEqualTo("si1")
            }
        }

    @Test
    fun deletingASubTaskTheServerAlreadyDroppedReportsSuccess() =
        runBlocking<Unit> {
            for (miss in MISSES) {
                val f = RepoFixture()
                f.seedProjectWithTaskAndSubTask()
                f.remoteSubTask.deleteFailWith = miss

                val result = f.subTaskRepository.deleteSubTask("s1")

                // The local delete stands and there is nothing left to push, so this is not a failure.
                assertThat(result is Result.Success, name = "$miss was $result").isTrue()
                assertThat(f.queue.all().isEmpty()).isTrue()
            }
        }

    @Test
    fun deletingATaskTheServerAlreadyDroppedReportsSuccess() =
        runBlocking<Unit> {
            for (miss in MISSES) {
                val f = RepoFixture()
                f.seedProjectWithTask()
                f.remoteTask.failWith = miss

                val result = f.taskRepository.deleteProjectTask("p1", "t1")

                assertThat(result is Result.Success, name = "$miss was $result").isTrue()
                assertThat(f.queue.all().isEmpty()).isTrue()
            }
        }
}
