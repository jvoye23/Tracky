package com.jvcs.tracky.features.project.presentation.models

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.jvcs.tracky.core.domain.util.TimerState
import com.jvcs.tracky.features.project.presentation.fakes.project
import com.jvcs.tracky.features.project.presentation.fakes.subTask
import com.jvcs.tracky.features.project.presentation.fakes.task
import com.jvcs.tracky.features.project.presentation.mappers.toProjectUi
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds

/** The overlay both the overview and the detail screen lay over a project read from Room. */
class ProjectUiTimerOverlayTest {

    private fun running(millis: Long, isForeign: Boolean = false) =
        TimerState(isRunning = true, totalDuration = millis.milliseconds, isForeign = isForeign)

    @Test
    fun aRunningSubTaskTicksItsTaskAndTheProjectTotal() {
        val ui =
            project(
                tasks =
                    listOf(
                        task(
                            id = "t1",
                            subTasks =
                                listOf(
                                    subTask(id = "s1").copy(durationMillis = 1_000L),
                                    subTask(id = "s2").copy(durationMillis = 2_000L),
                                ),
                        ),
                        task(id = "t2").copy(durationMillis = 500L),
                    ),
            ).toProjectUi()

        // The map is keyed by the subtask's own id, the way TimeManager keys a timed subtask.
        val overlaid = ui.withTimerStates(mapOf("s2" to running(2_750L, isForeign = true)))

        val t1 = overlaid.projectTasks!!.first { it.projectTaskId == "t1" }
        val s2 = t1.subTasks.first { it.projectSubTaskId == "s2" }
        assertThat(s2.durationMillis).isEqualTo(2_750L)
        assertThat(s2.isTimerRunning).isTrue()
        assertThat(t1.isTimerRunning).isTrue()
        assertThat(t1.isForeign).isTrue()
        assertThat(t1.displayDurationMillis).isEqualTo(3_750L)
        assertThat(overlaid.totalProjectDurationMillis).isEqualTo(4_250L)
    }

    @Test
    fun aRunningTaskWithoutSubTasksTicksItselfAndTheProjectTotal() {
        val ui =
            project(
                tasks =
                    listOf(
                        task(id = "t1").copy(durationMillis = 1_000L),
                        task(id = "t2").copy(durationMillis = 500L),
                    ),
            ).toProjectUi()

        val overlaid = ui.withTimerStates(mapOf("t1" to running(1_400L)))

        val t1 = overlaid.projectTasks!!.first { it.projectTaskId == "t1" }
        assertThat(t1.durationMillis).isEqualTo(1_400L)
        assertThat(t1.isTimerRunning).isTrue()
        assertThat(t1.isForeign).isFalse()
        assertThat(overlaid.totalProjectDurationMillis).isEqualTo(1_900L)
    }

    @Test
    fun withNoRunningTimerTheStoredValuesStand() {
        val ui =
            project(
                tasks =
                    listOf(
                        task(id = "t1", subTasks = listOf(subTask(id = "s1").copy(durationMillis = 1_000L))),
                        task(id = "t2").copy(durationMillis = 500L),
                    ),
            ).toProjectUi()

        val overlaid = ui.withTimerStates(emptyMap())

        assertThat(overlaid.totalProjectDurationMillis).isEqualTo(1_500L)
        assertThat(overlaid.anyTimerRunning).isFalse()
    }
}
