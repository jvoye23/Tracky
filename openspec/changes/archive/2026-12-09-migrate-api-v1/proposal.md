# Proposal

## Why

The backend's user, project and realtime modules have been rebuilt under `/api/v1`, and the old `/api`
paths stop answering at the deploy. Nothing redirects them. Every error is now an RFC 9457 problem
detail with a stable `code`, and several statuses changed: `403` became `404`, some `400`s became `409`
or specific codes, and auth routes now rate-limit with `429`. The client calls only `/api/...` and maps
errors by status alone. It has to ship the migration before the deploy, or it loses the backend
entirely.

## What Changes

- **BREAKING (wire)**: every REST call and the realtime socket move from `/api/...` to `/api/v1/...`:
  - auth, entitlement, projects, tasks, subtasks, task and subtask intervals, the `/sort` routes
  - timer and sync
  - `wss://<host>/api/v1/realtime`
- Error responses are decoded as problem details (`code`, `detail`, optional `errors[]` array). The
  client reacts to `code` wherever one status carries more than one meaning. Everywhere else the
  existing status-based mapping stays.
- Registration tells `409 EMAIL_ALREADY_IN_USE`, `USERNAME_ALREADY_IN_USE` and `USER_ID_ALREADY_IN_USE`
  apart. Before, a taken email or username arrived as `400`.
- Reset-password and verify-email recognise the new `400` token codes (unknown, already used,
  expired). Before, reset-password treated a bad token as `401`.
- The timer start/stop `409` is dispatched on `code`:
  - `TIMER_CONFLICT` stays the "lost the race" answer.
  - `TASK_INTERVAL_ALREADY_EXISTS` and `SUBTASK_INTERVAL_ALREADY_EXISTS` (an id another user holds)
    are treated like the old `403`.
- Token refresh clears the session only when the server rejects the refresh token (`401`). A `429`
  (refresh is now rate limited), a `5xx` or a network failure no longer signs the user out.
- `404 *_NOT_FOUND` is the documented "missing or not yours" answer. The client's handling already
  covers `404`. Its KDoc, CLAUDE.md's "API quirks" section and the stale local contract pointer are
  corrected.
- Not changed: request and response shapes, timestamps, the sync protocol, the timer rules, the `402`
  paywall reaction. The client's DTOs already match v1.

## Shared contract this change implements

The `tracky-shared-specs` store holds no OpenSpec specs yet (`openspec list --specs --store
tracky-shared-specs` returns none), so there are no spec IDs to cite. This change implements the
following documents in `tracky-shared-specs/docs/`, by section:

- `backend-v1-user-api.md`: §1 New paths, §2 The error format, §3 Error codes (Auth and accounts,
  Entitlement), §4 Changed status codes, §5 Behaviour changes, §6 Links in emails, §8 Checklist.
- `backend-v1-project-api.md`: §1 New paths, §2 Not found instead of forbidden, §3 Error codes (Not
  found and conflicts, Interval rules, Timer, Sync), §4 Bulk import, §7 Checklist.
- `backend-v1-realtime-api.md`: §1 New paths (socket only), §4 What does not change.
- `Documentation.md`: the consolidated v1 reference, for request and response shapes.

These documents will become specs in `tracky-shared-specs` (decided 2026-12-08). Once they do,
update this section to cite their spec IDs and requirement names.

## Out of scope

- **Device registry and push**: `POST`/`DELETE /api/v1/devices`, the `X-Device-Id` header, FCM data
  messages, APNs background pushes and the Live Activity token. The client has never implemented
  them, so there is nothing to migrate. They are a separate feature change (see `APNs_TODO.md`, step 3).
- **The trial endpoint** (`POST /api/v1/entitlement/trial`): it needs a product design first.
- **Reading the `entitlement` block of the login, register and refresh responses**: an optional
  optimisation.
- **Generating the client from the OpenAPI document**: the client is hand-written and its DTOs
  already match the wire. The generator-only renames in `backend-v1-project-api.md` §5 do not apply.
- **`change-password` and `apiKey`**: the client does not call them.
- **Google and Apple sign-in**: neither API version has these routes. The client's calls and UI stay
  as they are and only move with the prefix. A later change adds the feature.

## Capabilities

### New Capabilities

- `api-client/error-handling`: how the mobile client turns v1 problem-detail errors into its own
  behaviour: which codes it distinguishes, and how token refresh fails without signing the user out.

### Modified Capabilities

None. `openspec/specs/` is empty.

## Impact

- **Code**:
  - `core/data/networking/`: `HttpClientExt`, `HttpClientFactory`, `RealtimeUrl`, and a new problem
    DTO.
  - `core/domain/util/DataError.kt`.
  - The ten `Ktor*` data sources (auth, entitlement, sync, timer, project, task, subtask, interval,
    subtask interval).
  - `RegisterViewModel`, `ResetPasswordViewModel` and `DataErrorToUiText`.
  - About 15 test files.
- **Docs**: the "API quirks" and sources-of-truth sections of `CLAUDE.md`, and
  `Requirements/api/backend_documentation.md`, which gets marked superseded.
- **Release coupling**: this must ship in a build that is live before the backend deploy. The doc
  gives no window in which both path sets work.
- **No new dependencies or modules.**
