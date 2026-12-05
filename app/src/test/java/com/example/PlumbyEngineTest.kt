package com.example

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.data.ProgressRepository
import com.example.data.SavedLevelSession
import com.example.engine.FlowSolver
import com.example.engine.GameMode
import com.example.engine.LevelGenerator
import com.example.engine.PipeBits
import com.example.engine.Tier
import com.example.ui.game.GameViewModel
import com.example.ui.game.PlayPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlumbyEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `verify BuildConfig branding fields`() {
        assertEquals("com.znraznra.plumby", BuildConfig.APPLICATION_ID)
        assertEquals("znraznra", BuildConfig.DEVELOPER_NAME)
        assertEquals("plumby", BuildConfig.PROJECT_SLUG)
        assertEquals("Plumby!", BuildConfig.APP_DISPLAY_NAME)
    }

    @Test
    fun `bitmask rotations roundtrip cleanly`() {
        for (mask in 0..15) {
            var m = mask
            repeat(4) { m = PipeBits.rotateCW(m) }
            assertEquals(mask, m)

            m = mask
            repeat(4) { m = PipeBits.rotateCCW(m) }
            assertEquals(mask, m)
        }
    }

    @Test
    fun `all 100 campaign levels are deterministic, un-solved initially, and 100 percent leak-free when solved`() {
        val solver = FlowSolver()
        for (level in 1..Tier.TOTAL_CAMPAIGN_LEVELS) {
            val bp1 = LevelGenerator.generateLevel(level)
            val bp2 = LevelGenerator.generateLevel(level)

            assertEquals("Seed mismatch on level $level", bp1.seed, bp2.seed)
            assertTrue("Initial masks deterministic on level $level", bp1.initialMasks.contentEquals(bp2.initialMasks))

            val expectedSize = Tier.forLevel(level).gridSize
            assertEquals(expectedSize, bp1.gridSize)

            val initialFlow = solver.evaluate(bp1.gridSize, bp1.initialTypes, bp1.initialMasks)
            assertFalse("Level $level should not start solved", initialFlow.isWon)

            val solvedFlow = solver.evaluate(bp1.gridSize, bp1.solvedTypes, bp1.solvedMasks)
            assertTrue("Level $level solved blueprint must win", solvedFlow.isWon)
            assertEquals("Level $level solved blueprint must have 0 leaks", 0, solvedFlow.leakCount)
            assertEquals(solvedFlow.totalCisterns, solvedFlow.wetCisterns)
            assertTrue(solvedFlow.gatesUnlocked)
        }
    }

    @Test
    fun `DataStore persists highest unlocked level and active level state across restarts`() {
        runBlocking {
            val dsFile = File(tempFolder.root, "plumby_test.preferences_pb")
            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val ds1 = PreferenceDataStoreFactory.create(scope = scope1) { dsFile }
            val repo1 = ProgressRepository(ds1, scope1)

            val bp = LevelGenerator.generateLevel(4)
            repo1.recordCompletion(levelNumber = 3, starsEarned = 3, moves = 6, elapsedSeconds = 18)

            val saved = SavedLevelSession(
                levelNumber = bp.levelNumber,
                seed = bp.seed,
                isCustomSeed = false,
                mode = GameMode.BLUEPRINT,
                gridSize = bp.gridSize,
                moves = 4,
                elapsedSeconds = 22,
                flowRadius = Int.MAX_VALUE,
                prepRemainingMs = 0L,
                phase = PlayPhase.ACTIVE_FLOW,
                types = bp.initialTypes,
                masks = bp.initialMasks,
                flags = bp.initialFlags,
                undoStack = intArrayOf(1024, 2048),
                resumeOnLaunch = true
            )
            repo1.saveActiveSession(saved)
            delay(250)
            scope1.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            scope1.coroutineContext[kotlinx.coroutines.Job]?.join()

            // Re-open DataStore on a fresh ProgressRepository instance
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val ds2 = PreferenceDataStoreFactory.create(scope = scope2) { dsFile }
            val repo2 = ProgressRepository(ds2, scope2)

            var loaded = repo2.state.value
            for (attempt in 0 until 40) {
                if (loaded.isLoaded) break
                delay(25)
                loaded = repo2.state.value
            }
            assertTrue(loaded.isLoaded)
            assertEquals(4, loaded.highestUnlockedLevel)
            assertEquals(3, loaded.records[3]?.stars)

            val restored = loaded.savedSession
            assertNotNull(restored)
            assertEquals(4, restored!!.levelNumber)
            assertEquals(4, restored.moves)
            assertEquals(22, restored.elapsedSeconds)
            assertEquals(GameMode.BLUEPRINT, restored.mode)
            assertTrue(restored.resumeOnLaunch)
            assertArrayEquals(bp.initialMasks, restored.masks)
            assertArrayEquals(intArrayOf(1024, 2048), restored.undoStack)
            scope2.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            scope2.coroutineContext[kotlinx.coroutines.Job]?.join()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `hint highlights optimal rotation, decrements balance, and enforces recharge cooldown timer`() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runBlocking {
                val dsFile = File(tempFolder.root, "plumby_hint_test.preferences_pb")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val ds = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
                val repo = ProgressRepository(ds, scope)
                val vm = GameViewModel(repo)

                assertEquals(ProgressRepository.DEFAULT_STARTING_HINTS, repo.state.value.hintCount)

                vm.startLevel(levelNumber = 1, mode = GameMode.BLUEPRINT)
                val initial = vm.uiState.value
                assertEquals(0L, initial.hintCooldownRemainingMs)

                // First hint succeeds, decrements balance, and starts cooldown timer
                assertTrue(vm.showHint())
                assertEquals(ProgressRepository.DEFAULT_STARTING_HINTS - 1, repo.state.value.hintCount)
                val afterFirst = vm.uiState.value
                val firstHint = afterFirst.hint
                assertNotNull(firstHint)
                assertTrue(firstHint!!.rotationsNeeded >= 1 || firstHint.slideTargetCell != -1)
                assertEquals(GameViewModel.HINT_COOLDOWN_MS, afterFirst.hintCooldownRemainingMs)

                // Immediate second hint is blocked while active / recharging
                assertFalse(vm.showHint())

                // Resolve the hinted move completely
                if (firstHint.slideTargetCell != -1) {
                    assertTrue(vm.slideTile(firstHint.primaryCell, firstHint.slideTargetCell))
                } else {
                    if (firstHint.rotationsNeeded > 1) {
                        val expectedAfterOneTap = firstHint.rotationsNeeded - 1
                        assertTrue(vm.rotateTile(firstHint.primaryCell))
                        val afterTap = vm.uiState.value.hint
                        assertNotNull(afterTap)
                        assertEquals(firstHint.primaryCell, afterTap!!.primaryCell)
                        assertEquals(expectedAfterOneTap, afterTap.rotationsNeeded)
                        repeat(expectedAfterOneTap) {
                            vm.rotateTile(firstHint.primaryCell)
                        }
                    } else {
                        assertTrue(vm.rotateTile(firstHint.primaryCell))
                    }
                }

                // Partial recharge still blocks hint
                vm.tickHintCooldownForTest(5_000L)
                assertTrue(vm.uiState.value.hintCooldownRemainingMs > 0L)
                assertFalse(vm.showHint())

                // Complete recharge allows requesting next hint
                vm.tickHintCooldownForTest(GameViewModel.HINT_COOLDOWN_MS)
                assertEquals(0L, vm.uiState.value.hintCooldownRemainingMs)
                if (vm.uiState.value.phase != PlayPhase.WON && vm.uiState.value.hint == null) {
                    assertTrue(vm.showHint())
                    assertEquals(GameViewModel.HINT_COOLDOWN_MS, vm.uiState.value.hintCooldownRemainingMs)
                    assertEquals(ProgressRepository.DEFAULT_STARTING_HINTS - 2, repo.state.value.hintCount)
                }

                scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                scope.coroutineContext[kotlinx.coroutines.Job]?.join()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `hint cannot be used at zero balance and can be earned via daily check-in, milestones, and practice basins`() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runBlocking {
                val dsFile = File(tempFolder.root, "plumby_hint_earn_test.preferences_pb")
                val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val ds1 = PreferenceDataStoreFactory.create(scope = scope1) { dsFile }
                val repo1 = ProgressRepository(ds1, scope1)
                val vm = GameViewModel(repo1)

                vm.startLevel(levelNumber = 90, mode = GameMode.BLUEPRINT)

                // Exhaust all 3 starter hints
                repeat(ProgressRepository.DEFAULT_STARTING_HINTS) {
                    vm.uiState.value.hint?.let { currentHint ->
                        if (currentHint.slideTargetCell != -1) {
                            vm.slideTile(currentHint.primaryCell, currentHint.slideTargetCell)
                        } else {
                            repeat(currentHint.rotationsNeeded) {
                                vm.rotateTile(currentHint.primaryCell)
                            }
                        }
                    }
                    vm.tickHintCooldownForTest(GameViewModel.HINT_COOLDOWN_MS)
                    assertTrue(vm.showHint())
                }
                assertEquals(0, repo1.state.value.hintCount)

                // Clear active hint & cooldown; next hint request must fail at 0 hints
                vm.uiState.value.hint?.let { active ->
                    if (active.slideTargetCell != -1) {
                        vm.slideTile(active.primaryCell, active.slideTargetCell)
                    } else {
                        repeat(active.rotationsNeeded) { vm.rotateTile(active.primaryCell) }
                    }
                }
                vm.tickHintCooldownForTest(GameViewModel.HINT_COOLDOWN_MS)
                assertFalse(vm.showHint())
                assertEquals(0, repo1.state.value.hintCount)

                // Daily Valve Check-In awards +2 once per day
                val day = 20_500L
                assertTrue(repo1.claimDailyHintBonus(todayEpochDay = day))
                assertEquals(ProgressRepository.DAILY_HINT_BONUS, repo1.state.value.hintCount)
                assertFalse(repo1.claimDailyHintBonus(todayEpochDay = day))
                assertEquals(ProgressRepository.DAILY_HINT_BONUS, repo1.state.value.hintCount)

                // Next day allows another daily claim
                assertTrue(repo1.claimDailyHintBonus(todayEpochDay = day + 1L))
                assertEquals(ProgressRepository.DAILY_HINT_BONUS * 2, repo1.state.value.hintCount)

                // Campaign Star Milestone: 3 stars = +1 hint
                val milestoneBonus = repo1.recordCompletion(levelNumber = 1, starsEarned = 3, moves = 4, elapsedSeconds = 10)
                assertEquals(1, milestoneBonus)
                assertEquals(1, repo1.state.value.claimedStarMilestones)

                // Practice Random Basin (levelNumber = 0): +1 for <3 stars, +2 for 3 stars
                assertEquals(1, repo1.recordCompletion(levelNumber = 0, starsEarned = 2, moves = 12, elapsedSeconds = 25))
                assertEquals(2, repo1.recordCompletion(levelNumber = 0, starsEarned = 3, moves = 6, elapsedSeconds = 15))

                val expectedFinalHints = (ProgressRepository.DAILY_HINT_BONUS * 2) + 1 + 1 + 2
                assertEquals(expectedFinalHints, repo1.state.value.hintCount)

                delay(250)
                scope1.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                scope1.coroutineContext[kotlinx.coroutines.Job]?.join()

                // Verify persistence across DataStore reload
                val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val ds2 = PreferenceDataStoreFactory.create(scope = scope2) { dsFile }
                val repo2 = ProgressRepository(ds2, scope2)
                var loaded = repo2.state.value
                for (attempt in 0 until 40) {
                    if (loaded.isLoaded) break
                    delay(25)
                    loaded = repo2.state.value
                }
                assertTrue(loaded.isLoaded)
                assertEquals(expectedFinalHints, loaded.hintCount)
                assertEquals(1, loaded.claimedStarMilestones)
                assertEquals(day + 1L, loaded.lastDailyHintDay)

                scope2.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                scope2.coroutineContext[kotlinx.coroutines.Job]?.join()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `live flow synchronizer advances smoothly at constant speed and triggers immediate spill failure`() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runBlocking {
                val dsFile = File(tempFolder.root, "plumby_flow_sync_test.preferences_pb")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val ds = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
                val repo = ProgressRepository(ds, scope)
                val vm = GameViewModel(repo)

                vm.startLevel(levelNumber = 1, mode = GameMode.LIVE_FLOW)
                assertEquals(PlayPhase.PREP_COUNTDOWN, vm.uiState.value.phase)
                vm.openValveNow()

                val started = vm.uiState.value
                assertEquals(PlayPhase.ACTIVE_FLOW, started.phase)
                assertEquals(0f, started.flowDistance, 0.001f)
                assertTrue(started.flowSpeedTilesPerSec > 0f)
                val expectedSpeed = 1000f / started.tier.pulseIntervalMs.toFloat()
                assertEquals(expectedSpeed, started.flowSpeedTilesPerSec, 0.001f)

                // Find source cell and an adjacent non-source cell along flow or disconnected from it
                val n = started.gridSize
                val total = n * n
                var sourceIdx = -1
                for (i in 0 until total) {
                    if (started.types[i] == PipeBits.TYPE_SOURCE) {
                        sourceIdx = i
                        break
                    }
                }
                assertTrue(sourceIdx != -1)

                // Advance halfway through source tile (0.5 tiles): should advance smoothly without failing yet
                val halfTileMs = (started.tier.pulseIntervalMs / 2L).coerceAtLeast(100L)
                vm.advanceLiveFlowForTest(halfTileMs)
                val midState = vm.uiState.value
                assertEquals(0, midState.flowRadius)
                assertTrue(midState.flowDistance > 0.35f && midState.flowDistance < 0.75f)
                assertEquals(expectedSpeed, midState.flowSpeedTilesPerSec, 0.001f)

                // Keep advancing step-by-step up to 10 tiles on the un-rotated initial board;
                // because initial board is unsolved, water MUST immediately trigger SPILLED and stop flow
                var spilledState = vm.uiState.value
                for (step in 0 until 25) {
                    if (spilledState.phase == PlayPhase.SPILLED) break
                    vm.advanceLiveFlowForTest(started.tier.pulseIntervalMs / 2L)
                    spilledState = vm.uiState.value
                }

                assertEquals(PlayPhase.SPILLED, spilledState.phase)
                assertEquals(0f, spilledState.flowSpeedTilesPerSec, 0.0001f)
                assertTrue(spilledState.flowSummary.spillCellIndex != -1)

                // Further ticks after SPILLED must not advance flowDistance or change phase
                val frozenDist = spilledState.flowDistance
                vm.advanceLiveFlowForTest(2000L)
                assertEquals(PlayPhase.SPILLED, vm.uiState.value.phase)
                assertEquals(0f, vm.uiState.value.flowSpeedTilesPerSec, 0.0001f)
                assertEquals(frozenDist, vm.uiState.value.flowDistance, 0.0001f)

                scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                scope.coroutineContext[kotlinx.coroutines.Job]?.join()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `rotating an unlocked pipe off a pressurized parent in live flow triggers immediate spill`() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runBlocking {
                val dsFile = File(tempFolder.root, "plumby_rotate_spill_test.preferences_pb")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val ds = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
                val repo = ProgressRepository(ds, scope)
                val vm = GameViewModel(repo)

                // Search a campaign level whose source has a rotatable neighbor we can disconnect at flowRadius = 1
                var tested = false
                for (lvl in 1..15) {
                    vm.startLevel(levelNumber = lvl, mode = GameMode.LIVE_FLOW)
                    vm.openValveNow()
                    val st = vm.uiState.value
                    val n = st.gridSize
                    val src = st.types.indexOfFirst { it == PipeBits.TYPE_SOURCE }
                    val srcMask = st.masks[src].toInt() and 0xF
                    val sr = src / n
                    val sc = src % n
                    val dirs = intArrayOf(PipeBits.NORTH, PipeBits.EAST, PipeBits.SOUTH, PipeBits.WEST)
                    var nbCell = -1
                    var dirFromSrc = 0
                    for (dir in dirs) {
                        if ((srcMask and dir) == 0) continue
                        val nb = when (dir) {
                            PipeBits.NORTH -> if (sr > 0) src - n else -1
                            PipeBits.EAST -> if (sc < n - 1) src + 1 else -1
                            PipeBits.SOUTH -> if (sr < n - 1) src + n else -1
                            else -> if (sc > 0) src - 1 else -1
                        }
                        if (nb != -1 && (st.flags[nb].toInt() and PipeBits.FLAG_ROTATABLE.toInt()) != 0) {
                            nbCell = nb
                            dirFromSrc = dir
                            break
                        }
                    }
                    if (nbCell == -1) continue

                    val neededInPort = PipeBits.opposite(dirFromSrc)
                    // Connect nbCell to source before advancing water to radius 1
                    var guard = 0
                    while ((vm.uiState.value.masks[nbCell].toInt() and neededInPort) == 0 && guard < 4) {
                        vm.rotateTile(nbCell)
                        guard++
                    }
                    if ((vm.uiState.value.masks[nbCell].toInt() and neededInPort) == 0) continue

                    // Advance flow so flowRadius == 1 (source is pressurized at d=0, nbCell is frontier at d=1)
                    vm.advanceLiveFlowForTest(st.tier.pulseIntervalMs + 50L)
                    if (vm.uiState.value.phase != PlayPhase.ACTIVE_FLOW || vm.uiState.value.flowRadius != 1) continue

                    // Rotate nbCell away so source port (d=0 < flowRadius=1) becomes unsealed -> must spill immediately!
                    var rotCount = 0
                    while ((vm.uiState.value.masks[nbCell].toInt() and neededInPort) != 0 &&
                        vm.uiState.value.phase == PlayPhase.ACTIVE_FLOW &&
                        rotCount < 4
                    ) {
                        vm.rotateTile(nbCell)
                        rotCount++
                    }

                    if ((vm.uiState.value.masks[nbCell].toInt() and neededInPort) == 0) {
                        assertEquals(PlayPhase.SPILLED, vm.uiState.value.phase)
                        assertEquals(0f, vm.uiState.value.flowSpeedTilesPerSec, 0.0001f)
                        tested = true
                        break
                    }
                }
                assertTrue("Expected at least one level with rotatable neighbor adjacent to source", tested)

                scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                scope.coroutineContext[kotlinx.coroutines.Job]?.join()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}

