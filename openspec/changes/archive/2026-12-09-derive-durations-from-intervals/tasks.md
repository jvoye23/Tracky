# Tasks

Each numbered group is planned as one PR of at most 400 net added lines, stacked in this order
(see the `stacked-pr-slicer` skill). Groups 1 and 2 are independent of each other. Group 3 needs
group 2.

## 1. Overview ticks for a running subtask (bug 1)

- [x] 1.1 Add `ProjectTreeDao.getActiveProjectsWithTaskTree()`: the same `WHERE` clause as
  `getActiveProjectsWithTasks()`, returning `ProjectWithTaskTreeEntity`. Switch
  `RoomLocalProjectDataSource.getActiveProjects` to it, keeping the `observeLastTrackedEnds`
  combine. Verify with a test that an active project's tasks arrive with their subtasks and
  intervals.
- [x] 1.2 Extract the overlay in `ProjectDetailViewModel.updateUiWithTimerValues` into one pure
  presentation function, for example `ProjectUi.withTimerStates(Map<String, TimerState>)`. It
  overlays subtasks by id and tasks by id, and derives a task's running flag and `isForeign` from
  its subtasks. Make `ProjectDetailViewModel` call it. Verify that `ProjectDetailViewModelTest`
  still passes unchanged, and add unit tests for the function covering three cases:
  - a running subtask
  - a running task without subtasks
  - no running timer
- [x] 1.3 Replace `ProjectOverviewViewModel.withRunningTimer` with the shared function. Verify with
  a `ProjectOverviewViewModelTest` case: a running subtask's `TimerState` advances, and the
  project's `totalProjectDurationMillis` advances by the same amount. This regression test fails
  before the change.
- [x] 1.4 Verify the group: `./gradlew :composeApp:compileCommonMainKotlinMetadata
  :composeApp:iosSimulatorArm64Test ktlintCheck detekt` passes.

## 2. Durations derived from closed intervals (bug 2)

- [x] 2.1 Add a domain helper that sums the `durationMillis` of closed intervals (`end != null`)
  for task and subtask interval lists. Verify with unit tests: empty list, an open interval
  ignored, several closed intervals summed.
- [x] 2.2 In `ProjectTaskMapper.kt` (`TaskWithIntervals`, `TaskWithSubTasks`) and
  `SubTaskMapper.kt` (`SubTaskWithIntervals`), set `durationMillis` from the helper instead of the
  row column. Extend `ProjectTaskMapperTest` / `SubTaskMapperTest` with a row whose column (981 s)
  disagrees with its intervals (1063 s), and assert 1063 s.
- [x] 2.3 Add `TaskDao.recomputeTaskDuration(taskId)` and
  `SubTaskDao.recomputeSubTaskDuration(subTaskId)`. Each sets the column to the sum of closed
  intervals, as in design D3, and leaves `updatedAtEpochMs` alone. In `IntervalClosing.kt`,
  replace `addTaskDuration` / `addSubTaskDuration` with them, then delete the `add*Duration`
  queries. Verify with `RoomLocalSubTaskDataSourceStopTest` and a task stop test: after a stop,
  the column equals the interval sum, including when the column had drifted before the stop.
- [x] 2.4 In `ServerTreeWriter.merge`, after rows and intervals are merged, recompute the cached
  total for every task id and subtask id in the merged rows or intervals. Verify with
  `ServerTreeWriterPullMergeTest` cases:
  - a server task row with a stale `durationMillis` that wins last-write-wins
  - a closed interval arriving by pull

  In both, the local column ends equal to the interval sum.
- [x] 2.5 Add a pause regression test at the repository level. Start a subtask, then stop it. The
  duration observed after the stop must equal `RunningTimer.elapsedAt(stop instant)`, with a seeded
  drifted column. Verify that it fails on the current code and passes with 2.2–2.4.
- [x] 2.6 Verify the group: `./gradlew :composeApp:compileCommonMainKotlinMetadata
  :composeApp:iosSimulatorArm64Test ktlintCheck detekt` passes.
- [x] 2.7 (Added during apply) In `ServerTreeWriter.delete`, read the parent of each tombstoned
  task interval and subtask interval before deleting it, including subtask intervals that the
  task-interval cascade removes. Then recompute those parents. Verify with
  `ServerTreeWriterApplyDeltaTest`: the totals drop by the deleted time.

## 3. Repair existing data and record the decision

- [x] 3.1 Add `MIGRATION_19_20` to `TrackyDatabase`. It runs two data-only `UPDATE` statements
  that recompute every task and subtask column from closed intervals. Bump the version to 20,
  register the migration, and export `composeApp/schemas/.../20.json`. Verify with a
  `Migration19To20Test` in the style of `Migration18To19Test`:
  - drifted columns are repaired
  - a task with no intervals gets 0
  - an open interval is not counted
  - intervals are unchanged
- [x] 3.2 Write `docs/decisions/0006-tracked-duration-derived-from-intervals.md` (MADR, status
  `proposed`), as in design D5, and add its row to `docs/decisions/index.md`. Verify that the
  index links resolve.
- [x] 3.3 Remove the dead duration writer: `TaskDao.updateTaskDuration`,
  `LocalTaskDataSource.updateTaskDuration`, `RoomLocalTaskDataSource.updateTaskDuration`, and
  `ProjectTaskRepository.updateProjectTaskDuration` with its implementation. Also remove the
  overrides in the test fakes:
  - `ProjectFakes.kt`
  - `TimerNotificationCoordinatorTest`
  - `OfflineFirstStrandedTimerRepositoryTest`
  - `OfflineFirstSubTaskRepositoryTest`
  - `TaskDetailViewModelTest`
  - `ProjectDetailViewModelTest`
  - `EditTextViewModelTest`

  Verify that `grep -rn "updateTaskDuration\|updateProjectTaskDuration" composeApp/src` returns
  nothing.
- [x] 3.4 Verify the group: `./gradlew :composeApp:compileCommonMainKotlinMetadata
  :composeApp:compileAndroidMain :composeApp:iosSimulatorArm64Test ktlintCheck detekt` passes.

## 4. End-to-end check on device

- [x] 4.1 Install on the Pixel 8 Pro (`./gradlew :androidApp:installDebug`) over the existing data.
  Verify these on "Fortbildung":
  - After the upgrade, "Modul 2" shows 1063 s plus any time tracked since, and "Elite Training"
    matches the sum of its subtasks.
  - The overview total ticks while "Modul 2" runs.
  - Pausing does not move any shown value backwards.
- [x] 4.2 Pull `tracky.db` with its WAL and confirm that `durationMillis` equals the sum of closed
  intervals for every task and subtask row.

## Workflow follow-up

- Ask for the GitHub issue number before branching. The branches are `<issue#>-...`, one per group
  above.
- Move ADR 0006 to `accepted` once the user has reviewed it.
- Archive the change with `/opsx:archive` after the PRs merge.
