# Tasks

Each group is one stacked PR of at most 400 net added lines, on `main`, above the docs-only PR that holds this OpenSpec change (`264-api-v1-openspec`).
Branch names: `264-api-v1-paths`, `264-api-v1-problem-details`, `264-api-v1-auth-errors`,
`264-api-v1-timer-and-docs`.

Verify each group with:

```bash
./gradlew :composeApp:compileCommonMainKotlinMetadata :composeApp:compileAndroidMain
./gradlew :composeApp:iosSimulatorArm64Test ktlintCheck detekt
```

## 1. PR 1: move every route to `/api/v1`

- [x] 1.1 Confirm that the `/api/v1` auth, entitlement, projects, sync, timer and realtime routes
      are deployed. The user confirmed all are live in production on 2026-12-08; note this in the PR
      description.
- [x] 1.2 Add `core/data/networking/ApiPaths.kt` with `internal const val API_PREFIX = "/api/v1"`.
      Verify it compiles.
- [x] 1.3 Rewrite every route in these files on `API_PREFIX`. Normalise the slash-less
      `"api/projects/..."` routes at the same time. Verify that
      `grep -rn '"/\?api/' composeApp/src/commonMain` returns nothing.
      - `KtorAuthService`
      - `KtorEntitlementService`
      - `KtorRemoteSyncDataSource`
      - `KtorRemoteActiveTimerDataSource` (and its KDoc)
      - `KtorRemoteProjectDataSource`
      - `KtorRemoteTaskDataSource`
      - `KtorRemoteSubTaskDataSource`
      - `KtorRemoteIntervalDataSource`
      - `KtorRemoteSubTaskIntervalDataSource`
- [x] 1.4 Switch `HttpClientFactory` to `"$API_PREFIX/auth/"`. That covers the `sendWithoutRequest`
      check, the refresh-loop guard and the refresh route. Verify with `HttpClientFactoryTest`, with
      its paths updated: the refresh is still sent without a bearer token, and a `401` from login
      still does not trigger a refresh.
- [x] 1.5 Set `REALTIME_PATH` to `"$API_PREFIX/realtime"`. Verify with `RealtimeWireFormatTest`,
      which should expect `wss://example.com/api/v1/realtime`.
- [x] 1.6 Update the expected paths in these tests, then verify `iosSimulatorArm64Test` passes:
      - `KtorAuthServiceTest`
      - `KtorEntitlementServiceTest`
      - `KtorRemoteSyncDataSourceTest`
      - `KtorRemoteActiveTimerDataSourceTest`
      - `KtorRemoteProjectDataSourceTest`
      - `KtorRemoteTaskDataSourceTest`
      - `HttpClientExtTest`
      - any fixtures in `ProjectFakes`, `OfflineFirstTaskRepositoryTest` and
        `OfflineFirstSubTaskPushTest` that assert on a path

## 2. PR 2: decode problem details centrally

- [x] 2.1 Add `ProblemDetailDto` and `FieldErrorDto` under `core/data/networking/dto/`, with every
      field defaulted. Verify with a DTO test that decodes:
      - the `backend-v1-user-api.md` §2 example
      - a `VALIDATION_FAILED` body whose `errors` is an array
      - a body with an unknown extra property such as `trialStartedAt`
- [x] 2.2 Add `EMAIL_ALREADY_IN_USE`, `USERNAME_ALREADY_IN_USE` and `LINK_TOKEN_INVALID` to
      `DataError.Remote`. Make the `DataErrorToUiText` `when` exhaustive:
      - map the two conflict entries to `error_conflict`
      - map `LINK_TOKEN_INVALID` to `error_bad_request`
      Verify `isTransient()` is false for all three in the existing `DataError` test, or a new one.
- [x] 2.3 Add `problemCodeToRemoteError(status, code)` and call it from `responseToResult`'s error
      branch. Read the body with `runCatching` and fall back to `httpStatusToRemoteError` when there
      is no body or the decode fails. Verify with `HttpClientExtTest` cases:
      - each mapped code
      - an unknown code, which takes the status mapping
      - a bare `401` with no body, which gives `UNAUTHORIZED`
      - a non-JSON body, which takes the status mapping
- [x] 2.4 Rename `ActiveTimerConflictDto.message` to `detail`. Verify `ActiveTimerDtoTest` decodes a
      v1 `TIMER_CONFLICT` problem body with `active`.

## 3. PR 3: auth error reactions and session handling

- [x] 3.1 Add `error_username_taken` to `composeResources/values/strings.xml` with the text
      "Username is not available. Please choose a different one." In `RegisterViewModel`, map
      `EMAIL_ALREADY_IN_USE` and `CONFLICT` to `error_account_exists`, and `USERNAME_ALREADY_IN_USE`
      to `error_username_taken`. Verify with `RegisterViewModelTest`, one case per code.
- [x] 3.2 In `ResetPasswordViewModel`, map `LINK_TOKEN_INVALID` to
      `error_reset_password_token_invalid`, and keep the `UNAUTHORIZED` mapping. Verify with
      `ResetPasswordViewModelTest` for `RESET_TOKEN_EXPIRED`, `RESET_TOKEN_ALREADY_USED` and
      `INVALID_RESET_TOKEN`, all decoded through a `MockEngine` problem body or a fake returning
      `LINK_TOKEN_INVALID`.
- [x] 3.3 Confirm that `EmailVerificationViewModel` shows `hasFailed` for `LINK_TOKEN_INVALID`. It
      should need no code change. Verify with an `EmailVerificationViewModel` test case.
- [x] 3.4 In `HttpClientFactory.refreshSession`, clear the session only on `UNAUTHORIZED`,
      `BAD_REQUEST` or `LINK_TOKEN_INVALID`, and return `null` without clearing otherwise (design:
      Decision 4). Verify with `HttpClientFactoryTest`:
      - a refresh answering `401 INVALID_TOKEN` clears the session
      - `429 RATE_LIMIT_EXCEEDED`, `503` and a network failure each keep it

## 4. PR 4: timer 409 dispatch and contract docs

- [x] 4.1 In `KtorRemoteActiveTimerDataSource.changing()`, return `Result.Error(FORBIDDEN)` for
      `409` with `TASK_INTERVAL_ALREADY_EXISTS` or `SUBTASK_INTERVAL_ALREADY_EXISTS`, and keep
      `Rejected` for `TIMER_CONFLICT`, a missing code or an unknown code. Verify with:
      - `KtorRemoteActiveTimerDataSourceTest`, one case per code
      - an `OfflineFirstActiveTimerRepositoryTest` case showing the operation is queued, not
        reported as a lost race
- [x] 4.2 Add `404 *_NOT_FOUND` cases next to the existing `403` ones in `ForbiddenIsAMissTest`, and
      `409 *_ALREADY_EXISTS` create cases to the repository tests. Verify they pass with no
      production change.
- [x] 4.3 Rewrite the `isMissingOrForbidden()` KDoc in `DataError.kt`: `404 *_NOT_FOUND` is the v1
      answer, and `403` stays for the devices routes and as a safety net. Remove the stale
      `backend_documentation.md` reference in it, and update the `httpStatusToRemoteError` KDoc
      path. Verify with `detekt`.
- [x] 4.4 Update `CLAUDE.md`:
      - replace the "API quirks" 403 bullet with the v1 `404` and problem `code` rule
      - point "Behavior and contract" and "The product" at `tracky-shared-specs/docs/`
        (`Documentation.md`, `backend-v1-*.md`)

      Verify by reading the diff.
- [x] 4.5 Add a "Superseded by `tracky-shared-specs/docs/Documentation.md` (API v1)" header to
      `Requirements/api/backend_documentation.md`, without deleting its content. Verify that
      `grep -rn backend_documentation.md` hits only intended references.

## 5. Integration check

- [x] 5.1 Against a v1 backend (staging or local), run the Android debug app through these steps,
      and record the results in the last PR:
      1. Register (try a taken email, then a taken username).
      2. Log in.
      3. Create a project, a task and a subtask.
      4. Start and stop a timer on two devices, and confirm the realtime update arrives.
      5. Delete a project.
      6. Wait more than 15 minutes for a token refresh.
      7. Run the reset-password deep link with an expired token.
      8. Trigger the paywall `402`.
- [x] 5.2 Run the same smoke test on the iOS simulator (`ARCHS=arm64`). Verify the realtime socket
      connects to `/api/v1/realtime`.

### 5.1 results (2026-12-08)

Run on a Pixel 8 Pro and the `Pixel_10_Pro_XL` emulator, against production. The debug build was
installed over the 2026-10-31 build. The test account was registered here and given the 14-day
trial through `POST /api/v1/entitlement/trial` so that it could sync.

| Step | Result |
|---|---|
| 1 Register | ✅ `201`, "Verify your email" screen |
| 1 Email taken | ✅ `409 EMAIL_ALREADY_IN_USE` → "An account with that email or username already exists." |
| 1 Username taken | ✅ `409 USERNAME_ALREADY_IN_USE` → "Username is not available. Please choose a different one." |
| 2 Wrong password | ✅ `401 INVALID_CREDENTIALS` → "The email or password is incorrect.", no refresh attempted |
| 2 Log in | ✅ `200`, then `GET /api/v1/entitlement` `200` |
| Log out | ✅ `204`, every local table emptied, sync position reset (next pull has no `since`) |
| 3 Project / task / subtask | ✅ `201` / `201` / `201`. Task update (PUT) `200`. The project reached the emulator in about 2 s. |
| 4 Timer | ✅ Start on the Pixel (`PUT /api/v1/timer/active` `200`) was shown on the emulator. Stop on the emulator (`POST .../stop` `200`) was shown on the Pixel. Socket on `/api/v1/realtime` answered `101`. |
| 5 Delete | ✅ Trash (PUT) `200`, permanent `DELETE` `204`, and the project was removed on the emulator |
| 6 Token refresh | ✅ Emulator, access token expired at 19:26:17: `GET .../sync/changes` `401` → `POST /api/v1/auth/refresh` `200` → retry `200`, within 260 ms. The Pixel's token was also refreshed (new token issued 19:25:00), and its next `POST /projects` returned `201`. |
| 7 Reset link | ⛔ not runnable: the Android app has no handler for reset or verify links (an existing gap) |
| 8 Paywall | ✅ `402 ENTITLEMENT_REQUIRED` on `/sync/changes`, `/projects` and the socket while the account had no Pro. No crash. |

Found during the run, none caused by this change:
- Stopping a timer on a device other than the one that started it closes the intervals, but does
  not add the time to the task, subtask or project durations (`durationMillis` stays 0). Stopping
  on the same device does.
- A session that ends without a logout keeps the previous account's local data and sync position.
  The next account to log in sees that data.
- Without Pro, the app keeps retrying the refused realtime connection, waiting a little longer
  each time.
- The backend's `402` body has `"type":"null"` where v1 promises `"about:blank"`.

### 5.2 results (2026-12-09)

iPhone 17 Pro simulator, Debug build with `ARCHS=arm64`, against production, driven with AXe 2.2.0.
Step 4 was run against the Android emulator. The network log was read with
`simctl spawn <udid> log stream --level debug`, because iOS does not keep Kermit's debug lines.

| Step | Result |
|---|---|
| 1 Email taken | ✅ `409 EMAIL_ALREADY_IN_USE` → "An account with that email or username already exists." |
| 1 Username taken | ✅ `409 USERNAME_ALREADY_IN_USE` → "Username is not available. Please choose a different one." |
| 1 Register | ✅ `201`, "Verify your email" screen |
| 2 Wrong password | ✅ `401 INVALID_CREDENTIALS` → "The email or password is incorrect." |
| 2 Log in | ✅ `200`, then `GET /api/v1/entitlement` `200` and the socket on `/api/v1/realtime` answered `101` |
| Log out | ✅ `204`; the previous account's projects were gone after the next login |
| 3 Project / task / subtask | ✅ `201` / `201` / `201`. The project reached the emulator. |
| 4 Timer | ✅ Start on iOS (`PUT /api/v1/timer/active` `200`) reached the emulator in 0.3 s. Stop on iOS reached it in 0.1 s. Stop on the emulator reached iOS in 0.7 s. |
| 5 Delete | ✅ Trash (PUT) `200`, permanent `DELETE` `204`, and the project was removed on the emulator |
| 6 Token refresh | ✅ `GET .../sync/changes` `401` → `POST /api/v1/auth/refresh` `200` → retry `200` |
| 7 Reset link | ⛔ not runnable: iOS handles only the `tracky://` timer link, with no reset or verify link (an existing gap) |
| 8 Paywall | ✅ `402 ENTITLEMENT_REQUIRED` on `/sync/changes` and `/projects` for a free account. Empty overview, no crash. |

Found during the run, none caused by this change:
- The cross-device stop bug from 5.1 also happens with iOS. After a stop on the other device, the
  two devices show different project totals.
- After the Android emulator slept overnight, its app did not reconnect the realtime socket. It
  kept only the 30-second poll until it was restarted. Seen once; the cause has not been looked into.
- On iOS, the password fields expose the typed password in plain text in the accessibility tree
  (`AXValue`).

## Workflow follow-up

- Run `/opsx:archive` after the stack merges.
- Turn the `backend-v1-*.md` guides into specs in `tracky-shared-specs` (separate change in that
  store), then update this proposal to cite their spec IDs and requirement names.
- Later change: Google and Apple sign-in (backend routes plus client).
- Follow-up change: device registry, `X-Device-Id`, data push and the Live Activity token
  (`APNs_TODO.md` step 3).
- Follow-up: remove `LoginViewModel`'s dead `FORBIDDEN` → "email not verified" branch.
