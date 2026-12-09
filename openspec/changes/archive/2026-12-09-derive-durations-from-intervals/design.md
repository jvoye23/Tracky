# Design

## Context

See proposal.md, "Why", for the two bugs and the evidence from the device database. This section
covers only the state of the code that shapes the approach.

- **Where durations come from today:**
  - `RunningTimer.bankedDuration` already comes from closed intervals, through
    `TaskDao.getBankedTaskDuration` and `SubTaskDao.getBankedSubTaskDuration`. The KDoc on
    `getBankedTaskDuration` explains why the row total is unreliable.
  - Every rest-state value still comes from the row's `durationMillis`, through the mappers in
    `features/project/data/mappers/ProjectTaskMapper.kt` and `SubTaskMapper.kt`.
- **How the row total is maintained:**
  - Closing an interval increments it, in `IntervalClosing.kt` through `addTaskDuration` /
    `addSubTaskDuration`, without bumping `updatedAtEpochMs`.
  - A pull merge, `ServerTreeWriter`, overwrites it with the server's value whenever the server
    row wins last-write-wins.
- **What each screen loads:**
  - The project overview reads `ProjectWithTasksEntity`: bare tasks with no subtasks and no
    intervals.
  - The project detail screen reads `ProjectWithTaskTreeEntity`: tasks with intervals, and
    subtasks with their intervals.
- **How the live value is overlaid:**
  - `TimeManager.taskStates` is keyed by the timed entity's id, which is the subtask id when a
    subtask is timed.
  - The detail screen's overlay (`ProjectDetailViewModel.updateUiWithTimerValues`) handles
    subtasks.
  - The overview's overlay (`ProjectOverviewViewModel.withRunningTimer`) handles tasks only.
- Room is at schema version 19.

## Goals / Non-Goals

**Goals:**

- One definition of tracked duration, closed-interval sum, used by every reader:
  - display
  - export
  - running-timer banking
  - the value pushed to the server
- The overview and the detail screen produce the same numbers from the same overlay code.

**Non-Goals:**

- **New pushes for the stop paths.**
  - These paths do not push a row today:
    - `stopProjectTask` does not push the subtask row it banked.
    - A subtask stop with `startedParentTimer = false` does not push the parent task.
  - This change does not add those pushes. With durations derived on every client, a stale server
    row total is no longer visible, and the derived total goes out with that row's next push.
- **Server-side recomputation** of row totals, which is backend scope.
- **`projects.totalDuration`.** It is not used for the overview or detail total
  (`ProjectUi.totalProjectDurationMillis` sums the tasks), and this change leaves it alone.
- **`isForeign` on the overview.** Today the overview never sets it, and the shared overlay will set
  it the same way the detail screen does. That is a side effect, not a goal. The overview does not
  render Pause, so nothing visible changes.
- **The `startedParentTimer = 0` anomaly** seen on the device. It does not affect derived totals, so
  it gets its own investigation if wanted.

## Decisions

### D1: Derive in the data mappers, from the intervals already loaded

- **Rule:** wherever a relation that carries intervals is mapped to the domain, `durationMillis`
  becomes `sum(durationMillis of intervals with an end)`.
  - The relations: `TaskWithIntervals`, `TaskWithSubTasks`, `SubTaskWithIntervals`.
  - One small domain helper, for example `closedDurationMillis()`, holds this definition so the
    mappers and tests share it.
- **Mappers without intervals:** `ProjectTaskEntity.toProjectTask()` and
  `ProjectSubTaskEntity.toProjectSubTask()` keep reading the column. D3 keeps that column equal to
  the same sum.
- **Why the mappers, and not SQL views or computed columns:**
  - The intervals are already in memory for every screen that shows a duration, after D2.
  - The mapper is the one place every reader passes through.
  - A view would mean a schema change and a second definition in SQL.
- **Alternative rejected:** compute the sum in `ProjectUiMapper`, in presentation. Export and other
  domain consumers would keep reading the drifted value.

### D2: The overview reads the task tree and shares the detail screen's overlay

- **Read path:** `RoomLocalProjectDataSource.getActiveProjects` switches from
  `getActiveProjectsWithTasks()` (`ProjectWithTasksEntity`) to a new
  `getActiveProjectsWithTaskTree()` (`ProjectWithTaskTreeEntity`), with the same `WHERE` clause.
  `observeLastTrackedEnds` stays as it is.
- **Shared overlay:** the overlay in `ProjectDetailViewModel.updateUiWithTimerValues` moves into a
  pure function in `features/project/presentation/` (for example,
  `ProjectUi.withTimerStates(Map<String, TimerState>)`), and both view models call it. Its
  behavior:
  - It overlays subtasks by id and tasks by id.
  - It derives a task's running flag and `isForeign` from its subtasks when the task has any.
- **Why it ticks:** `ProjectUi.displayDurationMillis` already folds subtasks, so a running
  subtask's live value reaches the task total and the project total without new code.
- **Alternative rejected:** keep bare tasks on the overview, and overlay through
  `TimeManager.tick`. `RunningTimer.task.id` names the parent, so the task's total could be shifted
  by the open span. The overview would still compute a task total from a different source than the
  detail screen, which is the kind of split that caused this bug.
- **Trade-off:** the overview now loads every interval of every active project. See Risks.

### D3: The row column becomes a cache, recomputed and never incremented

- **New DAO queries** replace `addTaskDuration` / `addSubTaskDuration`:

  ```sql
  UPDATE project_tasks SET durationMillis =
    (SELECT COALESCE(SUM(durationMillis), 0) FROM task_intervals
     WHERE parentTaskId = :taskId AND endDateTimeEpochMs IS NOT NULL)
  WHERE projectTaskId = :taskId
  ```

  `SubTaskDao` gets the same query against `sub_task_intervals`.
- **Where the recompute runs:**
  - `IntervalClosing.kt` calls it after it upserts the closed interval, inside the same
    transaction as today.
  - `ServerTreeWriter.merge` calls it, after the rows and intervals are merged, for every task and
    subtask id that appears in the merged rows or intervals. This covers both cases:
    - A server row that won last-write-wins with a stale total.
    - A closing interval that arrived through an echo or a pull.
- **No `updatedAtEpochMs` bump.** The total is derived, not a user edit. Bumping the stamp would
  make a recompute beat a real edit from another device in last-write-wins.
- **Push:** the push paths read the row and send its `durationMillis`, so they send the derived
  total with no change. This satisfies the spec requirement "The client sends the derived total to
  the server".
- **Dead code:** remove `TaskDao.updateTaskDuration`,
  `LocalTaskDataSource.updateTaskDuration` and `ProjectTaskRepository.updateProjectTaskDuration`.
  `grep` finds no callers outside their own chain, and they write the column without the
  intervals.
- **Alternative rejected:** drop the column. It is part of the wire contract, and the schema change
  is not worth it while the column stays useful as the value to push.

### D4: Repair with a data-only migration, 19 → 20

`MIGRATION_19_20` runs two `UPDATE ... SET durationMillis = (SELECT COALESCE(SUM...))` statements,
one for all tasks and one for all subtasks. The schema is unchanged. An exported `20.json` is still
needed because Room records the version.

- **Why a migration, not a startup job:** it runs exactly once, inside Room's migration
  transaction, before any screen reads. It is also testable the same way as the existing
  `Migration*Test` files.
- **Foreign keys:** no table is rebuilt, so the "foreign keys are off during migrations" concern
  does not apply.

### D5: Record the decision in ADR 0006

Add `docs/decisions/0006-tracked-duration-derived-from-intervals.md` (MADR, status `proposed`),
and add a row to the index. ADR 0001 says elapsed time is "computed … on each device", and this
extends the same principle to the at-rest total. It refines ADR 0001 rather than superseding it.

## Risks / Trade-offs

- **[The overview loads all intervals of all active projects]**
  - **Mitigation:** each `@Relation` query is indexed by parent id, and a personal tracker holds
    hundreds to low thousands of intervals.
  - If profiling shows a problem, replace the tree read with one aggregate query (sum of closed
    intervals grouped by task or subtask) combined like `observeLastTrackedEnds`. The overlay
    function is unaffected.
- **[The server keeps stale row totals until each row is pushed again]**
  - This version never displays the server row total, so only an older client version would show
    it. It heals on the next stop of that task or subtask.
- **[A recompute in `ServerTreeWriter` runs on every pull]**
  - **Mitigation:** it is scoped to the ids in the delta. A delta is usually a handful of rows.
- **[Mappers without intervals still read the column]**
  - Correct only because D3 and D4 keep the column equal to the sum.
  - **Mitigation:** a test asserts the column equals the sum after:
    - a local close
    - an echo close
    - a stale server row winning a pull
- **[A changed number on upgrade]**
  - Users with drifted data see their totals rise once, to the true sum. This is the intended
    repair, but it is visible.

## Migration Plan

1. Ship the release with `MIGRATION_19_20`. It repairs the data on first open.
2. **Rollback:** a downgrade is not supported by Room. The repaired values are correct under the
   old code too, because it reads the column, so reverting the code alone is safe.
