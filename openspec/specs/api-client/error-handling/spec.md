# api-client/error-handling Specification

## Purpose

Defines how the mobile client reacts to errors from the v1 backend API. It covers which problem-detail
codes the client tells apart, and what the user sees or what the client does for each. The wire
contract itself lives in `tracky-shared-specs/docs/backend-v1-*.md` and is not restated here.

## Requirements

### Requirement: Errors are classified by code before status

When an error response carries a problem-detail `code` that the client distinguishes, the client SHALL
act on that `code`. It SHALL NOT rely on the HTTP status alone. The contract is
`backend-v1-user-api.md` §2, "Switch on `code`". When the body is missing, or cannot be read, or its
`code` is not one the client distinguishes, the client SHALL fall back to its status-based handling.
The client SHALL NOT show `detail` or `title` to the user.

#### Scenario: Known code overrides the generic status meaning
- **WHEN** registration answers `409` with `code` `USERNAME_ALREADY_IN_USE`
- **THEN** the client shows the username-taken message, not the generic conflict or account-exists
  message

#### Scenario: Unknown code falls back to status
- **WHEN** any call answers `409` with a `code` the client does not distinguish
- **THEN** the client handles it exactly as it handles a `409` today

#### Scenario: Bare 401 has no body
- **WHEN** an authenticated call answers `401` with no body
- **THEN** the client treats it as an expired access token and refreshes the session, as before

### Requirement: Registration conflicts are told apart

The register screen SHALL show a distinct message for a taken email and for a taken username. A
taken user id (`USER_ID_ALREADY_IN_USE`) SHALL be shown as the existing "account already exists"
message, which sends the user to log in. The contract is `backend-v1-user-api.md` §3 and §4.

#### Scenario: Email already in use
- **WHEN** register answers `409 EMAIL_ALREADY_IN_USE`
- **THEN** the register screen shows the "account already exists" message

#### Scenario: Username already in use
- **WHEN** register answers `409 USERNAME_ALREADY_IN_USE`
- **THEN** the register screen shows a message that the username is taken

#### Scenario: Client-minted id already in use
- **WHEN** register answers `409 USER_ID_ALREADY_IN_USE`
- **THEN** the register screen shows the "account already exists" message, and the client does not
  sign in to the existing account

### Requirement: Emailed-link token errors are recognised

Reset-password SHALL show the existing "link invalid or expired" message when it gets
`INVALID_RESET_TOKEN`, `RESET_TOKEN_ALREADY_USED` or `RESET_TOKEN_EXPIRED`. Email verification SHALL
show its existing failure state for `INVALID_VERIFICATION_TOKEN`, `VERIFICATION_TOKEN_ALREADY_USED` and
`VERIFICATION_TOKEN_EXPIRED`. The contract is `backend-v1-user-api.md` §3, §5 and §6.

#### Scenario: Expired reset link
- **WHEN** reset-password answers `400 RESET_TOKEN_EXPIRED`
- **THEN** the reset screen shows the "link invalid or expired" message, not a generic bad-request
  message

#### Scenario: Superseded reset link
- **WHEN** the user opens an older reset link after requesting a newer one, and the server answers
  `400 INVALID_RESET_TOKEN`
- **THEN** the reset screen shows the "link invalid or expired" message

#### Scenario: Used verification link
- **WHEN** verify answers `400 VERIFICATION_TOKEN_ALREADY_USED`
- **THEN** the verification screen shows its failure state

### Requirement: Session survives transient refresh failures

When a session refresh fails, the client SHALL clear the stored session only when the server rejects
the refresh token (`401`, for example `INVALID_TOKEN`) or the refresh request itself (`400`), which
no retry would fix. A `429` (refresh is rate limited per
`backend-v1-user-api.md` §4), a `5xx`, a timeout or a lost connection SHALL leave the session stored.
The request that triggered the refresh fails, and a later request may try again.

#### Scenario: Refresh token rejected
- **WHEN** the refresh call answers `401 INVALID_TOKEN`, for example after a password change on
  another device
- **THEN** the client clears the session and the user lands on the sign-in screen

#### Scenario: Refresh rate limited
- **WHEN** the refresh call answers `429 RATE_LIMIT_EXCEEDED`
- **THEN** the client keeps the session, and the original request fails without signing the user
  out

#### Scenario: Refresh while offline
- **WHEN** the refresh call fails because there is no connection
- **THEN** the client keeps the session

### Requirement: A timer id held by another user is not a lost race

On a timer start or stop that answers `409`, the client SHALL treat `TIMER_CONFLICT` as "another
timer won". It corrects the local state from the server. The client SHALL treat
`TASK_INTERVAL_ALREADY_EXISTS` and `SUBTASK_INTERVAL_ALREADY_EXISTS` the way it treats a row that is
missing or not the caller's. The contract is `backend-v1-project-api.md` §3, Timer.

#### Scenario: Timer conflict
- **WHEN** a timer start answers `409 TIMER_CONFLICT` with an `active` timer
- **THEN** the client pulls changes so that the running timer reflects the server, and shows no
  error

#### Scenario: Interval id belongs to another user
- **WHEN** a timer start answers `409 TASK_INTERVAL_ALREADY_EXISTS`
- **THEN** the client handles it as a missing-or-not-yours row: the local interval stays, and the
  operation goes through the outbox as for a `404`. It is not reported as a lost race.

### Requirement: Missing or not-yours rows answer 404

The client SHALL handle `404` with any `*_NOT_FOUND` code on project, task, subtask and interval
routes as "this row is not there for you". This is the offline-first handling it previously applied
to `403`. The contract is `backend-v1-project-api.md` §2. A `409 *_ALREADY_EXISTS` on a create SHALL
keep meaning "already landed".

#### Scenario: Deleting a row the server no longer has
- **WHEN** deleting a task answers `404 TASK_NOT_FOUND`
- **THEN** the client treats the delete as done and reports no error

#### Scenario: Replayed create
- **WHEN** a queued create answers `409 PROJECT_ALREADY_EXISTS`
- **THEN** the client treats the create as already landed
