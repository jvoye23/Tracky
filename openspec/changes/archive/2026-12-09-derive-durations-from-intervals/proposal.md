# Proposal: Derive tracked durations from intervals

## Why

Testing on a Pixel 8 Pro found two bugs in the project "Fortbildung":

1. **The project overview total does not tick while a subtask is timed.**
   `ProjectOverviewViewModel.withRunningTimer` matches the running timer only against task ids.
   When a subtask is timed, `TimeManager.taskStates` is keyed by the subtask id, so nothing
   matches. The overview also loads tasks without their subtasks (`ProjectWithTasksEntity`), so it
   could not apply the subtask's live value even if it matched.
2. **Pausing sets the shown time back by a minute or two.**
   - While a timer runs, the shown time is the sum of closed intervals plus the open span
     (`RunningTimer.bankedDuration`).
   - Once it is paused, the shown time is the running total stored on the row
     (`project_tasks.durationMillis` / `project_sub_tasks.durationMillis`).
   - These two numbers drift apart. On the device, "Modul 2" stores 981 s against 1063 s of closed
     intervals, and "Elite Training" stores 2477 s against 2558 s. Each gap is the same 81 s
     interval, which was never added to the stored totals.
   - The row total can drift in several ways:
     - Some stop paths bank time locally but never push the row.
     - Server echoes close intervals without banking them.
     - Banking does not bump `updatedAtEpochMs`, so a pull of a stale server row wins
       last-write-wins.

These are two sources of truth for one number. The product rule says to count each interval once,
so the intervals should be the only source.

## What Changes

- Every tracked duration a screen or export reads for a task or subtask is the **sum of its closed
  intervals**, the same definition `RunningTimer.bankedDuration` already uses. The running total
  stored on the row is no longer read for display.
- **Running vs. paused:** while running, the value is closed intervals plus the open span. Once
  paused, it is closed intervals only. Because the closed interval equals the span that was just
  showing, pausing no longer moves the number.
- The row column `durationMillis` stays in the schema and on the wire, but it becomes a cache of
  that sum:
  - Closing an interval recomputes it instead of incrementing it.
  - A pull merge recomputes it for the rows it touched.
  - The value pushed to the server is therefore always the derived one.
- A Room migration repairs rows that have already drifted, such as Fortbildung's, by recomputing
  every stored total once.
- The project overview loads each task with its subtasks and intervals. It applies the running
  timer the same way the project detail screen does: a running subtask ticks its task's total and
  the project total. Both screens share one overlay function, so they cannot drift apart again.
- A new ADR records the decision: tracked duration is derived from intervals, and the row total
  is a cache.

Nothing here is **BREAKING**:
- The wire contract is unchanged: `durationMillis` is still sent and accepted.
- No screen, copy or layout changes.

## Capabilities

### New Capabilities

- `time-tracking/tracked-duration`: How the mobile client computes the tracked duration it shows
  for a subtask, task and project, both at rest and while a timer runs, and how that value stays
  consistent across pausing, sync and screens.

### Modified Capabilities

None. `api-client/error-handling` is unaffected.

### Shared-spec requirements

The `tracky-shared-specs` store currently holds no spec requirements (`openspec/specs/` there is
empty), so there is no spec ID to cite. This change depends on these sections of its API
contract, `docs/Documentation.md`, which it does not modify:
- **Timer (`/api/v1/timer`)**: stop and supersede semantics. A stop closes the interval with a
  duration computed from its own start, and stopping a task also closes its open subtask interval.
- **Task Intervals / SubTask Intervals**: a closed interval carries `endDateTimeUtc` and
  `durationMillis`.
- **Project Tasks / Project SubTasks**: `durationMillis` on the row is optional, and the client
  sends it on every `PUT`.

## Impact

- **Presentation:**
  - `ProjectOverviewViewModel`: the running-timer overlay.
  - `ProjectDetailViewModel`: its overlay moves into a shared function.
  - `ProjectUi`: no behavior change.
- **Data:**
  - Task and subtask mappers in `features/project/data/mappers/` derive durations from intervals.
  - `RoomLocalProjectDataSource.getActiveProjects` reads the task tree.
  - `IntervalClosing.kt` recomputes the cache instead of incrementing it.
  - `ServerTreeWriter` recomputes the cache for the rows a merge touched.
- **Database:**
  - New `TaskDao` / `SubTaskDao` queries to recompute the cached totals.
  - Remove `addTaskDuration` / `addSubTaskDuration` and the unused `updateTaskDuration` path.
  - Migration 19 → 20 repairs drifted totals. It changes data only; the schema is unchanged.
- **Export:** PDF and JSON reports read the derived durations, so they pick up the same fix.
- **Docs:** new `docs/decisions/0006-*.md` and an update to the index.
- **Server:** no change.
  - The server's stored row totals for Fortbildung stay stale until the next push of each row.
  - Clients on this version ignore those totals.
