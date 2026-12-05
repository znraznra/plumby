package com.example.ui.game

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ProgressRepository
import com.example.data.SavedLevelSession
import com.example.engine.FlowSolver
import com.example.engine.GameMode
import com.example.engine.LevelBlueprint
import com.example.engine.LevelGenerator
import com.example.engine.PipeBits
import com.example.engine.Tier
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PlayPhase {
    PREP_COUNTDOWN,
    ACTIVE_FLOW,
    WON,
    SPILLED
}

data class HintSuggestion(
    val primaryCell: Int,
    val slideTargetCell: Int = -1,
    val targetMask: Int = 0,
    val rotationsNeeded: Int = 0
)

data class GameUiState(
    val levelNumber: Int = 1,
    val tier: Tier = Tier.APPRENTICE,
    val gridSize: Int = 5,
    val seed: Long = 0L,
    val isCustomSeed: Boolean = false,
    val mode: GameMode = GameMode.LIVE_FLOW,
    val parMoves: Int = 6,
    val moves: Int = 0,
    val canUndo: Boolean = false,
    val elapsedSeconds: Int = 0,
    val prepRemainingMs: Long = 0L,
    val flowRadius: Int = 0,
    val flowDistance: Float = 0f,
    val flowAnchorNanos: Long = 0L,
    val flowSpeedTilesPerSec: Float = 0f,
    val isSurgeActive: Boolean = false,
    val phase: PlayPhase = PlayPhase.ACTIVE_FLOW,
    val types: ByteArray = ByteArray(0),
    val masks: ByteArray = ByteArray(0),
    val flags: ByteArray = ByteArray(0),
    val wetDepth: IntArray = IntArray(0),
    val leakMask: IntArray = IntArray(0),
    val flowSummary: FlowSolver.FlowSummary = FlowSolver.FlowSummary(
        wetCount = 0,
        totalCisterns = 1,
        wetCisterns = 0,
        totalGates = 0,
        pressurizedGates = 0,
        gatesUnlocked = true,
        leakCount = 0,
        frontierWarningCount = 0,
        spillCellIndex = -1,
        maxWetDepth = 0,
        isWon = false
    ),
    val starsEarned: Int = 0,
    val hintsEarnedOnWin: Int = 0,
    val isPaused: Boolean = false,
    val hint: HintSuggestion? = null,
    val hintCooldownRemainingMs: Long = 0L,
    val hintCooldownTotalMs: Long = GameViewModel.HINT_COOLDOWN_MS,
    val boardRevision: Long = 0L
)

class GameViewModel(
    private val repository: ProgressRepository
) : ViewModel() {

    private val solver = FlowSolver()
    private var blueprint: LevelBlueprint? = null

    private var workingTypes = ByteArray(64)
    private var workingMasks = ByteArray(64)
    private var workingFlags = ByteArray(64)

    // Packed move stack for zero-allocation Undo:
    // Rotate: kind=0 | (cell shl 8)
    // Slide:  kind=1 | (from shl 8) | (to shl 16)
    private val undoStack = IntArray(256)
    private var undoSize = 0

    private var tickerJob: Job? = null
    private var activeFlowDistance: Float = 0f
    private var lastFlowSyncNanos: Long = 0L

    private val _uiState = MutableStateFlow(GameUiState())
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    fun startLevel(levelNumber: Int, mode: GameMode, customSeed: Long? = null) {
        tickerJob?.cancel()
        val bp = LevelGenerator.generateLevel(levelNumber, overrideSeed = customSeed)
        blueprint = bp
        val total = bp.gridSize * bp.gridSize
        System.arraycopy(bp.initialTypes, 0, workingTypes, 0, total)
        System.arraycopy(bp.initialMasks, 0, workingMasks, 0, total)
        System.arraycopy(bp.initialFlags, 0, workingFlags, 0, total)
        undoSize = 0

        val isLive = mode == GameMode.LIVE_FLOW
        val initialRadius = if (isLive) 0 else Int.MAX_VALUE
        val summary = solver.evaluate(bp.gridSize, workingTypes, workingMasks, initialRadius)
        val nowNanos = System.nanoTime()
        activeFlowDistance = 0f
        lastFlowSyncNanos = nowNanos

        _uiState.value = GameUiState(
            levelNumber = bp.levelNumber,
            tier = bp.tier,
            gridSize = bp.gridSize,
            seed = bp.seed,
            isCustomSeed = bp.isCustomSeed,
            mode = mode,
            parMoves = bp.parMoves,
            moves = 0,
            canUndo = false,
            elapsedSeconds = 0,
            prepRemainingMs = if (isLive) PREP_GRACE_MS else 0L,
            flowRadius = initialRadius,
            flowDistance = 0f,
            flowAnchorNanos = nowNanos,
            flowSpeedTilesPerSec = 0f,
            isSurgeActive = false,
            phase = if (isLive) PlayPhase.PREP_COUNTDOWN else PlayPhase.ACTIVE_FLOW,
            types = workingTypes.copyOf(total),
            masks = workingMasks.copyOf(total),
            flags = workingFlags.copyOf(total),
            wetDepth = solver.depth.copyOf(total),
            leakMask = solver.leakMask.copyOf(total),
            flowSummary = summary,
            starsEarned = 0,
            hintsEarnedOnWin = 0,
            isPaused = false,
            hint = null,
            hintCooldownRemainingMs = 0L,
            hintCooldownTotalMs = HINT_COOLDOWN_MS,
            boardRevision = 1L
        )

        persistCurrentSession(resumeOnLaunch = true)
        startLoop(mode, initialElapsedSeconds = 0)
    }

    fun resumeSavedSession(session: SavedLevelSession) {
        tickerJob?.cancel()
        val bp = LevelGenerator.generateLevel(
            levelNumber = session.levelNumber,
            overrideSeed = if (session.isCustomSeed) session.seed else null
        )
        blueprint = bp
        val total = bp.gridSize * bp.gridSize
        if (session.types.size != total || session.masks.size != total || session.flags.size != total) {
            startLevel(session.levelNumber, session.mode, if (session.isCustomSeed) session.seed else null)
            return
        }

        System.arraycopy(session.types, 0, workingTypes, 0, total)
        System.arraycopy(session.masks, 0, workingMasks, 0, total)
        System.arraycopy(session.flags, 0, workingFlags, 0, total)

        val undoCount = session.undoStack.size.coerceAtMost(undoStack.size)
        System.arraycopy(session.undoStack, 0, undoStack, 0, undoCount)
        undoSize = undoCount

        val radius = if (session.mode == GameMode.BLUEPRINT) Int.MAX_VALUE else session.flowRadius
        val summary = solver.evaluate(bp.gridSize, workingTypes, workingMasks, radius)
        val spilled = session.mode == GameMode.LIVE_FLOW &&
            session.phase == PlayPhase.ACTIVE_FLOW &&
            summary.spillCellIndex != -1
        val effectivePhase = if (spilled) PlayPhase.SPILLED else session.phase
        val nowNanos = System.nanoTime()
        activeFlowDistance = if (session.mode == GameMode.LIVE_FLOW) session.flowRadius.toFloat() else 0f
        lastFlowSyncNanos = nowNanos
        val speed = flowSpeedFor(session.mode, effectivePhase, bp.tier, isSurge = false)

        _uiState.value = GameUiState(
            levelNumber = bp.levelNumber,
            tier = bp.tier,
            gridSize = bp.gridSize,
            seed = bp.seed,
            isCustomSeed = bp.isCustomSeed,
            mode = session.mode,
            parMoves = bp.parMoves,
            moves = session.moves,
            canUndo = undoSize > 0,
            elapsedSeconds = session.elapsedSeconds,
            prepRemainingMs = session.prepRemainingMs,
            flowRadius = radius,
            flowDistance = activeFlowDistance,
            flowAnchorNanos = nowNanos,
            flowSpeedTilesPerSec = speed,
            isSurgeActive = false,
            phase = effectivePhase,
            types = workingTypes.copyOf(total),
            masks = workingMasks.copyOf(total),
            flags = workingFlags.copyOf(total),
            wetDepth = solver.depth.copyOf(total),
            leakMask = solver.leakMask.copyOf(total),
            flowSummary = summary,
            starsEarned = 0,
            hintsEarnedOnWin = 0,
            isPaused = false,
            hint = null,
            hintCooldownRemainingMs = session.hintCooldownRemainingMs.coerceIn(0L, HINT_COOLDOWN_MS),
            hintCooldownTotalMs = HINT_COOLDOWN_MS,
            boardRevision = 1L
        )

        if (!spilled) {
            persistCurrentSession(resumeOnLaunch = true)
            startLoop(session.mode, initialElapsedSeconds = session.elapsedSeconds)
        } else {
            repository.clearActiveSession()
        }
    }

    fun pauseToMenu() {
        tickerJob?.cancel()
        val cur = _uiState.value
        if (cur.phase == PlayPhase.WON || cur.phase == PlayPhase.SPILLED) {
            repository.clearActiveSession()
        } else {
            persistCurrentSession(resumeOnLaunch = false)
        }
    }

    fun restartStage() {
        val current = _uiState.value
        val customSeed = if (current.isCustomSeed) current.seed else null
        startLevel(current.levelNumber, current.mode, customSeed)
    }

    fun switchMode(newMode: GameMode) {
        val current = _uiState.value
        if (current.mode == newMode) return
        val customSeed = if (current.isCustomSeed) current.seed else null
        startLevel(current.levelNumber, newMode, customSeed)
    }

    fun openValveNow() {
        val cur = _uiState.value
        if (cur.mode != GameMode.LIVE_FLOW || cur.phase != PlayPhase.PREP_COUNTDOWN) return
        val nowNanos = System.nanoTime()
        activeFlowDistance = 0f
        lastFlowSyncNanos = nowNanos
        val speed = flowSpeedFor(cur.mode, PlayPhase.ACTIVE_FLOW, cur.tier, cur.isSurgeActive)
        _uiState.update {
            it.copy(
                prepRemainingMs = 0L,
                phase = PlayPhase.ACTIVE_FLOW,
                flowDistance = 0f,
                flowAnchorNanos = nowNanos,
                flowSpeedTilesPerSec = speed
            )
        }
        persistCurrentSession(resumeOnLaunch = true)
    }

    fun setSurge(active: Boolean) {
        val cur = _uiState.value
        if (cur.mode != GameMode.LIVE_FLOW) return
        val nowNanos = System.nanoTime()
        if (cur.phase == PlayPhase.ACTIVE_FLOW) {
            val dtSec = ((nowNanos - lastFlowSyncNanos) / 1_000_000_000f).coerceIn(0f, 0.25f)
            activeFlowDistance += dtSec * flowSpeedFor(cur.mode, cur.phase, cur.tier, cur.isSurgeActive)
            lastFlowSyncNanos = nowNanos
        }
        val nextSpeed = flowSpeedFor(cur.mode, cur.phase, cur.tier, active)
        _uiState.update {
            it.copy(
                isSurgeActive = active,
                flowDistance = activeFlowDistance,
                flowAnchorNanos = nowNanos,
                flowSpeedTilesPerSec = nextSpeed
            )
        }
    }

    fun setPausedForDialog(paused: Boolean) {
        val cur = _uiState.value
        if (cur.isPaused == paused) return
        val nowNanos = System.nanoTime()
        lastFlowSyncNanos = nowNanos
        val nextSpeed = if (paused) 0f else flowSpeedFor(cur.mode, cur.phase, cur.tier, cur.isSurgeActive)
        _uiState.update {
            it.copy(
                isPaused = paused,
                flowDistance = activeFlowDistance,
                flowAnchorNanos = nowNanos,
                flowSpeedTilesPerSec = nextSpeed
            )
        }
    }

    fun rotateTile(cellIndex: Int): Boolean {
        val cur = _uiState.value
        if (cur.phase == PlayPhase.WON || cur.phase == PlayPhase.SPILLED) return false
        val total = cur.gridSize * cur.gridSize
        if (cellIndex !in 0 until total) return false

        val flag = workingFlags[cellIndex].toInt()
        if ((flag and PipeBits.FLAG_ROTATABLE.toInt()) == 0) return false
        if ((flag and PipeBits.FLAG_LOCKED_BRASS.toInt()) != 0) return false

        if (cur.mode == GameMode.LIVE_FLOW &&
            cur.phase == PlayPhase.ACTIVE_FLOW &&
            cur.wetDepth.getOrElse(cellIndex) { -1 } in 0 until cur.flowRadius
        ) {
            return false
        }

        workingMasks[cellIndex] = PipeBits.rotateCW(workingMasks[cellIndex].toInt()).toByte()
        if (undoSize < undoStack.size) {
            undoStack[undoSize++] = (cellIndex shl 8)
        }
        recomputeFlow(incrementMove = true, actedCell = cellIndex, wasSlide = false)
        return true
    }

    fun slideTile(fromIndex: Int, toIndex: Int): Boolean {
        val cur = _uiState.value
        if (cur.phase == PlayPhase.WON || cur.phase == PlayPhase.SPILLED) return false
        val n = cur.gridSize
        val total = n * n
        if (fromIndex !in 0 until total || toIndex !in 0 until total) return false

        val flag = workingFlags[fromIndex].toInt()
        if ((flag and PipeBits.FLAG_SLIDABLE.toInt()) == 0) return false
        if (workingTypes[toIndex] != PipeBits.TYPE_EMPTY) return false

        val fr = fromIndex / n
        val fc = fromIndex % n
        val tr = toIndex / n
        val tc = toIndex % n
        if (kotlin.math.abs(fr - tr) + kotlin.math.abs(fc - tc) != 1) return false

        if (cur.mode == GameMode.LIVE_FLOW &&
            cur.phase == PlayPhase.ACTIVE_FLOW &&
            cur.wetDepth.getOrElse(fromIndex) { -1 } in 0 until cur.flowRadius
        ) {
            return false
        }

        workingTypes[toIndex] = workingTypes[fromIndex]
        workingMasks[toIndex] = workingMasks[fromIndex]
        workingFlags[toIndex] = workingFlags[fromIndex]

        workingTypes[fromIndex] = PipeBits.TYPE_EMPTY
        workingMasks[fromIndex] = 0
        workingFlags[fromIndex] = PipeBits.FLAG_NONE

        if (undoSize < undoStack.size) {
            undoStack[undoSize++] = 1 or (fromIndex shl 8) or (toIndex shl 16)
        }
        recomputeFlow(incrementMove = true, actedCell = toIndex, wasSlide = true)
        return true
    }

    fun undoLastMove(): Boolean {
        val cur = _uiState.value
        if (cur.phase == PlayPhase.WON || cur.phase == PlayPhase.SPILLED) return false
        if (undoSize <= 0) return false

        val packed = undoStack[--undoSize]
        val kind = packed and 0xFF
        if (kind == 0) {
            val cell = (packed ushr 8) and 0xFF
            workingMasks[cell] = PipeBits.rotateCCW(workingMasks[cell].toInt()).toByte()
        } else {
            val from = (packed ushr 8) and 0xFF
            val to = (packed ushr 16) and 0xFF
            workingTypes[from] = workingTypes[to]
            workingMasks[from] = workingMasks[to]
            workingFlags[from] = workingFlags[to]
            workingTypes[to] = PipeBits.TYPE_EMPTY
            workingMasks[to] = 0
            workingFlags[to] = PipeBits.FLAG_NONE
        }
        recomputeFlow(incrementMove = false, decrementMove = true)
        return true
    }

    fun showHint(): Boolean {
        val bp = blueprint ?: return false
        val cur = _uiState.value
        if (cur.phase == PlayPhase.WON || cur.phase == PlayPhase.SPILLED) return false
        if (cur.hint != null) return false
        if (cur.hintCooldownRemainingMs > 0L) return false
        if (repository.state.value.hintCount <= 0) return false

        val suggestion = computeOptimalHint(bp, cur) ?: return false
        if (!repository.consumeHint()) return false
        _uiState.update {
            it.copy(
                hint = suggestion,
                hintCooldownRemainingMs = HINT_COOLDOWN_MS,
                hintCooldownTotalMs = HINT_COOLDOWN_MS
            )
        }
        persistCurrentSession(resumeOnLaunch = true)
        return true
    }

    internal fun computeOptimalHint(bp: LevelBlueprint, cur: GameUiState): HintSuggestion? {
        val n = bp.gridSize
        val total = n * n

        // 1. Check displaced slidable track tiles first
        for (orig in 0 until total) {
            if (bp.solvedTypes[orig] != PipeBits.TYPE_EMPTY &&
                bp.solvedTypes[orig] != PipeBits.TYPE_OBSTACLE &&
                workingTypes[orig] == PipeBits.TYPE_EMPTY
            ) {
                val r = orig / n
                val c = orig % n
                val adj = intArrayOf(
                    if (r > 0) orig - n else -1,
                    if (c < n - 1) orig + 1 else -1,
                    if (r < n - 1) orig + n else -1,
                    if (c > 0) orig - 1 else -1
                )
                for (nb in adj) {
                    if (nb != -1 &&
                        (workingFlags[nb].toInt() and PipeBits.FLAG_SLIDABLE.toInt()) != 0 &&
                        workingTypes[nb] == bp.solvedTypes[orig]
                    ) {
                        val isPressureLocked = cur.mode == GameMode.LIVE_FLOW &&
                            cur.phase == PlayPhase.ACTIVE_FLOW &&
                            cur.wetDepth.getOrElse(nb) { -1 } in 0 until cur.flowRadius
                        if (!isPressureLocked) {
                            val targetMask = bp.solvedMasks[orig].toInt() and 0xF
                            val rots = PipeBits.rotationDistanceCW(workingMasks[nb].toInt(), targetMask)
                            return HintSuggestion(
                                primaryCell = nb,
                                slideTargetCell = orig,
                                targetMask = targetMask,
                                rotationsNeeded = rots
                            )
                        }
                    }
                }
            }
        }

        // 2. Score rotatable tiles to recommend the next optimal rotation along the water frontier
        var sourceR = 0
        var sourceC = 0
        for (i in 0 until total) {
            if (workingTypes[i] == PipeBits.TYPE_SOURCE) {
                sourceR = i / n
                sourceC = i % n
                break
            }
        }

        var bestCell = -1
        var bestScore = Int.MAX_VALUE
        var bestTargetMask = 0
        var bestRotations = 0

        for (i in 0 until total) {
            if ((workingFlags[i].toInt() and PipeBits.FLAG_ROTATABLE.toInt()) == 0) continue
            if (workingTypes[i] != bp.solvedTypes[i]) continue

            val targetMask = bp.solvedMasks[i].toInt() and 0xF
            val rots = PipeBits.rotationDistanceCW(workingMasks[i].toInt(), targetMask)
            if (rots <= 0) continue

            val isPressureLocked = cur.mode == GameMode.LIVE_FLOW &&
                cur.phase == PlayPhase.ACTIVE_FLOW &&
                cur.wetDepth.getOrElse(i) { -1 } in 0 until cur.flowRadius
            if (isPressureLocked) continue

            val depth = cur.wetDepth.getOrElse(i) { -1 }
            val leaks = cur.leakMask.getOrElse(i) { 0 }
            val r = i / n
            val c = i % n
            val distToSource = kotlin.math.abs(r - sourceR) + kotlin.math.abs(c - sourceC)

            // Check if adjacent to any currently wet cell (especially one leaking into this cell)
            var adjMinWetDepth = Int.MAX_VALUE
            var adjToWetLeak = false
            val neighbors = intArrayOf(
                if (r > 0) i - n else -1,
                if (c < n - 1) i + 1 else -1,
                if (r < n - 1) i + n else -1,
                if (c > 0) i - 1 else -1
            )
            val dirsFromNeighbor = intArrayOf(PipeBits.SOUTH, PipeBits.WEST, PipeBits.NORTH, PipeBits.EAST)
            for (k in 0 until 4) {
                val nb = neighbors[k]
                if (nb == -1) continue
                val nbDepth = cur.wetDepth.getOrElse(nb) { -1 }
                if (nbDepth >= 0 && nbDepth < adjMinWetDepth) {
                    adjMinWetDepth = nbDepth
                }
                if (nbDepth >= 0 && (cur.leakMask.getOrElse(nb) { 0 } and dirsFromNeighbor[k]) != 0) {
                    adjToWetLeak = true
                }
            }

            // Lower score = higher priority
            val score = when {
                depth >= 0 && leaks != 0 -> depth * 100
                adjToWetLeak -> 10_000 + adjMinWetDepth * 100
                depth >= 0 -> 20_000 + depth * 100
                adjMinWetDepth < Int.MAX_VALUE -> 30_000 + adjMinWetDepth * 100
                else -> 40_000 + distToSource * 100 + rots
            }

            if (score < bestScore) {
                bestScore = score
                bestCell = i
                bestTargetMask = targetMask
                bestRotations = rots
            }
        }

        if (bestCell != -1) {
            return HintSuggestion(
                primaryCell = bestCell,
                slideTargetCell = -1,
                targetMask = bestTargetMask,
                rotationsNeeded = bestRotations
            )
        }

        return null
    }

    private fun recomputeFlow(
        incrementMove: Boolean,
        decrementMove: Boolean = false,
        actedCell: Int = -1,
        wasSlide: Boolean = false
    ) {
        val cur = _uiState.value
        val n = cur.gridSize
        val total = n * n
        val nowNanos = System.nanoTime()

        if (cur.mode == GameMode.LIVE_FLOW && cur.phase == PlayPhase.ACTIVE_FLOW) {
            val dtSec = ((nowNanos - lastFlowSyncNanos) / 1_000_000_000f).coerceIn(0f, 0.25f)
            activeFlowDistance += dtSec * flowSpeedFor(cur.mode, cur.phase, cur.tier, cur.isSurgeActive)
            lastFlowSyncNanos = nowNanos
        } else {
            lastFlowSyncNanos = nowNanos
        }

        val effectiveRadius = if (cur.mode == GameMode.BLUEPRINT) Int.MAX_VALUE else activeFlowDistance.toInt()
        val summary = solver.evaluate(n, workingTypes, workingMasks, effectiveRadius)
        val nextMoves = when {
            incrementMove -> cur.moves + 1
            decrementMove -> (cur.moves - 1).coerceAtLeast(0)
            else -> cur.moves
        }

        val spilledNow = cur.mode == GameMode.LIVE_FLOW &&
            cur.phase == PlayPhase.ACTIVE_FLOW &&
            summary.spillCellIndex != -1
        val wonNow = !spilledNow && summary.isWon
        val stars = if (wonNow) computeStars(nextMoves, cur.parMoves) else 0
        val hintsEarned = if (wonNow) {
            tickerJob?.cancel()
            repository.recordCompletion(cur.levelNumber, stars, nextMoves, cur.elapsedSeconds)
        } else {
            if (spilledNow) {
                tickerJob?.cancel()
                repository.clearActiveSession()
            }
            0
        }

        val nextPhase = when {
            spilledNow -> PlayPhase.SPILLED
            wonNow -> PlayPhase.WON
            else -> cur.phase
        }
        val nextSpeed = flowSpeedFor(cur.mode, nextPhase, cur.tier, cur.isSurgeActive)

        // Preserve remaining rotation steps if player rotated the hinted tile and still needs 1+ more CW taps
        val nextHint: HintSuggestion? = if (!wonNow && !spilledNow && !wasSlide && cur.hint != null && cur.hint.slideTargetCell == -1 && cur.hint.primaryCell == actedCell) {
            val bp = blueprint
            if (bp != null && actedCell in 0 until total && workingTypes[actedCell] == bp.solvedTypes[actedCell]) {
                val targetMask = bp.solvedMasks[actedCell].toInt() and 0xF
                val remRots = PipeBits.rotationDistanceCW(workingMasks[actedCell].toInt(), targetMask)
                if (remRots > 0) cur.hint.copy(targetMask = targetMask, rotationsNeeded = remRots) else null
            } else {
                null
            }
        } else {
            null
        }

        _uiState.update { state ->
            state.copy(
                moves = nextMoves,
                canUndo = undoSize > 0,
                flowRadius = effectiveRadius,
                flowDistance = activeFlowDistance,
                flowAnchorNanos = nowNanos,
                flowSpeedTilesPerSec = nextSpeed,
                types = workingTypes.copyOf(total),
                masks = workingMasks.copyOf(total),
                flags = workingFlags.copyOf(total),
                wetDepth = solver.depth.copyOf(total),
                leakMask = solver.leakMask.copyOf(total),
                flowSummary = summary,
                phase = nextPhase,
                starsEarned = if (wonNow) stars else state.starsEarned,
                hintsEarnedOnWin = if (wonNow) hintsEarned else state.hintsEarnedOnWin,
                hint = nextHint,
                boardRevision = state.boardRevision + 1L
            )
        }

        if (!wonNow && !spilledNow) {
            persistCurrentSession(resumeOnLaunch = true)
        }
    }

    private fun startLoop(mode: GameMode, initialElapsedSeconds: Int) {
        tickerJob = viewModelScope.launch {
            var elapsedMs = initialElapsedSeconds * 1000L
            var cooldownAccumMs = 0L
            var lastTickNanos = System.nanoTime()
            lastFlowSyncNanos = lastTickNanos
            val tickMs = 33L

            while (true) {
                delay(tickMs)
                val cur = _uiState.value
                if (cur.phase == PlayPhase.WON || cur.phase == PlayPhase.SPILLED) break

                val nowNanos = System.nanoTime()
                if (cur.isPaused) {
                    lastTickNanos = nowNanos
                    lastFlowSyncNanos = nowNanos
                    continue
                }
                val realDtMs = ((nowNanos - lastTickNanos) / 1_000_000L).coerceIn(1L, 250L)
                val dtSec = ((nowNanos - lastFlowSyncNanos) / 1_000_000_000f).coerceIn(0f, 0.25f)
                lastTickNanos = nowNanos
                lastFlowSyncNanos = nowNanos

                elapsedMs += realDtMs
                cooldownAccumMs += realDtMs
                val newSeconds = (elapsedMs / 1000L).toInt()
                val cooldownStep = (cooldownAccumMs / 100L) * 100L
                val nextCooldown = if (cooldownStep > 0L) {
                    cooldownAccumMs -= cooldownStep
                    (cur.hintCooldownRemainingMs - cooldownStep).coerceAtLeast(0L)
                } else {
                    cur.hintCooldownRemainingMs
                }

                if (mode == GameMode.BLUEPRINT) {
                    if (newSeconds != cur.elapsedSeconds || nextCooldown != cur.hintCooldownRemainingMs) {
                        _uiState.update {
                            it.copy(
                                elapsedSeconds = newSeconds,
                                hintCooldownRemainingMs = nextCooldown
                            )
                        }
                        if (newSeconds != cur.elapsedSeconds && newSeconds % 3 == 0) {
                            persistCurrentSession(resumeOnLaunch = true)
                        }
                    }
                    continue
                }

                if (cur.phase == PlayPhase.PREP_COUNTDOWN) {
                    val rem = (cur.prepRemainingMs - realDtMs).coerceAtLeast(0L)
                    if (rem == 0L) {
                        activeFlowDistance = 0f
                        val startSpeed = flowSpeedFor(mode, PlayPhase.ACTIVE_FLOW, cur.tier, cur.isSurgeActive)
                        _uiState.update {
                            it.copy(
                                prepRemainingMs = 0L,
                                phase = PlayPhase.ACTIVE_FLOW,
                                elapsedSeconds = newSeconds,
                                hintCooldownRemainingMs = nextCooldown,
                                flowDistance = 0f,
                                flowAnchorNanos = nowNanos,
                                flowSpeedTilesPerSec = startSpeed
                            )
                        }
                        persistCurrentSession(resumeOnLaunch = true)
                    } else {
                        _uiState.update {
                            it.copy(
                                prepRemainingMs = rem,
                                elapsedSeconds = newSeconds,
                                hintCooldownRemainingMs = nextCooldown
                            )
                        }
                    }
                } else if (cur.phase == PlayPhase.ACTIVE_FLOW) {
                    val currentSpeed = flowSpeedFor(mode, cur.phase, cur.tier, cur.isSurgeActive)
                    activeFlowDistance += dtSec * currentSpeed
                    val newRadius = activeFlowDistance.toInt()

                    if (newRadius != cur.flowRadius) {
                        advanceLiveFlowToRadius(
                            newRadius = newRadius,
                            flowDist = activeFlowDistance,
                            nowNanos = nowNanos,
                            speed = currentSpeed,
                            elapsedSeconds = newSeconds,
                            nextCooldownMs = nextCooldown
                        )
                    } else if (newSeconds != cur.elapsedSeconds || nextCooldown != cur.hintCooldownRemainingMs) {
                        _uiState.update {
                            it.copy(
                                elapsedSeconds = newSeconds,
                                hintCooldownRemainingMs = nextCooldown,
                                flowDistance = activeFlowDistance,
                                flowAnchorNanos = nowNanos,
                                flowSpeedTilesPerSec = currentSpeed
                            )
                        }
                    }
                }
            }
        }
    }

    internal fun tickHintCooldownForTest(deltaMs: Long) {
        _uiState.update { cur ->
            cur.copy(hintCooldownRemainingMs = (cur.hintCooldownRemainingMs - deltaMs).coerceAtLeast(0L))
        }
    }

    internal fun advanceLiveFlowForTest(dtMs: Long) {
        val cur = _uiState.value
        if (cur.mode != GameMode.LIVE_FLOW || cur.phase != PlayPhase.ACTIVE_FLOW) return
        val speed = flowSpeedFor(cur.mode, cur.phase, cur.tier, cur.isSurgeActive)
        activeFlowDistance += (dtMs / 1000f) * speed
        val newRadius = activeFlowDistance.toInt()
        val nowNanos = System.nanoTime()
        lastFlowSyncNanos = nowNanos
        if (newRadius != cur.flowRadius) {
            advanceLiveFlowToRadius(
                newRadius = newRadius,
                flowDist = activeFlowDistance,
                nowNanos = nowNanos,
                speed = speed,
                elapsedSeconds = cur.elapsedSeconds + (dtMs / 1000L).toInt(),
                nextCooldownMs = cur.hintCooldownRemainingMs
            )
        } else {
            _uiState.update {
                it.copy(
                    flowDistance = activeFlowDistance,
                    flowAnchorNanos = nowNanos,
                    flowSpeedTilesPerSec = speed
                )
            }
        }
    }

    private fun advanceLiveFlowToRadius(
        newRadius: Int,
        flowDist: Float,
        nowNanos: Long,
        speed: Float,
        elapsedSeconds: Int,
        nextCooldownMs: Long
    ) {
        val cur = _uiState.value
        val n = cur.gridSize
        val total = n * n
        val summary = solver.evaluate(n, workingTypes, workingMasks, newRadius)

        val spilled = summary.spillCellIndex != -1
        val won = !spilled && summary.isWon
        val nextPhase = when {
            spilled -> PlayPhase.SPILLED
            won -> PlayPhase.WON
            else -> PlayPhase.ACTIVE_FLOW
        }
        val nextSpeed = if (spilled || won) 0f else speed

        val stars = if (won) computeStars(cur.moves, cur.parMoves) else 0
        val hintsEarned = if (won) {
            tickerJob?.cancel()
            repository.recordCompletion(cur.levelNumber, stars, cur.moves, elapsedSeconds)
        } else {
            if (spilled) {
                tickerJob?.cancel()
                repository.clearActiveSession()
            }
            0
        }

        _uiState.update { state ->
            state.copy(
                elapsedSeconds = elapsedSeconds,
                flowRadius = newRadius,
                flowDistance = flowDist,
                flowAnchorNanos = nowNanos,
                flowSpeedTilesPerSec = nextSpeed,
                wetDepth = solver.depth.copyOf(total),
                leakMask = solver.leakMask.copyOf(total),
                flowSummary = summary,
                phase = nextPhase,
                starsEarned = if (won) stars else state.starsEarned,
                hintsEarnedOnWin = if (won) hintsEarned else state.hintsEarnedOnWin,
                hintCooldownRemainingMs = nextCooldownMs,
                boardRevision = state.boardRevision + 1L
            )
        }

        if (!won && !spilled) {
            persistCurrentSession(resumeOnLaunch = true)
        }
    }

    private fun flowSpeedFor(mode: GameMode, phase: PlayPhase, tier: Tier, isSurge: Boolean): Float {
        if (mode != GameMode.LIVE_FLOW || phase != PlayPhase.ACTIVE_FLOW) return 0f
        val intervalMs = if (isSurge) 220f else tier.pulseIntervalMs.toFloat()
        return 1000f / intervalMs
    }

    private fun persistCurrentSession(resumeOnLaunch: Boolean) {
        val cur = _uiState.value
        if (cur.phase == PlayPhase.WON || cur.phase == PlayPhase.SPILLED || cur.gridSize <= 0) return
        val total = cur.gridSize * cur.gridSize
        repository.saveActiveSession(
            SavedLevelSession(
                levelNumber = cur.levelNumber,
                seed = cur.seed,
                isCustomSeed = cur.isCustomSeed,
                mode = cur.mode,
                gridSize = cur.gridSize,
                moves = cur.moves,
                elapsedSeconds = cur.elapsedSeconds,
                flowRadius = cur.flowRadius,
                prepRemainingMs = cur.prepRemainingMs,
                phase = cur.phase,
                types = workingTypes.copyOf(total),
                masks = workingMasks.copyOf(total),
                flags = workingFlags.copyOf(total),
                undoStack = undoStack.copyOf(undoSize),
                resumeOnLaunch = resumeOnLaunch,
                hintCooldownRemainingMs = cur.hintCooldownRemainingMs
            )
        )
    }

    private fun computeStars(moves: Int, par: Int): Int {
        return when {
            moves <= par -> 3
            moves <= par + 4 -> 2
            else -> 1
        }
    }

    override fun onCleared() {
        tickerJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val PREP_GRACE_MS = 4000L
        const val HINT_COOLDOWN_MS = 15_000L
    }
}
