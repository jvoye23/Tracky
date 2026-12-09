# time-tracking/tracked-duration Specification

## Purpose

Defines how the mobile client computes the tracked duration it shows for a subtask, task and project,
at rest and while a timer runs, so that the number stays the same across pausing, syncing and
switching screens.

## Requirements

### Requirement: Tracked duration is the sum of closed intervals

The client SHALL compute a subtask's or task's tracked duration at rest as the sum of the durations
of its own closed intervals. It SHALL NOT use a running total stored on the subtask or task row,
whatever that stored value says.

#### Scenario: Stored total disagrees with the intervals
- **WHEN** a subtask's stored total is 981 s and its closed intervals sum to 1063 s
- **THEN** every screen shows 1063 s for that subtask

#### Scenario: Open interval is not counted at rest
- **WHEN** a task has closed intervals summing to 600 s and one open interval
- **AND** no timer for it is ticking on this device
- **THEN** its tracked duration at rest is 600 s

### Requirement: Task and project totals roll up without double counting

A task with subtasks SHALL show the sum of its subtasks' tracked durations. A task without subtasks
SHALL show its own tracked duration. A project SHALL show the sum of what its tasks show. Each
interval SHALL be counted once.

#### Scenario: Task with subtasks
- **WHEN** a task has subtasks tracked for 300 s and 500 s
- **AND** the task's own intervals sum to 800 s
- **THEN** the task shows 800 s, not 1600 s

#### Scenario: Project total
- **WHEN** a project has a task with subtasks showing 800 s and a task without subtasks showing 200 s
- **THEN** the project shows 1000 s

### Requirement: Running time is closed intervals plus the open span

While a timer runs on a subtask or task, the client SHALL show that entity's tracked duration plus
the time since its open interval started. It SHALL show the result live on the subtask, the task and
the project, on every screen that shows those totals, including the project overview.

#### Scenario: Subtask timed, overview ticks
- **WHEN** a subtask of a project's task is being timed
- **AND** the project overview is open
- **THEN** the project's total on the overview increases every second

#### Scenario: Task without subtasks timed, overview ticks
- **WHEN** a task without subtasks is being timed
- **AND** the project overview is open
- **THEN** the project's total on the overview increases every second

### Requirement: Pausing never moves the shown duration backwards

When a running timer is paused, the duration shown right after the pause SHALL equal the duration
shown right before it. Any difference SHALL be at most the one-second display granularity.

#### Scenario: Pause a subtask
- **WHEN** a subtask's timer shows 00:17:43 and the user pauses it
- **THEN** the subtask, its task and its project show the same values they showed before the pause

#### Scenario: Pause after a sync delivered a stale row total
- **WHEN** a sync has overwritten the stored total of a subtask with an older value from the server
- **AND** the user resumes and then pauses that subtask
- **THEN** the shown duration does not drop at the pause

### Requirement: Totals that drifted before this version are repaired on upgrade

On upgrade to this version, the client SHALL replace every stored subtask and task total with the
sum of that entity's closed intervals. It SHALL NOT change any interval.

#### Scenario: Drifted project after upgrade
- **WHEN** a device whose stored totals had lost an 81 s interval is upgraded
- **THEN** the stored totals equal the sums of the closed intervals
- **AND** the intervals themselves are unchanged

### Requirement: The client sends the derived total to the server

When the client sends a subtask or task row to the server, the `durationMillis` it sends SHALL be the
sum of that entity's closed intervals at the time it sends.

#### Scenario: Push after a stop
- **WHEN** the user stops a subtask and the client sends the subtask row
- **THEN** its `durationMillis` equals the sum of the subtask's closed intervals, including the one
  that was just closed
