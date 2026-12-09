@file:OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)

package com.jvcs.tracky.features.project.presentation.projectoverview

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import com.jvcs.tracky.analytics.api.AnalyticsEvent
import com.jvcs.tracky.analytics.api.FakeAnalyticsLogger
import com.jvcs.tracky.core.domain.auth.FakeAuthService
import com.jvcs.tracky.core.domain.auth.FakeSessionStorage
import com.jvcs.tracky.core.domain.auth.authInfo
import com.jvcs.tracky.core.domain.connectivity.FixedConnectivityObserver
import com.jvcs.tracky.core.domain.device.FakeInstallTimeProvider
import com.jvcs.tracky.core.domain.purchases.FakeEntitlementService
import com.jvcs.tracky.core.domain.purchases.FakeProAccessRepository
import com.jvcs.tracky.core.domain.purchases.FakeProStatusProvider
import com.jvcs.tracky.core.domain.sync.CountingRemoteSyncDataSource
import com.jvcs.tracky.core.domain.sync.DeltaSyncApplier
import com.jvcs.tracky.core.domain.sync.FakeCloudSyncGate
import com.jvcs.tracky.core.domain.sync.FakeLocalDataImportStore
import com.jvcs.tracky.core.domain.sync.FakeSyncCursorStore
import com.jvcs.tracky.core.domain.sync.testDeltaSyncApplier
import com.jvcs.tracky.core.domain.util.DataError
import com.jvcs.tracky.core.domain.util.EmptyResult
import com.jvcs.tracky.core.domain.util.FakeRunningTimerRepository
import com.jvcs.tracky.core.domain.util.FakeTimeProvider
import com.jvcs.tracky.core.domain.util.Result
import com.jvcs.tracky.core.domain.util.TimeManager
import com.jvcs.tracky.core.domain.util.runningTimer
import com.jvcs.tracky.core.domain.util.testTimeManager
import com.jvcs.tracky.designsystem.util.UiText
import com.jvcs.tracky.features.onboarding.domain.FakeOnboardingStatusStore
import com.jvcs.tracky.features.project.domain.models.Project
import com.jvcs.tracky.features.project.domain.models.ProjectSubTask
import com.jvcs.tracky.features.project.domain.models.ProjectTask
import com.jvcs.tracky.features.project.domain.project.FakeFirstProjectStore
import com.jvcs.tracky.features.project.domain.project.FirstProjectCreatedTracker
import com.jvcs.tracky.features.project.domain.project.ProjectOrganizationRepository
import com.jvcs.tracky.features.project.domain.project.ProjectRepository
import com.jvcs.tracky.features.projecttracker.data.FakeSyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import tracky.composeapp.generated.resources.Res
import tracky.composeapp.generated.resources.error_disk_full
import tracky.composeapp.generated.resources.error_no_internet
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class ProjectOverviewViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val analytics = FakeAnalyticsLogger()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** Pinned: p1, p2 (indices 0, 1). Other: p3, p4 (indices 0, 1). */
    private fun seededProjects() =
        listOf(
            project("p1", isPinned = true, sortIndex = 0),
            project("p2", isPinned = true, sortIndex = 1),
            project("p3", sortIndex = 0),
            project("p4", sortIndex = 1),
        )

    private fun project(
        id: String,
        isPinned: Boolean = false,
        sortIndex: Long? = null,
    ) = Project(
        projectId = id,
        title = "title-$id",
        description = null,
        colorArgb = null,
        totalDurationMillis = null,
        startDateTimeUtc = Instant.fromEpochMilliseconds(0),
        isFinished = false,
        endDateTimeUtc = null,
        isPinned = isPinned,
        sortIndex = sortIndex,
    )

    /** Builds the ViewModel without subscribing to [state], so its `onStart` has not run yet. */
    private fun TestScope.createViewModel(
        repository: FakeProjectRepository,
        sessionStorage: FakeSessionStorage = FakeSessionStorage(authInfo()),
        authService: FakeAuthService = FakeAuthService(),
        proAccessRepository: FakeProAccessRepository = FakeProAccessRepository(),
        entitlementService: FakeEntitlementService = FakeEntitlementService(),
        deltaSyncApplier: DeltaSyncApplier = testDeltaSyncApplier(),
        proStatusProvider: FakeProStatusProvider = FakeProStatusProvider(),
        timeManager: TimeManager = testTimeManager(),
    ): ProjectOverviewViewModel =
        ProjectOverviewViewModel(
            cloudSyncGate = FakeCloudSyncGate(),
            projectRepository = repository,
            projectOrganizationRepository = repository,
            timeManager = timeManager,
            timeProvider = FakeTimeProvider(),
            sessionStorage = sessionStorage,
            authService = authService,
            connectivityObserver = FixedConnectivityObserver(),
            syncCursorStore = FakeSyncCursorStore(),
            deltaSyncApplier = deltaSyncApplier,
            // Shares the test scheduler, so `runCurrent` drives the logout teardown (`advanceUntilIdle`
            // skips background work) and the scope dies with the test instead of outliving it.
            applicationScope = backgroundScope,
            syncScheduler = FakeSyncScheduler(),
            onboardingStatusStore = FakeOnboardingStatusStore(),
            localDataImportStore = FakeLocalDataImportStore(),
            proAccessRepository = proAccessRepository,
            entitlementService = entitlementService,
            proStatusProvider = proStatusProvider,
            analyticsLogger = analytics,
            firstProjectCreatedTracker =
                FirstProjectCreatedTracker(
                    firstProjectStore = FakeFirstProjectStore(),
                    projectRepository = repository,
                    installTimeProvider = FakeInstallTimeProvider(),
                    timeProvider = FakeTimeProvider(),
                    analyticsLogger = analytics,
                ),
        )

    /**
     * Subscribes to [state], which starts its `WhileSubscribed` pipeline. `state`'s `onStart` runs
     * `loadProjectsFromServer()`, so call this *inside* a `viewModel.events.test { }` block whenever
     * the test asserts on what that initial load reports — the event channel is a rendezvous
     * channel, and a send with no collector attached parks instead of arriving.
     */
    private fun TestScope.startCollectingState(viewModel: ProjectOverviewViewModel) {
        backgroundScope.launch { viewModel.state.collect { } }
        testScheduler.advanceUntilIdle()
    }

    /** Starts the ViewModel with [state] collected, so its `WhileSubscribed` pipeline is running. */
    private fun TestScope.viewModelWith(
        repository: FakeProjectRepository,
        sessionStorage: FakeSessionStorage = FakeSessionStorage(authInfo()),
        authService: FakeAuthService = FakeAuthService(),
        proStatusProvider: FakeProStatusProvider = FakeProStatusProvider(),
        timeManager: TimeManager = testTimeManager(),
    ): ProjectOverviewViewModel =
        createViewModel(
            repository,
            sessionStorage,
            authService,
            proStatusProvider = proStatusProvider,
            timeManager = timeManager,
        ).also { startCollectingState(it) }

    /** The state is a `stateIn` flow, so let the dispatcher deliver pending updates before reading it. */
    private fun TestScope.stateOf(viewModel: ProjectOverviewViewModel): ProjectOverviewState {
        testScheduler.advanceUntilIdle()
        return viewModel.state.value
    }

    @Test
    fun state_splitsProjectsIntoSections() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            assertThat(stateOf(viewModel).pinnedProjects.map { it.projectId }).isEqualTo(listOf("p1", "p2"))
            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p3", "p4"))
        }

    @Test
    fun sortByModificationDate_countsTaskEditsAsModifyingTheProject() =
        runTest(dispatcher) {
            // "stale" was itself touched long ago, but one of its tasks was just edited; "fresh" has no
            // tasks and a newer stamp of its own. Sorting on the project's own stamp puts "fresh" first,
            // which is not what a user who just edited a task expects to see.
            val stale =
                project("stale").copy(
                    ownUpdatedAt = Instant.fromEpochMilliseconds(100),
                    projectTasks =
                        listOf(
                            task("t1", parentProjectId = "stale", ownUpdatedAt = Instant.fromEpochMilliseconds(300)),
                        ),
                )
            val fresh =
                project("fresh").copy(
                    ownUpdatedAt = Instant.fromEpochMilliseconds(200),
                    projectTasks = emptyList(),
                )
            val viewModel = viewModelWith(FakeProjectRepository(listOf(fresh, stale)))

            viewModel.onAction(ProjectOverviewAction.OnSortOptionSelected(SortOption.MODIFICATION_DATE))

            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("stale", "fresh"))
        }

    private fun task(
        id: String,
        parentProjectId: String,
        ownUpdatedAt: Instant,
    ) = ProjectTask(
        projectTaskId = id,
        title = "title-$id",
        description = null,
        durationMillis = null,
        startDateTimeUtc = Instant.fromEpochMilliseconds(0),
        parentProjectId = parentProjectId,
        isTimerRunning = false,
        ownUpdatedAt = ownUpdatedAt,
    )

    /**
     * Regression: a timed subtask is keyed in TimeManager by its own id, and the overview used to
     * match the running timer against task ids only, on tasks loaded without their subtasks — so
     * the project total stood still for as long as a subtask ran.
     */
    @Test
    fun aRunningSubTask_ticksTheProjectTotal() =
        runTest(dispatcher) {
            val timeProvider = FakeTimeProvider()
            val timers = FakeRunningTimerRepository()
            val timeManager = testTimeManager(repository = timers, timeProvider = timeProvider)
            val tracked =
                project("p1").copy(
                    projectTasks =
                        listOf(
                            task("t1", parentProjectId = "p1", ownUpdatedAt = Instant.fromEpochMilliseconds(0))
                                .copy(subTasks = listOf(subTask("s1", parentTaskId = "t1", durationMillis = 10_000L))),
                        ),
                )
            val viewModel = viewModelWith(FakeProjectRepository(listOf(tracked)), timeManager = timeManager)
            timers.startTimer(runningTimer(taskId = "t1", subTaskId = "s1", bankedDuration = 10.seconds))
            runCurrent()
            val before =
                viewModel.state.value.projects
                    .single()
                    .totalProjectDurationMillis

            timeProvider.now += 5.seconds
            advanceTimeBy(5.seconds)
            runCurrent()

            assertThat(before).isEqualTo(10_000L)
            assertThat(
                viewModel.state.value.projects
                    .single()
                    .totalProjectDurationMillis,
            ).isEqualTo(15_000L)
        }

    private fun subTask(
        id: String,
        parentTaskId: String,
        durationMillis: Long,
    ) = ProjectSubTask(
        projectSubTaskId = id,
        parentProjectTaskId = parentTaskId,
        parentProjectId = "p1",
        title = "title-$id",
        durationMillis = durationMillis,
        isTimerRunning = false,
        startDateTimeUtc = Instant.fromEpochMilliseconds(0),
    )

    @Test
    fun onReorderMove_reordersWithinASection() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            viewModel.onAction(ProjectOverviewAction.OnReorderMove(fromId = "p4", toId = "p3"))

            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p4", "p3"))
            assertThat(stateOf(viewModel).pinnedProjects.map { it.projectId }).isEqualTo(listOf("p1", "p2"))
        }

    @Test
    fun onReorderMove_ignoresCrossSectionMoves() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            // Dragging an unpinned card onto a pinned one must not change either section — pin state is
            // not something a reorder is allowed to decide.
            viewModel.onAction(ProjectOverviewAction.OnReorderMove(fromId = "p3", toId = "p1"))

            assertThat(stateOf(viewModel).pinnedProjects.map { it.projectId }).isEqualTo(listOf("p1", "p2"))
            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p3", "p4"))
        }

    @Test
    fun onReorderCancel_revertsToThePersistedOrder() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            viewModel.onAction(ProjectOverviewAction.OnReorderMove(fromId = "p4", toId = "p3"))
            viewModel.onAction(ProjectOverviewAction.OnReorderCancel)

            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p3", "p4"))
        }

    @Test
    fun onReorderCommit_whenWriteFails_revertsTheOrder_andReportsTheError() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    reorderResult = Result.Error(DataError.Local.DISK_FULL)
                }
            val viewModel = viewModelWith(repository)

            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnReorderMove(fromId = "p4", toId = "p3"))
                viewModel.onAction(ProjectOverviewAction.OnReorderCommit("p4"))
                testScheduler.advanceUntilIdle()

                assertThat(
                    awaitItem(),
                ).isEqualTo(ProjectOverviewEvent.ReorderError(UiText.Resource(Res.string.error_disk_full)))
                expectNoEvents()
            }

            // The snackbar must not contradict the list: both say the reorder did not happen.
            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p3", "p4"))
        }

    @Test
    fun loadProjectsFromServer_whenOffline_reportsNoInternet_ratherThanUnknown() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    fetchResult = Result.Error(DataError.Remote.NO_INTERNET)
                }
            val viewModel = createViewModel(repository)

            viewModel.events.test {
                startCollectingState(viewModel) // `state`'s `onStart` runs `loadProjectsFromServer()`.

                // The user must be told the connection is the problem, not shown "an unknown error happened".
                assertThat(
                    awaitItem(),
                ).isEqualTo(ProjectOverviewEvent.Error(UiText.Resource(Res.string.error_no_internet)))
                expectNoEvents()
            }

            // A failed pull still has to clear the spinner, or the screen hangs on the loading state.
            assertThat(stateOf(viewModel).isLoading).isFalse()
        }

    @Test
    fun loadProjectsFromServer_on402WhileTheStoreSaysPro_refreshesTheServer_andRetriesQuietly() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    fetchResults += Result.Error(DataError.Remote.PAYMENT_REQUIRED)
                }
            val entitlementService = FakeEntitlementService(Result.Success(true))
            val viewModel =
                createViewModel(
                    repository,
                    proAccessRepository = FakeProAccessRepository(result = Result.Success(true)),
                    entitlementService = entitlementService,
                )

            viewModel.events.test {
                startCollectingState(viewModel)
                // The server was only behind the store; the user never learns it was.
                expectNoEvents()
            }

            assertThat(entitlementService.refreshCalls).isEqualTo(1)
            assertThat(repository.fetchCalls).isEqualTo(2)
            assertThat(stateOf(viewModel).isLoading).isFalse()
        }

    @Test
    fun loadProjectsFromServer_on402WhileTheStoreSaysFree_asksForPro_withoutARefresh() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    fetchResult = Result.Error(DataError.Remote.PAYMENT_REQUIRED)
                }
            val entitlementService = FakeEntitlementService()
            val viewModel =
                createViewModel(
                    repository,
                    proAccessRepository = FakeProAccessRepository(result = Result.Success(false)),
                    entitlementService = entitlementService,
                )

            viewModel.events.test {
                startCollectingState(viewModel)
                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.ProRequired)
                expectNoEvents()
            }

            assertThat(entitlementService.refreshCalls).isEqualTo(0)
            assertThat(repository.fetchCalls).isEqualTo(1)
        }

    @Test
    fun loadProjectsFromServer_on402_whenTheRefreshFailsOrSaysFree_asksForProOnce() =
        runTest(dispatcher) {
            val refreshResults =
                listOf<Result<Boolean, DataError.Remote>>(
                    Result.Success(false),
                    Result.Error(DataError.Remote.SERVICE_UNAVAILABLE),
                    Result.Error(DataError.Remote.TOO_MANY_REQUESTS),
                )
            refreshResults.forEach { refreshResult ->
                val repository =
                    FakeProjectRepository(seededProjects()).apply {
                        fetchResult = Result.Error(DataError.Remote.PAYMENT_REQUIRED)
                    }
                val entitlementService = FakeEntitlementService(refreshResult)
                val viewModel =
                    createViewModel(
                        repository,
                        proAccessRepository = FakeProAccessRepository(result = Result.Success(true)),
                        entitlementService = entitlementService,
                    )

                viewModel.events.test {
                    startCollectingState(viewModel)
                    assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.ProRequired)
                    expectNoEvents()
                }

                assertThat(entitlementService.refreshCalls).isEqualTo(1)
                assertThat(repository.fetchCalls).isEqualTo(1)
            }
        }

    @Test
    fun loadProjectsFromServer_whenTheRetryIs402Too_asksForProOnce_withoutAnotherRefresh() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    // The retry after the refresh is refused as well: RevenueCat and the store disagree.
                    fetchResult = Result.Error(DataError.Remote.PAYMENT_REQUIRED)
                }
            val entitlementService = FakeEntitlementService(Result.Success(true))
            val viewModel =
                createViewModel(
                    repository,
                    proAccessRepository = FakeProAccessRepository(result = Result.Success(true)),
                    entitlementService = entitlementService,
                )

            viewModel.events.test {
                startCollectingState(viewModel)
                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.ProRequired)
                expectNoEvents()
            }

            assertThat(entitlementService.refreshCalls).isEqualTo(1)
            assertThat(repository.fetchCalls).isEqualTo(2)
        }

    @Test
    fun pullToRefresh_on402WhileTheStoreSaysPro_refreshesTheServer_andRetriesThePull() =
        runTest(dispatcher) {
            val remote = CountingRemoteSyncDataSource(failures = 1, failure = DataError.Remote.PAYMENT_REQUIRED)
            val entitlementService = FakeEntitlementService(Result.Success(true))
            val viewModel =
                createViewModel(
                    FakeProjectRepository(seededProjects()),
                    proAccessRepository = FakeProAccessRepository(result = Result.Success(true)),
                    entitlementService = entitlementService,
                    deltaSyncApplier = testDeltaSyncApplier(remote = remote),
                )

            viewModel.events.test {
                startCollectingState(viewModel)
                viewModel.onAction(ProjectOverviewAction.OnPullToRefresh)
                testScheduler.advanceUntilIdle()
                expectNoEvents()
            }

            assertThat(entitlementService.refreshCalls).isEqualTo(1)
            assertThat(remote.calls).isEqualTo(2)
        }

    @Test
    fun aLater402OnTheSameScreen_asksForPro_withoutAnotherRefresh() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    fetchResults += Result.Error(DataError.Remote.PAYMENT_REQUIRED)
                }
            val remote = CountingRemoteSyncDataSource(failures = 1, failure = DataError.Remote.PAYMENT_REQUIRED)
            val entitlementService = FakeEntitlementService(Result.Success(true))
            val viewModel =
                createViewModel(
                    repository,
                    proAccessRepository = FakeProAccessRepository(result = Result.Success(true)),
                    entitlementService = entitlementService,
                    deltaSyncApplier = testDeltaSyncApplier(remote = remote),
                )

            viewModel.events.test {
                startCollectingState(viewModel) // 402, refresh, retry succeeds.
                viewModel.onAction(ProjectOverviewAction.OnPullToRefresh)
                // The server would refuse a second refresh this soon, so the 402 stands.
                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.ProRequired)
                expectNoEvents()
            }

            assertThat(entitlementService.refreshCalls).isEqualTo(1)
            assertThat(remote.calls).isEqualTo(1)
        }

    @Test
    fun a402WhileTheRefreshIsRunning_waitsForIt_andRetriesToo() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    fetchResults += Result.Error(DataError.Remote.PAYMENT_REQUIRED)
                }
            val remote = CountingRemoteSyncDataSource(failures = 1, failure = DataError.Remote.PAYMENT_REQUIRED)
            val entitlementService = FakeEntitlementService(Result.Success(true), latency = 1.seconds)
            val viewModel =
                createViewModel(
                    repository,
                    proAccessRepository = FakeProAccessRepository(result = Result.Success(true)),
                    entitlementService = entitlementService,
                    deltaSyncApplier = testDeltaSyncApplier(remote = remote),
                )

            viewModel.events.test {
                // The first load's 402 starts the refresh, which is still running when the
                // pull-to-refresh gets its own 402.
                backgroundScope.launch { viewModel.state.collect { } }
                runCurrent()
                viewModel.onAction(ProjectOverviewAction.OnPullToRefresh)
                testScheduler.advanceUntilIdle()
                expectNoEvents()
            }

            assertThat(entitlementService.refreshCalls).isEqualTo(1)
            assertThat(repository.fetchCalls).isEqualTo(2)
            assertThat(remote.calls).isEqualTo(2)
        }

    @Test
    fun loadProjectsFromServer_whenItSucceeds_reportsNothing_andClearsLoading() =
        runTest(dispatcher) {
            val viewModel = createViewModel(FakeProjectRepository(seededProjects()))

            viewModel.events.test {
                startCollectingState(viewModel)
                expectNoEvents()
            }

            assertThat(stateOf(viewModel).isLoading).isFalse()
        }

    @Test
    fun onReorderCommit_whenWriteSucceeds_keepsTheNewOrder_evenBeforeTheSourceCatchesUp() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository)

            viewModel.onAction(ProjectOverviewAction.OnReorderMove(fromId = "p4", toId = "p3"))
            viewModel.onAction(ProjectOverviewAction.OnReorderCommit("p4"))
            testScheduler.advanceUntilIdle()

            // The commit carries only the dragged card; the section order comes from the ViewModel.
            assertThat(repository.reorderCalls).isEqualTo(listOf(listOf("p4", "p3")))

            // The DB re-emits the pre-reorder order while the write is still settling; replaying it would
            // undo the move the user just made in front of their eyes.
            repository.emit(seededProjects())
            testScheduler.advanceUntilIdle()

            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p4", "p3"))
        }

    @Test
    fun newProject_appearsAtTheTop_withoutDisturbingTheReorderedOrder() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository)

            viewModel.onAction(ProjectOverviewAction.OnReorderMove(fromId = "p4", toId = "p3"))
            repository.emit(seededProjects() + project("p5")) // no sortIndex yet -> sorts first
            testScheduler.advanceUntilIdle()

            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p5", "p4", "p3"))
        }

    @Test
    fun pinnedProject_movesToTheTopOfItsNewSection_afterTheReindexArrives() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository)

            // A pin lands in two emissions: the flag flip first, where p4 still carries its old index and
            // ties with p2, then the re-index that actually puts it on top.
            repository.emit(
                listOf(
                    project("p1", isPinned = true, sortIndex = 0),
                    project("p2", isPinned = true, sortIndex = 1),
                    project("p4", isPinned = true, sortIndex = 1),
                    project("p3", sortIndex = 0),
                ),
            )
            repository.emit(
                listOf(
                    project("p4", isPinned = true, sortIndex = 0),
                    project("p1", isPinned = true, sortIndex = 1),
                    project("p2", isPinned = true, sortIndex = 2),
                    project("p3", sortIndex = 0),
                ),
            )
            testScheduler.advanceUntilIdle()

            // Holding on to the first emission's order would strand the pinned card at the bottom.
            assertThat(stateOf(viewModel).pinnedProjects.map { it.projectId }).isEqualTo(listOf("p4", "p1", "p2"))
        }

    @Test
    fun searchQuery_filtersBothSections() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            viewModel.onAction(ProjectOverviewAction.OnSearchQueryChange("p3"))

            assertThat(stateOf(viewModel).pinnedProjects.isEmpty()).isTrue()
            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("p3"))
        }

    @Test
    fun onPinSelectedClick_pinsTheWholeSelectionInOneCall() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository)

            viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p3"))
            viewModel.onAction(ProjectOverviewAction.OnProjectCardToggleSelection("p4"))
            viewModel.onAction(ProjectOverviewAction.OnPinSelectedClick)
            testScheduler.advanceUntilIdle()

            // One gesture, one repository call — the repository re-indexes the target section once.
            assertThat(repository.pinCalls.size).isEqualTo(1)
            val (ids, isPinned) = repository.pinCalls.single()
            assertThat(ids.toSet()).isEqualTo(setOf("p3", "p4"))
            assertThat(isPinned).isTrue()
        }

    @Test
    fun selectionAndDialogToggles_flipTheirFlags() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p3"))
            assertThat(stateOf(viewModel).isEditModeActive).isTrue()
            viewModel.onAction(ProjectOverviewAction.OnProjectCardToggleSelection("p3"))
            assertThat(stateOf(viewModel).isEditModeActive).isFalse()
            viewModel.onAction(ProjectOverviewAction.OnProjectCardToggleSelection("p4"))
            viewModel.onAction(ProjectOverviewAction.OnReorderDragStart)
            assertThat(stateOf(viewModel).selectedProjectIds).isEqualTo(emptySet())

            viewModel.onAction(ProjectOverviewAction.OnDeleteSelectedClick)
            assertThat(stateOf(viewModel).isDeleteConfirmationDialogVisible).isTrue()
            viewModel.onAction(ProjectOverviewAction.OnDismissDeleteDialog)
            viewModel.onAction(ProjectOverviewAction.OnFabClick)
            viewModel.onAction(ProjectOverviewAction.OnToggleSortBottomSheet)
            viewModel.onAction(ProjectOverviewAction.OnToggleViewMode)
            viewModel.onAction(ProjectOverviewAction.OnLogoutClick)
            with(stateOf(viewModel)) {
                assertThat(isDeleteConfirmationDialogVisible).isFalse()
                assertThat(isAddNewProjectBottomSheetVisible).isTrue()
                assertThat(isSortBottomSheetVisible).isTrue()
                assertThat(isGridView).isTrue()
                assertThat(showLogoutConfirmation).isTrue()
            }

            viewModel.onAction(ProjectOverviewAction.OnToggleAddNewProjectBottomSheet)
            viewModel.onAction(ProjectOverviewAction.OnDismissLogoutConfirmation)
            viewModel.onAction(ProjectOverviewAction.OnExitEditMode)
            assertThat(stateOf(viewModel).isAddNewProjectBottomSheetVisible).isFalse()
            assertThat(stateOf(viewModel).showLogoutConfirmation).isFalse()
        }

    @Test
    fun sortByCreationDate_putsTheNewestFirst_andClosesTheSheet() =
        runTest(dispatcher) {
            val projects =
                listOf("old" to 1L, "new" to 3L, "mid" to 2L).map { (id, start) ->
                    project(id).copy(startDateTimeUtc = Instant.fromEpochMilliseconds(start))
                }
            val viewModel = viewModelWith(FakeProjectRepository(projects))

            viewModel.onAction(ProjectOverviewAction.OnToggleSortBottomSheet)
            viewModel.onAction(ProjectOverviewAction.OnSortOptionSelected(SortOption.CREATION_DATE))

            assertThat(stateOf(viewModel).otherProjects.map { it.projectId }).isEqualTo(listOf("new", "mid", "old"))
            assertThat(stateOf(viewModel).isSortBottomSheetVisible).isFalse()
        }

    @Test
    fun archivingAndTrashing_writeTheSelection_andReportAFailure() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(seededProjects()).apply {
                    writeResult =
                        Result.Error(DataError.Local.DISK_FULL)
                }
            val viewModel = viewModelWith(repository)

            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p3"))
                viewModel.onAction(ProjectOverviewAction.OnArchiveSelectedClick)
                testScheduler.advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.ArchiveError)

                viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p4"))
                viewModel.onAction(ProjectOverviewAction.OnConfirmDelete)
                testScheduler.advanceUntilIdle()
                assertThat(awaitItem())
                    .isEqualTo(ProjectOverviewEvent.AddToTrashError(UiText.Resource(Res.string.error_disk_full)))

                viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p1"))
                viewModel.onAction(ProjectOverviewAction.OnPinSelectedClick)
                testScheduler.advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.PinError)
            }

            assertThat(repository.archivedIds).isEqualTo(listOf("p3"))
            assertThat(repository.trashedIds).isEqualTo(listOf("p4"))
            assertThat(stateOf(viewModel).isEditModeActive).isFalse()
        }

    // --- Basic free user (Requirements/basic_free_user_flow.md) ---

    private fun projects(count: Int) = (1..count).map { project("p$it") }

    @Test
    fun aFreeUserWithFiveProjects_seesTheLimitDialog_insteadOfTheSheet() =
        runTest(dispatcher) {
            val viewModel =
                viewModelWith(
                    FakeProjectRepository(projects(5)),
                    proStatusProvider = FakeProStatusProvider(isPro = false),
                )

            viewModel.onAction(ProjectOverviewAction.OnFabClick)

            with(stateOf(viewModel)) {
                assertThat(isProjectLimitDialogVisible).isTrue()
                assertThat(isAddNewProjectBottomSheetVisible).isFalse()
            }
        }

    @Test
    fun aFreeUserWithFourProjects_opensTheSheet_withoutAskingForPro() =
        runTest(dispatcher) {
            val pro = FakeProStatusProvider(isPro = false)
            val viewModel = viewModelWith(FakeProjectRepository(projects(4)), proStatusProvider = pro)

            viewModel.onAction(ProjectOverviewAction.OnToggleAddNewProjectBottomSheet)

            assertThat(stateOf(viewModel).isAddNewProjectBottomSheetVisible).isTrue()
            assertThat(stateOf(viewModel).isProjectLimitDialogVisible).isFalse()
            assertThat(pro.calls).isEqualTo(0)
        }

    @Test
    fun trashedAndArchivedProjects_countTowardTheLimit() =
        runTest(dispatcher) {
            val stored =
                projects(3) +
                    project("archived").copy(isArchived = true) +
                    project("trashed").copy(trashedAt = Instant.fromEpochMilliseconds(1))
            val viewModel =
                viewModelWith(FakeProjectRepository(stored), proStatusProvider = FakeProStatusProvider(isPro = false))

            // The sheet's own toggle is gated the same way as the FAB.
            viewModel.onAction(ProjectOverviewAction.OnToggleAddNewProjectBottomSheet)

            assertThat(stateOf(viewModel).isProjectLimitDialogVisible).isTrue()
            assertThat(stateOf(viewModel).isAddNewProjectBottomSheetVisible).isFalse()
        }

    @Test
    fun aProUserWithFiveProjects_opensTheSheet() =
        runTest(dispatcher) {
            val viewModel =
                viewModelWith(
                    FakeProjectRepository(projects(5)),
                    proStatusProvider = FakeProStatusProvider(isPro = true),
                )

            viewModel.onAction(ProjectOverviewAction.OnFabClick)

            assertThat(stateOf(viewModel).isAddNewProjectBottomSheetVisible).isTrue()
            assertThat(stateOf(viewModel).isProjectLimitDialogVisible).isFalse()
        }

    @Test
    fun closingTheSheet_neverChecksTheLimit() =
        runTest(dispatcher) {
            val pro = FakeProStatusProvider(isPro = true)
            val viewModel = viewModelWith(FakeProjectRepository(projects(5)), proStatusProvider = pro)
            viewModel.onAction(ProjectOverviewAction.OnFabClick)
            testScheduler.advanceUntilIdle()
            val callsToOpen = pro.calls

            viewModel.onAction(ProjectOverviewAction.OnFabClick)

            assertThat(stateOf(viewModel).isAddNewProjectBottomSheetVisible).isFalse()
            assertThat(pro.calls).isEqualTo(callsToOpen)
        }

    @Test
    fun theLimitDialog_offersOpenThePaywall_andCancelCloses() =
        runTest(dispatcher) {
            val viewModel =
                viewModelWith(
                    FakeProjectRepository(projects(5)),
                    proStatusProvider = FakeProStatusProvider(isPro = false),
                )
            viewModel.onAction(ProjectOverviewAction.OnFabClick)
            assertThat(stateOf(viewModel).isProjectLimitDialogVisible).isTrue()
            viewModel.onAction(ProjectOverviewAction.OnDismissProjectLimitDialog)
            assertThat(stateOf(viewModel).isProjectLimitDialogVisible).isFalse()

            viewModel.onAction(ProjectOverviewAction.OnFabClick)
            testScheduler.advanceUntilIdle()
            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnShowSubscriptionOffersClick)
                testScheduler.advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.NavigateToPaywall)
            }
            assertThat(stateOf(viewModel).isProjectLimitDialogVisible).isFalse()
        }

    @Test
    fun addingASixthProject_whileFree_savesNothing_andShowsTheLimitDialog() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(projects(4))
            val viewModel = viewModelWith(repository, proStatusProvider = FakeProStatusProvider(isPro = false))
            viewModel.onAction(ProjectOverviewAction.OnFabClick)
            assertThat(stateOf(viewModel).isAddNewProjectBottomSheetVisible).isTrue()
            // Another device's sync fills the fifth slot while the sheet is open.
            repository.emit(projects(5))

            viewModel.onAction(ProjectOverviewAction.OnAddProjectClick("Garden"))

            with(stateOf(viewModel)) {
                assertThat(isProjectLimitDialogVisible).isTrue()
                assertThat(isAddNewProjectBottomSheetVisible).isFalse()
            }
            assertThat(repository.upserted).isEqualTo(emptyList())
        }

    @Test
    fun archivingWhileFree_opensThePaywall_archivesNothing_andKeepsTheSelection() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository, proStatusProvider = FakeProStatusProvider(isPro = false))
            viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p3"))

            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnArchiveSelectedClick)
                testScheduler.advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.NavigateToPaywall)
            }
            assertThat(repository.archivedIds).isEqualTo(emptyList())
            assertThat(stateOf(viewModel).selectedProjectIds).isEqualTo(setOf("p3"))
        }

    @Test
    fun pinningWhileFree_opensThePaywall_andPinsNothing() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository, proStatusProvider = FakeProStatusProvider(isPro = false))
            viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p3"))

            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnPinSelectedClick)
                testScheduler.advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.NavigateToPaywall)
            }
            assertThat(repository.pinCalls).isEqualTo(emptyList())
        }

    @Test
    fun unpinningWhileFree_stillUnpins() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository, proStatusProvider = FakeProStatusProvider(isPro = false))
            viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p1"))

            viewModel.onAction(ProjectOverviewAction.OnPinSelectedClick)
            testScheduler.advanceUntilIdle()

            assertThat(repository.pinCalls).isEqualTo(listOf(listOf("p1") to false))
        }

    @Test
    fun archivingAsPro_stillArchives() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(seededProjects())
            val viewModel = viewModelWith(repository, proStatusProvider = FakeProStatusProvider(isPro = true))
            viewModel.onAction(ProjectOverviewAction.OnProjectCardLongPress("p3"))

            viewModel.onAction(ProjectOverviewAction.OnArchiveSelectedClick)
            testScheduler.advanceUntilIdle()

            assertThat(repository.archivedIds).isEqualTo(listOf("p3"))
        }

    @Test
    fun everyTimeTheScreenResumes_itIsLoggedAsViewed() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            // First shown, then back from a project.
            viewModel.onAction(ProjectOverviewAction.OnScreenResumed)
            viewModel.onAction(ProjectOverviewAction.OnScreenResumed)

            val viewed = AnalyticsEvent.ProjectOverviewScreenViewed(screenName = "project_overview")
            assertThat(analytics.events).containsExactly(viewed, viewed)
        }

    @Test
    fun addingAProject_savesIt_closesTheSheet_andOpensIt() =
        runTest(dispatcher) {
            val repository = FakeProjectRepository(emptyList())
            val viewModel = viewModelWith(repository)
            viewModel.onAction(ProjectOverviewAction.OnFabClick)

            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnAddProjectClick("Garden"))
                testScheduler.advanceUntilIdle()

                val saved = repository.upserted.single()
                assertThat(saved.title).isEqualTo("Garden")
                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.NewProjectSaved(saved.projectId))
            }
            assertThat(stateOf(viewModel).isAddNewProjectBottomSheetVisible).isFalse()
            assertThat(analytics.events).containsExactly(AnalyticsEvent.FirstProjectCreated(secondsSinceInstall = 0))
        }

    @Test
    fun addingAProject_nextToOnesFromBeforeTheEventExisted_isNotLoggedAsTheFirst() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnAddProjectClick("Garden"))
                testScheduler.advanceUntilIdle()
                awaitItem()
            }
            assertThat(analytics.events).isEmpty()
        }

    @Test
    fun addingAProject_thatFailsToSave_reportsIt() =
        runTest(dispatcher) {
            val repository =
                FakeProjectRepository(emptyList()).apply {
                    writeResult =
                        Result.Error(DataError.Local.DISK_FULL)
                }
            val viewModel = viewModelWith(repository)

            viewModel.events.test {
                viewModel.onAction(ProjectOverviewAction.OnAddProjectClick("Garden"))
                testScheduler.advanceUntilIdle()

                assertThat(
                    awaitItem(),
                ).isEqualTo(ProjectOverviewEvent.Error(UiText.Resource(Res.string.error_disk_full)))
            }
            // Nothing was created, so the first project is still to come.
            assertThat(analytics.events).isEmpty()
        }

    @Test
    fun loggingOut_endsTheSession_orReportsWhyItCouldNot() =
        runTest(dispatcher) {
            val sessionStorage = FakeSessionStorage(authInfo())
            val authService = FakeAuthService()
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()), sessionStorage, authService)

            viewModel.events.test {
                authService.logoutResult = Result.Error(DataError.Remote.NO_INTERNET)
                viewModel.onAction(ProjectOverviewAction.OnConfirmLogout)
                testScheduler.advanceUntilIdle()
                assertThat(awaitItem())
                    .isEqualTo(ProjectOverviewEvent.OnLogoutError(UiText.Resource(Res.string.error_no_internet)))

                authService.logoutResult = Result.Success(Unit)
                viewModel.onAction(ProjectOverviewAction.OnConfirmLogout)
                testScheduler.advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(ProjectOverviewEvent.OnLogoutSuccess)
            }

            // The teardown runs on the application scope, which is background work: advanceUntilIdle
            // stops short of it, runCurrent does not.
            testScheduler.runCurrent()
            assertThat(authService.logoutCalls.size).isEqualTo(2)
            assertThat(authService.clearTokenCacheCount).isEqualTo(1)
            assertThat(sessionStorage.current).isEqualTo(null)
        }

    @Test
    fun pullToRefresh_clearsTheSpinnerWhenDone() =
        runTest(dispatcher) {
            val viewModel = viewModelWith(FakeProjectRepository(seededProjects()))

            viewModel.onAction(ProjectOverviewAction.OnPullToRefresh)

            assertThat(stateOf(viewModel).isRefreshing).isFalse()
        }
}

// --- Fake -----------------------------------------------------------------------------------------

private class FakeProjectRepository(initial: List<Project>) :
    ProjectRepository,
    ProjectOrganizationRepository {
    private val projectsFlow = MutableStateFlow(initial)
    var reorderResult: EmptyResult<DataError> = Result.Success(Unit)
    var fetchResult: EmptyResult<DataError> = Result.Success(Unit)

    /** Answers fetches in order; once empty, a fetch answers [fetchResult]. */
    val fetchResults = ArrayDeque<EmptyResult<DataError>>()
    var fetchCalls = 0
        private set
    val reorderCalls = mutableListOf<List<String>>()
    val pinCalls = mutableListOf<Pair<List<String>, Boolean>>()

    /** What every archive, trash, pin and upsert returns. */
    var writeResult: EmptyResult<DataError> = Result.Success(Unit)
    val archivedIds = mutableListOf<String>()
    val trashedIds = mutableListOf<String>()
    val upserted = mutableListOf<Project>()

    fun emit(projects: List<Project>) {
        projectsFlow.value = projects
    }

    override fun getProjects(): Flow<List<Project>> = projectsFlow

    override fun getActiveProjects(): Flow<List<Project>> =
        projectsFlow
            .map { projects -> projects.filter { !it.isArchived && !it.isFinished && it.trashedAt == null } }

    override suspend fun fetchProjects(): EmptyResult<DataError> {
        fetchCalls++
        return fetchResults.removeFirstOrNull() ?: fetchResult
    }

    override suspend fun reorderProjects(orderedProjectIds: List<String>): EmptyResult<DataError> {
        reorderCalls += orderedProjectIds
        return reorderResult
    }

    override suspend fun setProjectsPinned(projectIds: List<String>, isPinned: Boolean): EmptyResult<DataError> {
        pinCalls += projectIds to isPinned
        return writeResult
    }

    override fun getArchivedProjects(): Flow<List<Project>> = flowOf(emptyList())

    override fun getTrashedProjects(): Flow<List<Project>> = flowOf(emptyList())

    override suspend fun getProjectById(projectId: String): Result<Project?, DataError> =
        Result.Success(projectsFlow.value.find { it.projectId == projectId })

    override fun observeProjectById(projectId: String): Flow<Project?> =
        projectsFlow.map { projects -> projects.find { it.projectId == projectId } }

    override fun observeProjectWithTaskTreeById(projectId: String): Flow<Project?> = observeProjectById(projectId)

    override suspend fun getProjectWithTasksByProjectId(projectId: String): Result<Project?, DataError> =
        getProjectById(projectId)

    override suspend fun upsertProject(project: Project): EmptyResult<DataError> {
        upserted += project
        // Like the real repository, a saved project is listed from then on.
        if (writeResult is Result.Success) {
            projectsFlow.value = projectsFlow.value.filter { it.projectId != project.projectId } + project
        }
        return writeResult
    }

    override suspend fun setProjectArchived(projectId: String, isArchived: Boolean): EmptyResult<DataError> {
        archivedIds += projectId
        return writeResult
    }

    override suspend fun setProjectTrashed(projectId: String, trashedAt: Instant?): EmptyResult<DataError> {
        trashedIds += projectId
        return writeResult
    }

    override suspend fun purgeExpiredTrashedProjects(cutoff: Instant): EmptyResult<DataError> = Result.Success(Unit)

    override suspend fun deleteProject(projectId: String): EmptyResult<DataError> = Result.Success(Unit)

    override suspend fun deleteAllProjects(): EmptyResult<DataError> = Result.Success(Unit)

    override suspend fun syncPendingProjects(): EmptyResult<DataError> = Result.Success(Unit)
}
