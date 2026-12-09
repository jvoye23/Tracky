# Tracky: Agent Guide

## What this file is

This is the Kotlin Multiplatform client for **Tracky**, for Android and iOS. The KMP skills in
`.claude/skills/` (`kmp-*`, `android-*`, `kotlin-*`) hold the detailed rules and code patterns.
This file covers the big picture, the decisions specific to this project, and how to work here.

**When this file and a skill disagree, this file wins.** Say so when you hit a conflict, naming
the skill and the rule, so the skill can be fixed.

## The product

Tracky is a project management app that tracks how long a project takes.

- A **project** is split into **tasks**. A task can be updated after it is created.
- A **task** can be split into several **subtasks**.
- Time is recorded as **intervals** (start and end) on tasks (`TaskInterval`) and on subtasks
  (`SubTaskInterval`). A running timer is an open interval.
- **A task's total duration is the sum of its subtasks' durations.**
- **A project's total duration is the sum of its tasks' durations.**

When you aggregate durations, count each interval once. Subtask time already rolls up into its
task, so adding task and subtask intervals together counts the same time twice.

This repository is the client only. It talks to the **Tracky API** backend (Spring Boot, Kotlin)
over REST, plus a WebSocket channel for realtime timer updates, all under `/api/v1`. The API
contract is documented in the `tracky-shared-specs` store, in `docs/Documentation.md` and the
`docs/backend-v1-*.md` migration guides. The backend lives in a separate repository.

## Decision rules

These rules come before any skill and before your own judgment.

1. **Never assume a decision the user hasn't made.** If something isn't specified, ask. Don't
   silently pick a default.
2. **Never make product or design decisions.** That includes screens, states, layout, copy,
   validation rules and limits, what happens after an action, and anything else the user sees.
   Take these from the spec, the Figma design or the user, never invent them.
3. **Ask before adding** a dependency, a third-party service or SDK, a new feature module or
   package, or a new core module or package.
4. **Disagree openly, then comply.** If you think a different approach would be better than one
   the user decided on, propose it and explain the trade-off briefly. Keep following the existing
   decision until the user agrees to change it.
5. **Raise known trade-offs when they become relevant.** Don't resolve them silently. Examples:
   - a Figma design that conflicts with the API contract
   - a state that has no design (loading, empty, error, offline, permission denied, and so on)
   - a breaking change in the spec or the API
   - an accessibility gap
   - behavior that differs between Android and iOS
6. **Skills lose to this file.** If a skill conflicts with this file, follow this file and mention
   the conflict.

## Tech stack

Versions live in `gradle/libs.versions.toml`, which is the source of truth. Don't hard-code
versions anywhere else.

| Area | Choice |
| --- | --- |
| Language | Kotlin (Multiplatform), JVM target 21 on Android |
| Targets | Android (`com.android.kotlin.multiplatform.library`), `iosArm64`, `iosSimulatorArm64` |
| UI | Compose Multiplatform with Material 3. **All UI is shared.** Adaptive layouts via `material3-adaptive` |
| Navigation | Navigation 3 (JetBrains `navigation3-ui`), typed `@Serializable` routes with saved back stack |
| Presentation | MVI: `ViewModel` (JetBrains lifecycle) with State / Action / Event, `SavedStateHandle` |
| DI | Koin (`koin-core`, `koin-compose`, `koin-compose-viewmodel`) |
| Networking | Ktor client (OkHttp on Android, Darwin on iOS), content negotiation, auth, logging, WebSockets |
| Serialization | kotlinx.serialization (JSON) |
| Local storage | Room (KMP) with bundled SQLite and KSP, schemas exported to `composeApp/schemas/`; DataStore Preferences |
| Async | Kotlin Coroutines and Flow, kotlinx-datetime, `kotlin.time` |
| Images | Coil 3 (Ktor network fetcher) |
| Logging | Kermit |
| Purchases | RevenueCat (`purchases-kmp`) |
| Analytics and push | Firebase: GitLive Analytics and FCM on Android; the Firebase Swift SDK (via SPM) on iOS |
| Permissions | moko-permissions (notifications) |
| Background work | WorkManager on Android, BGTaskScheduler on iOS |
| iOS-only Swift | Live Activity / Dynamic Island widget (`iosApp/TrackyTimerWidget`), push app delegate, Firebase bridge |
| Testing | `kotlin.test` + AssertK + Turbine + Compose UI tests in `commonTest`; Ktor `MockEngine` |
| Static analysis | ktlint, detekt (with compose-rules), JaCoCo, all through convention plugins in `build-logic/` |
| Planning | OpenSpec (`openspec/`), ADRs in MADR format (`docs/decisions/`) |

## Architecture

### Modules

- **`:composeApp`**: the shared KMP module. Almost all code lives here:
  `commonMain`, `androidMain`, `iosMain`, `commonTest`, `androidDeviceTest`, `iosTest`.
- **`:androidApp`**: the thin Android application shell (`MainActivity`, manifest, Firebase
  config). It is the only installable Android module.
- **`iosApp/`**: the Xcode project. It hosts the shared Compose UI through `MainViewController`
  and holds the Swift-only pieces (Live Activity widget extension, push, Firebase).
- **`build-logic/`**: convention plugins `tracky.ktlint`, `tracky.detekt`, `tracky.jacoco`.

Features are separated by **package** inside `:composeApp`, not by Gradle module. The `kmp-module-structure`
skill describes a multi-module layout. That is not how this repo is built today, so don't split
code into new modules without asking (see decision rule 3).

### Package layout (`composeApp/src/commonMain/kotlin/com/jvcs/tracky/`)

```
core/
  domain/        shared models, Result/DataError, interfaces (auth, sync, timer, realtime, ...)
  data/          Ktor client, DTOs, session storage, sync, realtime, purchases, platform services
  database/      Room database, entities, DAOs, relations
  presentation/  shared presentation helpers (UiText, PDF rendering)
designsystem/    theme, colors, typography, reusable Tracky components
features/
  auth/          domain (validators) + presentation
  onboarding/    data + domain + presentation
  project/       data + domain + presentation + di (projects, tasks, subtasks, intervals, timers, export)
navigation/      Route definitions, nav entries, NavigationRoot, deep links
analytics/       api / impl / di
di/              top-level Koin wiring
```

Each feature splits into `data/`, `domain/` and `presentation/`, with Koin modules in `di/`.
Dependencies point inward: presentation → domain ← data. Domain has no Ktor, Room or Compose
imports.

### Data flow: offline-first

- Repositories are `OfflineFirst*Repository`. They combine a `Room*` local data source and a
  `Ktor*` remote data source.
- **Room is the single source of truth for the UI.** Screens observe Room flows. Writes go to Room
  first, then queue in a pending-sync outbox (`PendingSyncEntity`) that is pushed to the server.
- `SyncCoordinator` runs a **delta sync** using a server-assigned sequence cursor. Pulls merge
  into local data and never blindly overwrite it (ADR 0002, ADR 0003).
- A WebSocket realtime channel pushes timer changes across devices.
- Background sync runs through WorkManager (Android) and BGTask (iOS).

### Project-specific decisions (ADRs)

Read `docs/decisions/` before touching these areas. Accepted ADRs are immutable: a changed
decision gets a new ADR that supersedes the old one.

- **0001**: The server decides *which* timer is running, never *how long* it ran.
- **0002**: A server-assigned sequence cursor orders the change feed.
- **0003**: The interval merge asks the outbox, not the shape of the row.
- **0004**: The backend is the authority on Pro entitlement (RevenueCat verified server-side).
- **0005**: The client mints the user id; RevenueCat and the backend share it.

### API quirks to know

- Every error is an RFC 9457 problem detail (`application/problem+json`). Switch on its stable
  `code`, never on `detail` or `title`. A bad access token is the one exception: a bare `401` with no
  body.
- A missing resource and a resource that isn't yours both return **404** with a resource code
  (`PROJECT_NOT_FOUND`, `TASK_NOT_FOUND`, ...). The old `/api` returned 403 for the same case. Treat
  both as one with `isMissingOrForbidden()`.
- Request DTO field names must match the server exactly. An unknown name is silently ignored and
  defaulted by the server, and the canonical response then overwrites the local value.

## Features

- **Onboarding**: welcome, notification permission, paywall.
- **Auth**: login (email and password, social login), register, register success, email
  verification, forgot password, reset password (deep links for the token flows).
- **Projects**: overview with search, sort, multi-select and drag-to-reorder; create, rename,
  color, pin, finish, archive, trash and restore; archive and trash screens; trash cleanup job.
- **Tasks and subtasks**: project detail with tasks, task detail with subtasks, create, edit,
  reorder, complete.
- **Timers**: start and stop on tasks and subtasks, one running timer arbitrated by the server,
  stranded-timer recovery, an ongoing timer notification on Android and a Live Activity / Dynamic
  Island on iOS, notification permission prompts.
- **Daily overview**: calendar month and year views with per-day intervals.
- **Export**: project report as PDF and as JSON, shared through the platform share sheet.
- **Cross-device sync**: offline-first with delta sync, realtime updates and background sync.
- **Pro / purchases**: RevenueCat paywall and entitlement checks enforced by the backend.
- **Analytics and push notifications**: Firebase Analytics and FCM.

## How to work here

### Sources of truth

- **Behavior and contract**: `tracky-shared-specs/docs/` (`Documentation.md` and the
  `backend-v1-*.md` guides), and the `Requirements/` docs for client behavior.
  `Requirements/api/backend_documentation.md` describes the superseded pre-v1 API.
- **Design**: the Figma file and `Requirements/DesignRequirements/`. Figma is the reference for
  visuals. When it is missing a state or conflicts with the API, ask (decision rules 2 and 5).
- **Changes**: OpenSpec. Larger changes go through `openspec/changes/`, and specs live in `openspec/specs/`.
- **Architecture decisions**: `docs/decisions/`. Propose a new ADR when a decision is significant.

### Build, test, lint

```bash
./gradlew :androidApp:assembleDebug                    # build the Android app
./gradlew :androidApp:installDebug                     # install on a device
./gradlew :composeApp:compileAndroidMain               # compile the Android target
./gradlew :composeApp:compileCommonMainKotlinMetadata  # matches the IDE's view of commonMain
./gradlew :composeApp:iosSimulatorArm64Test            # run commonTest (no device needed)
./gradlew ktlintCheck detekt                           # lint
./gradlew ktlintFormat                                 # auto-fix formatting
```

- `:composeApp` has no `installDebug` and no `compileDebugKotlinAndroid`. It uses the KMP Android
  library plugin. There is no `jvm()` target, so there is no `jvmTest`.
- `compileAndroidMain` can pass while `commonMain` is broken. Run
  `compileCommonMainKotlinMetadata` before calling a change done.
- iOS: open `iosApp/` in Xcode, or build from the command line with `ARCHS=arm64`. A running Xcode
  can silently discard edits to `project.pbxproj`, so check them again after editing.

### Code conventions

- Follow the matching skill for each layer: `kmp-presentation-mvi`, `kmp-data-layer`,
  `kmp-di-koin`, `kmp-error-handling`, `kmp-compose-components`, `kmp-navigation`,
  `kmp-unit-testing`, `kmp-ui-testing`.
- Every `Route` carries an explicit `@SerialName`. Never rename an existing one, or saved back
  stacks fail to restore.
- Room schema changes need a migration and an exported schema. Foreign keys are off during
  migrations, so a table rebuild must rebuild its child tables by hand.
- Tests live in the same package as their subject and use AssertK. Prefer fakes over mocks.
- Strings go in Compose resources, never hard-coded in composables.

### Git and pull requests

- Branches are named `<issue#>-<Description>`, for example `261-Removing-outdated-PRISM-framework`.
  Ask for the issue number if you don't have it. Work that has no issue, such as tooling or repo
  setup, uses the description alone, for example `openspec-setup`.
- **No PR exceeds 400 net added lines** (tests count, generated files don't). Plan larger work as a
  stack of PRs before writing code. See the `stacked-pr-slicer` skill.
- Commits follow Conventional Commits (see the `git-commit` skill).
- Commit, push or open a PR only when the user asks.
