package com.jvcs.tracky.features.project.presentation.models

import com.jvcs.tracky.core.domain.util.TimerState

/**
 * Lays the live timer values from TimeManager.taskStates over a project read from Room.
 *
 * The map is keyed by the timed entity's id — a subtask's id when a subtask is timed — so subtasks
 * and tasks are both looked up by their own id. Every screen that shows a project's totals goes
 * through here, so the overview and the detail screen cannot compute a running total differently.
 */
fun ProjectUi.withTimerStates(timerStates: Map<String, TimerState>): ProjectUi =
    copy(projectTasks = projectTasks?.map { it.withTimerStates(timerStates) })

private fun ProjectTaskUi.withTimerStates(timerStates: Map<String, TimerState>): ProjectTaskUi {
    val updatedSubTasks = subTasks.map { it.withTimerStates(timerStates) }

    // A task with subtasks is timed only through them: it runs while any of them runs, and its
    // displayed duration is their sum (displayDurationMillis), so it deliberately gets no
    // TimeManager entry of its own — one would double-count.
    if (updatedSubTasks.isNotEmpty()) {
        return copy(
            isTimerRunning = updatedSubTasks.any { it.isTimerRunning },
            // A task timed through its subtasks inherits their provenance.
            isForeign = updatedSubTasks.any { it.isTimerRunning && it.isForeign },
            subTasks = updatedSubTasks,
        )
    }
    val timerState = timerStates[projectTaskId]
    return if (timerState != null && timerState.isRunning) {
        copy(
            durationMillis = timerState.totalDuration.inWholeMilliseconds,
            isTimerRunning = true,
            isForeign = timerState.isForeign,
            subTasks = updatedSubTasks,
        )
    } else {
        // Not running: keep the value read from Room, so a stopped timer does not flicker to 0.
        copy(isTimerRunning = false, isForeign = false, subTasks = updatedSubTasks)
    }
}

private fun ProjectSubTaskUi.withTimerStates(timerStates: Map<String, TimerState>): ProjectSubTaskUi {
    val timerState = timerStates[projectSubTaskId]
    return if (timerState != null && timerState.isRunning) {
        copy(
            durationMillis = timerState.totalDuration.inWholeMilliseconds,
            isTimerRunning = true,
            isForeign = timerState.isForeign,
        )
    } else {
        copy(isTimerRunning = false, isForeign = false)
    }
}
