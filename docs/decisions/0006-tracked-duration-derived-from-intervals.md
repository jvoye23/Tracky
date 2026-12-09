---
status: "proposed"
date: 2026-12-09
deciders: Jörg Voye
---

# A tracked duration is the sum of closed intervals; the stored total is a cache

## Context and Problem Statement

Each task and subtask row stores a `durationMillis` total, and each interval stores its own
`durationMillis`. The app held two definitions of "how long has this been tracked":

- While a timer runs, the screens show `RunningTimer.elapsedAt`: the sum of closed intervals plus
  the open span (see [0001](0001-server-authoritative-active-timer.md)).
- At rest, they showed the row's stored total, which closing an interval *incremented*.

The stored total drifts from the intervals:

- Some stop paths bank time locally but never push the row.
- A server echo or pull can close an interval without anything banking it.
- Banking does not bump `updatedAtEpochMs`, so a stale server row can win last-write-wins.

On a device this showed up as a pause that set the shown time back by 81 s: the running value came
from the intervals, and the paused value came from a stored total that had never banked one of
them. Which number is the tracked duration?

## Decision Drivers

- Tracked time is the user's data. Pausing must never move the number backwards.
- The product rule counts each interval once, so intervals are the record of what was tracked.
- Offline-first: the value must be computable from local rows alone.
- The wire contract carries `durationMillis` on task and subtask rows, and changing it is out of
  this client's scope.

## Considered Options

- **Keep the stored total and patch each drift path.**
- **Drop the stored total.**
- **Derive the duration from closed intervals everywhere, and keep the stored total as a cache of
  that sum.**

## Decision Outcome

Chosen option: **derive, and keep the column as a cache.**

- Every duration a screen or export reads for a task or subtask is the sum of its closed intervals,
  the same definition `RunningTimer.bankedDuration` uses. This extends 0001's principle — elapsed
  time is computed from intervals on each device — from the running value to the value at rest.
- The column stays in the schema and on the wire, but it is *recomputed*, never incremented:
  - when an interval closes locally,
  - for every task and subtask a pull merge touched,
  - once for every row on upgrade (migration 19 → 20).
- A recompute does not bump `updatedAtEpochMs`. A derived value is not an edit, and it must not
  beat a real edit from another device in last-write-wins.
- A task with subtasks shows their sum; a project shows the sum of its tasks. Both screens apply
  the running timer through one shared overlay.

This refines 0001; it does not supersede it.

### Consequences

- Good, because a paused timer shows exactly the value it was ticking up from.
- Good, because a recompute is idempotent: the same interval can arrive twice — as a local close and
  as an echo — without being counted twice.
- Good, because the value pushed to the server is the derived one, so the server's stored totals
  heal as rows are pushed.
- Bad, because readers that map a bare row without its intervals still depend on the cache being
  right. Tests pin the cache to the sum after a local close, an echo close and a stale server row.
- Bad, because the project overview now loads every interval of every active project.
- Neutral, because users whose totals had drifted see them rise once, to the true sum, on upgrade.

### Confirmation

`TrackedDurationTest` and the mapper tests pin the definition. `RoomLocalSubTaskDataSourceStopTest`
and `ServerTreeWriterPullMergeTest` pin the cache after a stop and after a pull.
`PauseKeepsDurationTest` pins that the value after a pause equals `RunningTimer.elapsedAt` at the
pause, and `Migration19To20Test` pins the repair.

## Pros and Cons of the Options

### Keep the stored total and patch each drift path

- Good, because it is the smallest change.
- Bad, because every new write path is another chance to drift, and two definitions remain.

### Drop the stored total

- Good, because there would be one definition and nothing to keep in step.
- Bad, because the column is part of the wire contract and a schema change is not worth it while
  the column is still useful as the value to push.

### Derive, and keep the column as a cache (chosen)

- Good, because one definition serves display, export, banking and push.
- Bad, because the cache must be maintained, in exactly the places listed above.

## More Information

Planned in `openspec/changes/derive-durations-from-intervals/`. Related:
[0001](0001-server-authoritative-active-timer.md) for how a running timer's elapsed time is derived,
and [0003](0003-outbox-driven-interval-merge.md) for when a pulled interval may overwrite a local
one.
