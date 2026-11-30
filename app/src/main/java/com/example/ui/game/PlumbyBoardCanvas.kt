package com.example.ui.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.example.engine.GameMode
import com.example.engine.PipeBits
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.BasinCellDark
import com.example.ui.theme.BasinDeepSlate
import com.example.ui.theme.BasinGrooveDark
import com.example.ui.theme.BlueprintBasin
import com.example.ui.theme.BlueprintCell
import com.example.ui.theme.BlueprintGroove
import com.example.ui.theme.BrassDark
import com.example.ui.theme.BrassGold
import com.example.ui.theme.BrassLight
import com.example.ui.theme.CeramicPipeLight
import com.example.ui.theme.CeramicPipeShadow
import com.example.ui.theme.CopperFlange
import com.example.ui.theme.HydroDeep
import com.example.ui.theme.HydroGlow
import com.example.ui.theme.HydroHighlight
import com.example.ui.theme.HydroTurquoise
import com.example.ui.theme.LeakAmber
import com.example.ui.theme.LeakCoral
import com.example.ui.theme.ObstacleStone
import com.example.ui.theme.ObstacleStoneLight
import com.example.ui.theme.SealedEmerald
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private class CachedFlowPaths(
    val bfsParent: IntArray,
    val bfsInDir: IntArray,
    val wetBranchParents: IntArray,
    val wetBranchChildren: IntArray,
    val wetBranchStarts: List<Offset>,
    val wetBranchEnds: List<Offset>,
    val cisternRoutePaths: List<Path>,
    val cisternCenters: List<Offset>,
    val cisternCellIndices: IntArray
)

@Composable
fun PlumbyBoardCanvas(
    uiState: GameUiState,
    themeMode: AppThemeMode,
    onRotateTile: (Int) -> Unit,
    onSlideTile: (Int, Int) -> Unit,
    onTileGrabbed: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isDark = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    val infiniteTransition = rememberInfiniteTransition(label = "hydro_flow_anim")
    val flowPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "flow_phase"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    // Freeze flow animation phase immediately on spill
    var frozenFlowPhase by remember { mutableFloatStateOf(0f) }
    if (uiState.phase != PlayPhase.SPILLED) {
        frozenFlowPhase = flowPhase
    }
    val activeFlowPhase = if (uiState.phase == PlayPhase.SPILLED) frozenFlowPhase else flowPhase

    // Pre-allocated zero-allocation state arrays for fluid wave + smooth tile rotation/slide transforms
    val visualFill = remember { FloatArray(64) }
    val tileAngleOffset = remember { FloatArray(64) }
    val tileSlideX = remember { FloatArray(64) }
    val tileSlideY = remember { FloatArray(64) }
    val prevTypes = remember { ByteArray(64) }
    val prevMasks = remember { ByteArray(64) }
    var prevMoves by remember { mutableIntStateOf(0) }
    var liveWave by remember { mutableFloatStateOf(0f) }
    var blueprintWave by remember { mutableFloatStateOf(0f) }
    var winCascadeWave by remember { mutableFloatStateOf(0f) }
    var lastInitKey by remember { mutableStateOf("") }
    var lastBoardRev by remember { mutableLongStateOf(-1L) }
    var flowAnimTick by remember { mutableLongStateOf(0L) }

    // Path-tracing surge progress (0f -> 1f) once trailing water reaches cistern(s)
    val traceProgress = remember { Animatable(0f) }
    val hasConnectedCistern = uiState.flowSummary.wetCisterns > 0
    val isSealedRoute = uiState.phase == PlayPhase.WON ||
        (hasConnectedCistern && uiState.flowSummary.leakCount == 0 && uiState.flowSummary.gatesUnlocked)

    // Pre-allocated PathMeasure & segment Path to avoid per-frame allocations on 512MB RAM devices
    val pathMeasure = remember { PathMeasure() }
    val reusableSegmentPath = remember { Path() }
    val hintTextMeasurer = rememberTextMeasurer()

    var draggedCell by remember(uiState.boardRevision) { mutableStateOf(-1) }
    var dragOffset by remember(uiState.boardRevision) { mutableStateOf(Offset.Zero) }
    var lastDragCellSnapshot by remember { mutableIntStateOf(-1) }
    var lastDragOffsetSnapshot by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = 540.dp)
            .aspectRatio(1f),
        contentAlignment = Alignment.Center
    ) {
        val boardDim = min(maxWidth, maxHeight)
        val n = uiState.gridSize.coerceAtLeast(1)
        val boardPx = with(LocalDensity.current) { boardDim.toPx() }
        val padPx = boardPx * 0.028f
        val cellPx = if (boardPx > 0f) (boardPx - padPx * 2f) / n else 0f

        val cachedFlowPaths = remember(uiState.boardRevision, n, boardPx) {
            if (uiState.types.isEmpty() || boardPx <= 0f) {
                CachedFlowPaths(
                    bfsParent = IntArray(0),
                    bfsInDir = IntArray(0),
                    wetBranchParents = IntArray(0),
                    wetBranchChildren = IntArray(0),
                    wetBranchStarts = emptyList(),
                    wetBranchEnds = emptyList(),
                    cisternRoutePaths = emptyList(),
                    cisternCenters = emptyList(),
                    cisternCellIndices = IntArray(0)
                )
            } else {
                buildCachedFlowPaths(
                    gridSize = n,
                    types = uiState.types,
                    masks = uiState.masks,
                    wetDepth = uiState.wetDepth,
                    pad = padPx,
                    cellSize = cellPx
                )
            }
        }

        // Seed/sync visualFill & detect rotation/slide diffs on board changes
        val initKey = "${uiState.levelNumber}_${uiState.seed}_${uiState.mode}"
        val isRestarted = uiState.boardRevision < lastBoardRev ||
            (uiState.boardRevision == 1L && lastBoardRev > 1L && uiState.moves == 0)
        val totalCells = (n * n).coerceAtMost(64)

        if (initKey != lastInitKey || isRestarted) {
            lastInitKey = initKey
            val isResumedMidGame = uiState.moves > 0 ||
                uiState.elapsedSeconds > 0 ||
                (uiState.mode == GameMode.LIVE_FLOW && uiState.flowRadius > 1)
            var maxSeededDepth = 0
            for (i in 0 until totalCells) {
                val d = uiState.wetDepth.getOrElse(i) { -1 }
                val filled = isResumedMidGame && d >= 0 &&
                    (uiState.mode == GameMode.BLUEPRINT || d < uiState.flowRadius)
                visualFill[i] = if (filled) {
                    if (d + 1 > maxSeededDepth) maxSeededDepth = d + 1
                    1f
                } else {
                    0f
                }
                tileAngleOffset[i] = 0f
                tileSlideX[i] = 0f
                tileSlideY[i] = 0f
                prevTypes[i] = uiState.types.getOrElse(i) { PipeBits.TYPE_EMPTY }
                prevMasks[i] = uiState.masks.getOrElse(i) { 0 }
            }
            liveWave = uiState.flowDistance
            blueprintWave = if (uiState.mode == GameMode.BLUEPRINT) maxSeededDepth.toFloat() else 0f
            winCascadeWave = uiState.flowDistance
            prevMoves = uiState.moves
            lastDragCellSnapshot = -1
            lastDragOffsetSnapshot = Offset.Zero
        } else if (uiState.boardRevision != lastBoardRev && totalCells > 0 && uiState.types.size >= totalCells) {
            // 1. Detect tile slide or undo-slide (one cell emptied while another filled)
            var emptiedIdx = -1
            var filledIdx = -1
            for (i in 0 until totalCells) {
                val curT = uiState.types[i]
                val preT = prevTypes[i]
                if (preT != PipeBits.TYPE_EMPTY && curT == PipeBits.TYPE_EMPTY) {
                    emptiedIdx = i
                } else if (preT == PipeBits.TYPE_EMPTY && curT != PipeBits.TYPE_EMPTY) {
                    filledIdx = i
                }
            }
            if (emptiedIdx != -1 && filledIdx != -1 && cellPx > 0f) {
                val dc = (filledIdx % n) - (emptiedIdx % n)
                val dr = (filledIdx / n) - (emptiedIdx / n)
                val dragAdj = if (lastDragCellSnapshot == emptiedIdx) lastDragOffsetSnapshot else Offset.Zero
                tileSlideX[filledIdx] += (-dc * cellPx + dragAdj.x)
                tileSlideY[filledIdx] += (-dr * cellPx + dragAdj.y)
            } else {
                // 2. Detect tile rotation or undo-rotation
                val isUndo = uiState.moves < prevMoves
                for (i in 0 until totalCells) {
                    val curT = uiState.types[i]
                    val curM = uiState.masks.getOrElse(i) { 0 }
                    if (curT == prevTypes[i] && curT != PipeBits.TYPE_EMPTY && curM != prevMasks[i]) {
                        val flag = uiState.flags.getOrElse(i) { 0 }.toInt()
                        if ((flag and PipeBits.FLAG_ROTATABLE.toInt()) != 0) {
                            tileAngleOffset[i] += if (isUndo) 90f else -90f
                        }
                    }
                }
            }
            lastDragCellSnapshot = -1
            lastDragOffsetSnapshot = Offset.Zero

            // 3. Immediately clear newly disconnected cells & align blueprintWave with newly connected branch
            var minNewWave = Float.MAX_VALUE
            for (i in 0 until totalCells) {
                val d = uiState.wetDepth.getOrElse(i) { -1 }
                if (d < 0) {
                    visualFill[i] = 0f
                } else if (uiState.mode == GameMode.BLUEPRINT && visualFill[i] < 1f) {
                    val w = d + visualFill[i]
                    if (w < minNewWave) minNewWave = w
                }
            }
            if (uiState.mode == GameMode.BLUEPRINT && minNewWave < Float.MAX_VALUE) {
                blueprintWave = minNewWave
            }
            if (uiState.mode == GameMode.LIVE_FLOW && uiState.phase != PlayPhase.WON) {
                winCascadeWave = uiState.flowDistance
            }

            for (i in 0 until totalCells) {
                prevTypes[i] = uiState.types[i]
                prevMasks[i] = uiState.masks.getOrElse(i) { 0 }
            }
            prevMoves = uiState.moves
        }
        lastBoardRev = uiState.boardRevision

        val latestUiState by rememberUpdatedState(uiState)
        val latestFlowPaths by rememberUpdatedState(cachedFlowPaths)

        // Real-time 60fps global fluid timing synchronizer + smooth pipe rotation/slide spring loop
        LaunchedEffect(initKey) {
            var lastNanos = 0L
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastNanos == 0L) lastNanos = frameNanos
                    val dtSec = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    lastNanos = frameNanos

                    val st = latestUiState
                    val total = (st.gridSize * st.gridSize).coerceAtMost(64)
                    if (total <= 0 || st.wetDepth.isEmpty()) return@withFrameNanos

                    var needsRedraw = false

                    // 1. Animate pipe rotations & slides smoothly in all active/prep phases
                    if (dtSec > 0f && st.phase != PlayPhase.SPILLED) {
                        val rotDecay = exp(-20f * dtSec)
                        val slideDecay = exp(-22f * dtSec)
                        for (i in 0 until total) {
                            val a = tileAngleOffset[i]
                            if (a != 0f) {
                                val nextA = a * rotDecay
                                tileAngleOffset[i] = if (abs(nextA) < 0.35f) 0f else nextA
                                needsRedraw = true
                            }
                            val sx = tileSlideX[i]
                            if (sx != 0f) {
                                val nextSx = sx * slideDecay
                                tileSlideX[i] = if (abs(nextSx) < 0.4f) 0f else nextSx
                                needsRedraw = true
                            }
                            val sy = tileSlideY[i]
                            if (sy != 0f) {
                                val nextSy = sy * slideDecay
                                tileSlideY[i] = if (abs(nextSy) < 0.4f) 0f else nextSy
                                needsRedraw = true
                            }
                        }
                    }

                    // 2. Fluid synchronization: Freeze immediately on SPILLED, zero during PREP_COUNTDOWN
                    if (st.phase == PlayPhase.SPILLED) {
                        for (i in 0 until total) {
                            val d = st.wetDepth.getOrElse(i) { -1 }
                            if (d < 0) {
                                if (visualFill[i] != 0f) {
                                    visualFill[i] = 0f
                                    needsRedraw = true
                                }
                            } else {
                                val frozenTarget = maxOf(visualFill[i], (st.flowDistance - d).coerceIn(0f, 1f))
                                if (frozenTarget != visualFill[i]) {
                                    visualFill[i] = frozenTarget
                                    needsRedraw = true
                                }
                            }
                        }
                        if (needsRedraw) flowAnimTick++
                        return@withFrameNanos
                    }

                    if (st.mode == GameMode.LIVE_FLOW && st.phase == PlayPhase.PREP_COUNTDOWN) {
                        liveWave = 0f
                        for (i in 0 until total) {
                            if (visualFill[i] != 0f) {
                                visualFill[i] = 0f
                                needsRedraw = true
                            }
                        }
                        if (needsRedraw) flowAnimTick++
                        return@withFrameNanos
                    }

                    // 3. Synchronized monotonic wavefront across all wet cells (zero gap / zero jitter / zero stall)
                    val activeWave: Float = when {
                        st.mode == GameMode.BLUEPRINT -> {
                            var anyUnfilled = false
                            for (i in 0 until total) {
                                val d = st.wetDepth.getOrElse(i) { -1 }
                                if (d >= 0 && visualFill[i] < 1f) {
                                    anyUnfilled = true
                                    break
                                }
                            }
                            if (anyUnfilled && dtSec > 0f) {
                                blueprintWave += dtSec * 5.5f
                            }
                            blueprintWave
                        }
                        st.phase == PlayPhase.WON -> {
                            winCascadeWave = maxOf(winCascadeWave, maxOf(liveWave, st.flowDistance))
                            winCascadeWave += dtSec * maxOf(6.2f, st.flowSpeedTilesPerSec)
                            winCascadeWave
                        }
                        else -> {
                            if (dtSec > 0f) {
                                liveWave += dtSec * st.flowSpeedTilesPerSec
                            }
                            val engineElapsed = ((System.nanoTime() - st.flowAnchorNanos) / 1_000_000_000f)
                                .coerceIn(0f, 3.0f)
                            val engineWave = st.flowDistance + engineElapsed * st.flowSpeedTilesPerSec
                            val err = engineWave - liveWave
                            if (abs(err) > 0.35f) {
                                liveWave = engineWave
                            } else if (dtSec > 0f) {
                                liveWave += err * (1f - exp(-6f * dtSec))
                            }
                            winCascadeWave = liveWave
                            liveWave
                        }
                    }

                    for (i in 0 until total) {
                        val d = st.wetDepth.getOrElse(i) { -1 }
                        if (d < 0) {
                            if (visualFill[i] != 0f) {
                                visualFill[i] = 0f
                                needsRedraw = true
                            }
                        } else {
                            val waveFill = (activeWave - d).coerceIn(0f, 1f)
                            val targetFill = if (st.mode == GameMode.BLUEPRINT || st.phase == PlayPhase.WON) {
                                maxOf(visualFill[i], waveFill)
                            } else {
                                // Smooth monotonic wavefront without snapping backward on tiny PLL corrections
                                maxOf(visualFill[i], waveFill)
                            }
                            if (abs(targetFill - visualFill[i]) > 0.0002f || (targetFill == 1f && visualFill[i] != 1f)) {
                                visualFill[i] = targetFill
                                needsRedraw = true
                            }
                        }
                    }

                    if (needsRedraw) {
                        flowAnimTick++
                    }
                }
            }
        }

        // Wait until trailing water physically arrives at a cistern before blooming the trace wave & ripple
        LaunchedEffect(
            uiState.levelNumber,
            uiState.seed,
            uiState.flowSummary.wetCisterns,
            uiState.phase == PlayPhase.WON,
            isSealedRoute
        ) {
            if (hasConnectedCistern) {
                traceProgress.snapTo(0f)
                while (true) {
                    val cisterns = latestFlowPaths.cisternCellIndices
                    val arrived = cisterns.any { cIdx ->
                        cIdx in visualFill.indices && visualFill[cIdx] >= 0.55f
                    }
                    if (arrived || latestFlowPaths.cisternCellIndices.isEmpty()) break
                    kotlinx.coroutines.delay(24L)
                }
                traceProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = if (uiState.phase == PlayPhase.WON) 520 else 440,
                        easing = FastOutSlowInEasing
                    )
                )
            } else {
                traceProgress.snapTo(0f)
            }
        }

        Canvas(
            modifier = Modifier
                .size(boardDim)
                .testTag("plumby_game_board")
                .semantics {
                    contentDescription = "Plumby ${n} by ${n} pipe routing grid, ${uiState.flowSummary.wetCisterns} of ${uiState.flowSummary.totalCisterns} cisterns connected"
                }
                .pointerInput(n, uiState.boardRevision, uiState.phase) {
                    if (uiState.phase == PlayPhase.WON || uiState.phase == PlayPhase.SPILLED) return@pointerInput
                    val boardPx = size.width.toFloat()
                    val paddingPx = boardPx * 0.028f
                    val innerPx = boardPx - paddingPx * 2f
                    val cellPx = innerPx / n
                    val touchSlop = viewConfiguration.touchSlop

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startX = down.position.x - paddingPx
                        val startY = down.position.y - paddingPx
                        val col = (startX / cellPx).toInt()
                        val row = (startY / cellPx).toInt()
                        if (row !in 0 until n || col !in 0 until n) return@awaitEachGesture

                        val startIdx = row * n + col
                        val isSlidable = (uiState.flags.getOrElse(startIdx) { 0 }.toInt() and PipeBits.FLAG_SLIDABLE.toInt()) != 0
                        var totalDx = 0f
                        var totalDy = 0f
                        var dragged = false
                        var slideCommitted = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (!dragged && !slideCommitted) {
                                    onRotateTile(startIdx)
                                } else if (dragged && !slideCommitted && isSlidable) {
                                    // Smooth spring-back when releasing a partial slide
                                    tileSlideX[startIdx] += dragOffset.x
                                    tileSlideY[startIdx] += dragOffset.y
                                    flowAnimTick++
                                }
                                draggedCell = -1
                                dragOffset = Offset.Zero
                                break
                            }

                            val delta = change.position - change.previousPosition
                            totalDx += delta.x
                            totalDy += delta.y

                            if (!dragged && (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop)) {
                                dragged = true
                                if (isSlidable) {
                                    onTileGrabbed()
                                }
                            }

                            if (dragged && isSlidable && !slideCommitted) {
                                change.consume()
                                val targetIdx: Int
                                val clampedX: Float
                                val clampedY: Float
                                if (abs(totalDx) >= abs(totalDy)) {
                                    val dc = if (totalDx > 0f) 1 else -1
                                    val tc = col + dc
                                    val cand = if (tc in 0 until n) row * n + tc else -1
                                    if (cand != -1 && uiState.types.getOrElse(cand) { PipeBits.TYPE_OBSTACLE } == PipeBits.TYPE_EMPTY) {
                                        targetIdx = cand
                                        clampedX = totalDx.coerceIn(-cellPx, cellPx)
                                        clampedY = 0f
                                    } else {
                                        targetIdx = -1
                                        clampedX = totalDx.coerceIn(-cellPx * 0.14f, cellPx * 0.14f)
                                        clampedY = 0f
                                    }
                                } else {
                                    val dr = if (totalDy > 0f) 1 else -1
                                    val tr = row + dr
                                    val cand = if (tr in 0 until n) tr * n + col else -1
                                    if (cand != -1 && uiState.types.getOrElse(cand) { PipeBits.TYPE_OBSTACLE } == PipeBits.TYPE_EMPTY) {
                                        targetIdx = cand
                                        clampedX = 0f
                                        clampedY = totalDy.coerceIn(-cellPx, cellPx)
                                    } else {
                                        targetIdx = -1
                                        clampedX = 0f
                                        clampedY = totalDy.coerceIn(-cellPx * 0.14f, cellPx * 0.14f)
                                    }
                                }

                                draggedCell = startIdx
                                dragOffset = Offset(clampedX, clampedY)

                                val dist = abs(clampedX) + abs(clampedY)
                                if (targetIdx != -1 && dist >= cellPx * 0.36f) {
                                    slideCommitted = true
                                    lastDragCellSnapshot = startIdx
                                    lastDragOffsetSnapshot = Offset(clampedX, clampedY)
                                    draggedCell = -1
                                    dragOffset = Offset.Zero
                                    onSlideTile(startIdx, targetIdx)
                                }
                            }
                        }
                    }
                }
        ) {
            val boardW = size.width
            val pad = boardW * 0.028f
            val innerW = boardW - pad * 2f
            val cellSize = innerW / n
            val gap = cellSize * 0.06f
            val tileSize = cellSize - gap

            // Outer recessed basin frame
            val basinBg = if (isDark) BasinDeepSlate else BlueprintBasin
            val cellBg = if (isDark) BasinCellDark else BlueprintCell
            val grooveCol = if (isDark) BasinGrooveDark else BlueprintGroove

            drawRoundRect(
                color = basinBg,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(boardW * 0.045f)
            )
            drawRoundRect(
                color = grooveCol,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(boardW * 0.045f),
                style = Stroke(width = 3.dp.toPx())
            )

            // Pass 1: Draw basin cells (sockets) and static elements
            for (r in 0 until n) {
                for (c in 0 until n) {
                    val idx = r * n + c
                    val left = pad + c * cellSize + gap * 0.5f
                    val top = pad + r * cellSize + gap * 0.5f
                    val cr = tileSize * 0.16f

                    drawRoundRect(
                        color = cellBg,
                        topLeft = Offset(left, top),
                        size = Size(tileSize, tileSize),
                        cornerRadius = CornerRadius(cr)
                    )
                    drawRoundRect(
                        color = grooveCol.copy(alpha = 0.65f),
                        topLeft = Offset(left, top),
                        size = Size(tileSize, tileSize),
                        cornerRadius = CornerRadius(cr),
                        style = Stroke(width = 1.2.dp.toPx())
                    )

                    if (uiState.types.getOrElse(idx) { PipeBits.TYPE_EMPTY } == PipeBits.TYPE_EMPTY) {
                        val cx = left + tileSize * 0.5f
                        val cy = top + tileSize * 0.5f
                        drawCircle(
                            color = grooveCol.copy(alpha = 0.8f),
                            radius = tileSize * 0.07f,
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.4.dp.toPx())
                        )
                    }
                }
            }

            // Bind draw scope to frame-by-frame water trail tick
            @Suppress("UNUSED_EXPRESSION")
            flowAnimTick

            // Pass 2: Draw stationary tiles, then moving/rotating/dragged tiles on top
            for (pass in 0..1) {
                for (r in 0 until n) {
                    for (c in 0 until n) {
                        val idx = r * n + c
                        val type = uiState.types.getOrElse(idx) { PipeBits.TYPE_EMPTY }
                        if (type == PipeBits.TYPE_EMPTY) continue

                        val isDragged = (idx == draggedCell)
                        val slideDx = tileSlideX[idx] + if (isDragged) dragOffset.x else 0f
                        val slideDy = tileSlideY[idx] + if (isDragged) dragOffset.y else 0f
                        val angleOff = tileAngleOffset[idx]
                        val isMoving = isDragged || angleOff != 0f || slideDx != 0f || slideDy != 0f
                        if ((pass == 0 && isMoving) || (pass == 1 && !isMoving)) continue

                        val left = pad + c * cellSize + gap * 0.5f + slideDx
                        val top = pad + r * cellSize + gap * 0.5f + slideDy

                        val mask = uiState.masks.getOrElse(idx) { 0 }.toInt() and 0xF
                        val flag = uiState.flags.getOrElse(idx) { 0 }.toInt()
                        val depth = uiState.wetDepth.getOrElse(idx) { -1 }
                        val isWet = depth >= 0
                        val fillProg = if (isWet) visualFill.getOrElse(idx) { 0f } else 0f
                        val inDir = if (idx < cachedFlowPaths.bfsInDir.size) cachedFlowPaths.bfsInDir[idx] else 0
                        val leaks = uiState.leakMask.getOrElse(idx) { 0 }
                        val isLockedUnderPressure = uiState.mode == GameMode.LIVE_FLOW &&
                            uiState.phase == PlayPhase.ACTIVE_FLOW &&
                            depth in 0 until uiState.flowRadius

                        translate(left = left, top = top) {
                            val half = tileSize * 0.5f
                            rotate(degrees = angleOff, pivot = Offset(half, half)) {
                                drawTile(
                                    type = type,
                                    mask = mask,
                                    flag = flag,
                                    tileSize = tileSize,
                                    isDark = isDark,
                                    isWet = isWet,
                                    fillProgress = fillProg,
                                    inDir = inDir,
                                    isSealedWin = uiState.phase == PlayPhase.WON,
                                    gatesUnlocked = uiState.flowSummary.gatesUnlocked,
                                    isLockedUnderPressure = isLockedUnderPressure,
                                    leakMask = leaks,
                                    flowPhase = activeFlowPhase,
                                    pulseAlpha = pulseAlpha,
                                    drawNodeCaps = false
                                )
                            }
                        }
                    }
                }
            }

            // Pass 2.5: Continuous Canvas Path & PathMeasure path-tracing flow animation
            if (draggedCell == -1) {
                val flowPaths = cachedFlowPaths
                val streamStrokeWidth = tileSize * 0.085f

                // A. Directed directional hydro dashes tracked cleanly from parent center -> child center
                if (flowPaths.wetBranchStarts.isNotEmpty()) {
                    val dashLen = tileSize * 0.16f
                    val gapLen = tileSize * 0.18f
                    val dashEffect = PathEffect.dashPathEffect(
                        intervals = floatArrayOf(dashLen, gapLen),
                        phase = -activeFlowPhase * (dashLen + gapLen)
                    )
                    for (b in flowPaths.wetBranchStarts.indices) {
                        val parentIdx = flowPaths.wetBranchParents[b]
                        val childIdx = flowPaths.wetBranchChildren[b]
                        if (abs(tileAngleOffset[childIdx]) > 1f || abs(tileSlideX[childIdx]) > 1f || abs(tileSlideY[childIdx]) > 1f) {
                            continue
                        }
                        val parentFill = visualFill.getOrElse(parentIdx) { 0f }
                        val childFill = visualFill.getOrElse(childIdx) { 0f }
                        val segFrac = ((parentFill - 0.5f).coerceIn(0f, 0.5f)) + childFill.coerceIn(0f, 0.5f)
                        if (segFrac <= 0.02f) continue
                        val startPt = flowPaths.wetBranchStarts[b]
                        val endPt = flowPaths.wetBranchEnds[b]
                        val curEnd = Offset(
                            startPt.x + (endPt.x - startPt.x) * segFrac,
                            startPt.y + (endPt.y - startPt.y) * segFrac
                        )
                        drawLine(
                            color = HydroGlow.copy(alpha = 0.65f),
                            start = startPt,
                            end = curEnd,
                            strokeWidth = streamStrokeWidth,
                            cap = StrokeCap.Round,
                            pathEffect = dashEffect
                        )
                    }
                }

                // B. Path-tracing surge & luminescent droplets along complete Source -> Cistern paths
                if (flowPaths.cisternRoutePaths.isNotEmpty()) {
                    val progress = traceProgress.value.coerceIn(0f, 1f)
                    val routeGlowColor = if (isSealedRoute) SealedEmerald else HydroGlow
                    val tracerHeadColor = if (isSealedRoute) HydroHighlight else Color.White

                    for ((idx, routePath) in flowPaths.cisternRoutePaths.withIndex()) {
                        pathMeasure.setPath(routePath, false)
                        val totalLen = pathMeasure.length
                        if (totalLen <= 1f) continue

                        // 1. Progressive path-trace fill from Source to Cistern
                        val traceDist = totalLen * progress
                        if (traceDist > 1f) {
                            reusableSegmentPath.reset()
                            pathMeasure.getSegment(0f, traceDist, reusableSegmentPath, true)
                            drawPath(
                                path = reusableSegmentPath,
                                color = routeGlowColor.copy(alpha = 0.36f),
                                style = Stroke(
                                    width = tileSize * 0.19f,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                            drawPath(
                                path = reusableSegmentPath,
                                color = HydroHighlight.copy(alpha = 0.85f),
                                style = Stroke(
                                    width = tileSize * 0.075f,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )

                            // Glowing wavefront orb at the leading edge while tracing
                            if (progress < 0.995f) {
                                val headPos = pathMeasure.getPosition(traceDist)
                                drawCircle(
                                    color = routeGlowColor.copy(alpha = 0.45f),
                                    radius = tileSize * 0.15f,
                                    center = headPos
                                )
                                drawCircle(
                                    color = tracerHeadColor,
                                    radius = tileSize * 0.075f,
                                    center = headPos
                                )
                            }
                        }

                        // 2. Continuous traveling hydro-tracer packets once traced
                        if (progress >= 0.85f) {
                            val packetTailLen = tileSize * 0.55f
                            val packetCount = 2
                            for (p in 0 until packetCount) {
                                val phase = (activeFlowPhase + p.toFloat() / packetCount) % 1f
                                val headDist = phase * totalLen
                                val tailDist = (headDist - packetTailLen).coerceAtLeast(0f)

                                if (headDist - tailDist > 2f) {
                                    reusableSegmentPath.reset()
                                    pathMeasure.getSegment(tailDist, headDist, reusableSegmentPath, true)
                                    drawPath(
                                        path = reusableSegmentPath,
                                        color = tracerHeadColor.copy(alpha = 0.9f),
                                        style = Stroke(
                                            width = tileSize * 0.09f,
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                }
                                val orbPos = pathMeasure.getPosition(headDist)
                                drawCircle(
                                    color = routeGlowColor.copy(alpha = 0.5f),
                                    radius = tileSize * 0.12f,
                                    center = orbPos
                                )
                                drawCircle(
                                    color = tracerHeadColor,
                                    radius = tileSize * 0.055f,
                                    center = orbPos
                                )
                            }
                        }

                        // 3. Expanding turquoise ripple on connected Cistern upon arrival
                        if (progress >= 0.95f && idx < flowPaths.cisternCenters.size) {
                            val cCenter = flowPaths.cisternCenters[idx]
                            val rippleRadius = tileSize * (0.18f + activeFlowPhase * 0.24f)
                            val rippleAlpha = (1f - activeFlowPhase) * 0.65f
                            drawCircle(
                                color = routeGlowColor.copy(alpha = rippleAlpha),
                                radius = rippleRadius,
                                center = cCenter,
                                style = Stroke(width = 2.4.dp.toPx())
                            )
                        }
                    }
                }
            }

            // Pass 2.8: Draw Source Valve, Cistern, Pressure Gate caps & leak markers above hydro streams
            for (r in 0 until n) {
                for (c in 0 until n) {
                    val idx = r * n + c
                    val type = uiState.types.getOrElse(idx) { PipeBits.TYPE_EMPTY }
                    val leaks = uiState.leakMask.getOrElse(idx) { 0 }
                    if (type != PipeBits.TYPE_SOURCE &&
                        type != PipeBits.TYPE_CISTERN &&
                        type != PipeBits.TYPE_PRESSURE_GATE &&
                        leaks == 0
                    ) continue

                    val isDragged = (idx == draggedCell)
                    val dx = tileSlideX[idx] + if (isDragged) dragOffset.x else 0f
                    val dy = tileSlideY[idx] + if (isDragged) dragOffset.y else 0f
                    val left = pad + c * cellSize + gap * 0.5f + dx
                    val top = pad + r * cellSize + gap * 0.5f + dy
                    val isWet = uiState.wetDepth.getOrElse(idx) { -1 } >= 0
                    val fillProg = if (isWet) visualFill.getOrElse(idx) { 0f } else 0f

                    translate(left = left, top = top) {
                        drawTileCapsAndLeaks(
                            type = type,
                            tileSize = tileSize,
                            isDark = isDark,
                            isWet = isWet,
                            fillProgress = fillProg,
                            isSealedWin = uiState.phase == PlayPhase.WON,
                            gatesUnlocked = uiState.flowSummary.gatesUnlocked,
                            leakMask = leaks,
                            flowPhase = activeFlowPhase,
                            pulseAlpha = pulseAlpha
                        )
                    }
                }
            }

            // Pass 3: Hint overlay with optimal rotation ghost orientation, CW arc arrow & badge
            val hint = uiState.hint
            if (hint != null && hint.primaryCell in 0 until n * n) {
                val hr = hint.primaryCell / n
                val hc = hint.primaryCell % n
                val left = pad + hc * cellSize + gap * 0.5f
                val top = pad + hr * cellSize + gap * 0.5f
                val hcx = left + tileSize * 0.5f
                val hcy = top + tileSize * 0.5f
                val hCenter = Offset(hcx, hcy)

                // Outer glowing pulse highlight around hinted tile
                drawRoundRect(
                    color = BrassLight.copy(alpha = 0.22f * pulseAlpha),
                    topLeft = Offset(left - 3.dp.toPx(), top - 3.dp.toPx()),
                    size = Size(tileSize + 6.dp.toPx(), tileSize + 6.dp.toPx()),
                    cornerRadius = CornerRadius(tileSize * 0.20f)
                )
                drawRoundRect(
                    color = BrassLight.copy(alpha = pulseAlpha),
                    topLeft = Offset(left - 2.dp.toPx(), top - 2.dp.toPx()),
                    size = Size(tileSize + 4.dp.toPx(), tileSize + 4.dp.toPx()),
                    cornerRadius = CornerRadius(tileSize * 0.18f),
                    style = Stroke(width = 3.2.dp.toPx())
                )

                // Ghost target orientation preview when tile is in place and needs rotation
                if (hint.slideTargetCell == -1 && hint.targetMask != 0) {
                    val ghostStroke = tileSize * 0.12f
                    val ghostColor = HydroHighlight.copy(alpha = 0.55f + 0.35f * pulseAlpha)
                    val tm = hint.targetMask
                    if ((tm and PipeBits.NORTH) != 0) {
                        drawLine(ghostColor, hCenter, Offset(hcx, top + tileSize * 0.08f), ghostStroke, StrokeCap.Round)
                    }
                    if ((tm and PipeBits.EAST) != 0) {
                        drawLine(ghostColor, hCenter, Offset(left + tileSize * 0.92f, hcy), ghostStroke, StrokeCap.Round)
                    }
                    if ((tm and PipeBits.SOUTH) != 0) {
                        drawLine(ghostColor, hCenter, Offset(hcx, top + tileSize * 0.92f), ghostStroke, StrokeCap.Round)
                    }
                    if ((tm and PipeBits.WEST) != 0) {
                        drawLine(ghostColor, hCenter, Offset(left + tileSize * 0.08f, hcy), ghostStroke, StrokeCap.Round)
                    }
                }

                // Curved clockwise rotation arrow + tap count badge
                if (hint.rotationsNeeded > 0 && hint.slideTargetCell == -1) {
                    val arcR = tileSize * 0.27f
                    val arcTopLeft = Offset(hcx - arcR, hcy - arcR)
                    val arcSize = Size(arcR * 2f, arcR * 2f)
                    val arcColor = BrassLight.copy(alpha = 0.92f)
                    drawArc(
                        color = arcColor,
                        startAngle = -145f,
                        sweepAngle = 235f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                    // Arrowhead at end of clockwise sweep (90 deg = bottom)
                    val tipX = hcx
                    val tipY = hcy + arcR
                    val arrowLen = tileSize * 0.095f
                    drawLine(
                        color = arcColor,
                        start = Offset(tipX, tipY),
                        end = Offset(tipX + arrowLen * 0.85f, tipY - arrowLen * 0.7f),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = arcColor,
                        start = Offset(tipX, tipY),
                        end = Offset(tipX + arrowLen * 0.75f, tipY + arrowLen * 0.75f),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )

                    // Crisp "1×" / "2×" / "3×" rotation count badge
                    val badgeText = "${hint.rotationsNeeded}×"
                    val fontSizeSp = (tileSize / 6.2f).coerceIn(10f, 15f).sp
                    val measured = hintTextMeasurer.measure(
                        text = badgeText,
                        style = TextStyle(
                            fontSize = fontSizeSp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF1A1404)
                        )
                    )
                    val padH = 4.dp.toPx()
                    val padV = 1.5.dp.toPx()
                    val bw = measured.size.width + padH * 2f
                    val bh = measured.size.height + padV * 2f
                    val bLeft = left + tileSize - bw + 2.dp.toPx()
                    val bTop = top - 2.dp.toPx()
                    drawRoundRect(
                        color = BrassLight,
                        topLeft = Offset(bLeft, bTop),
                        size = Size(bw, bh),
                        cornerRadius = CornerRadius(bh * 0.5f)
                    )
                    drawRoundRect(
                        color = BrassDark,
                        topLeft = Offset(bLeft, bTop),
                        size = Size(bw, bh),
                        cornerRadius = CornerRadius(bh * 0.5f),
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(bLeft + padH, bTop + padV)
                    )
                }

                if (hint.slideTargetCell in 0 until n * n) {
                    val tr = hint.slideTargetCell / n
                    val tc = hint.slideTargetCell % n
                    val targetLeft = pad + tc * cellSize + gap * 0.5f
                    val targetTop = pad + tr * cellSize + gap * 0.5f
                    drawRoundRect(
                        color = HydroGlow.copy(alpha = pulseAlpha),
                        topLeft = Offset(targetLeft + 1.dp.toPx(), targetTop + 1.dp.toPx()),
                        size = Size(tileSize - 2.dp.toPx(), tileSize - 2.dp.toPx()),
                        cornerRadius = CornerRadius(tileSize * 0.16f),
                        style = Stroke(width = 2.6.dp.toPx())
                    )
                    val startCenter = Offset(hcx, hcy)
                    val endCenter = Offset(
                        targetLeft + tileSize * 0.5f,
                        targetTop + tileSize * 0.5f
                    )
                    drawLine(
                        color = BrassLight.copy(alpha = pulseAlpha),
                        start = startCenter,
                        end = endCenter,
                        strokeWidth = 4.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), phase = -flowPhase * 36f)
                    )
                }
            }
        }
    }
}

/**
 * Reconstructs smooth directed Canvas Paths from the Source intake valve through connected wet pipes,
 * plus dedicated end-to-end smoothed paths into each connected Destination Cistern for PathMeasure tracing.
 */
private fun buildCachedFlowPaths(
    gridSize: Int,
    types: ByteArray,
    masks: ByteArray,
    wetDepth: IntArray,
    pad: Float,
    cellSize: Float
): CachedFlowPaths {
    val total = gridSize * gridSize
    val parent = IntArray(total) { -1 }
    val inDir = IntArray(total)
    val queue = IntArray(total)
    var head = 0
    var tail = 0
    var sourceIdx = -1

    for (i in 0 until total) {
        if (types[i] == PipeBits.TYPE_SOURCE && wetDepth.getOrElse(i) { -1 } >= 0) {
            sourceIdx = i
            queue[tail++] = i
            break
        }
    }

    if (sourceIdx == -1) {
        return CachedFlowPaths(
            bfsParent = parent,
            bfsInDir = inDir,
            wetBranchParents = IntArray(0),
            wetBranchChildren = IntArray(0),
            wetBranchStarts = emptyList(),
            wetBranchEnds = emptyList(),
            cisternRoutePaths = emptyList(),
            cisternCenters = emptyList(),
            cisternCellIndices = IntArray(0)
        )
    }

    val visited = BooleanArray(total)
    visited[sourceIdx] = true
    val branchParentList = ArrayList<Int>(total)
    val branchChildList = ArrayList<Int>(total)
    val wetBranchStarts = ArrayList<Offset>(total)
    val wetBranchEnds = ArrayList<Offset>(total)
    val cisternCells = ArrayList<Int>(4)

    fun cellCenter(idx: Int): Offset {
        val r = idx / gridSize
        val c = idx % gridSize
        return Offset(
            pad + (c + 0.5f) * cellSize,
            pad + (r + 0.5f) * cellSize
        )
    }

    while (head < tail) {
        val cur = queue[head++]
        if (types[cur] == PipeBits.TYPE_CISTERN) {
            cisternCells.add(cur)
        }
        val r = cur / gridSize
        val c = cur % gridSize
        val m = masks[cur].toInt() and 0xF

        val dirs = intArrayOf(PipeBits.NORTH, PipeBits.EAST, PipeBits.SOUTH, PipeBits.WEST)
        for (dir in dirs) {
            if ((m and dir) == 0) continue
            val nxt = when (dir) {
                PipeBits.NORTH -> if (r > 0) cur - gridSize else -1
                PipeBits.EAST -> if (c < gridSize - 1) cur + 1 else -1
                PipeBits.SOUTH -> if (r < gridSize - 1) cur + gridSize else -1
                else -> if (c > 0) cur - 1 else -1
            }
            if (nxt == -1 || visited[nxt]) continue
            if (wetDepth.getOrElse(nxt) { -1 } < 0) continue
            if ((masks[nxt].toInt() and PipeBits.opposite(dir)) == 0) continue

            visited[nxt] = true
            parent[nxt] = cur
            inDir[nxt] = PipeBits.opposite(dir)
            queue[tail++] = nxt

            // Directed segment for upstream->downstream trailing hydro dashes
            branchParentList.add(cur)
            branchChildList.add(nxt)
            wetBranchStarts.add(cellCenter(cur))
            wetBranchEnds.add(cellCenter(nxt))
        }
    }

    // Build smoothed quadratic-corner Paths from Source -> each connected Cistern
    val cisternRoutePaths = ArrayList<Path>(cisternCells.size)
    val cisternCenters = ArrayList<Offset>(cisternCells.size)
    val cisternCellOut = ArrayList<Int>(cisternCells.size)
    val chainBuf = IntArray(total)

    for (cIdx in cisternCells) {
        var len = 0
        var cur = cIdx
        while (cur != -1 && len < total) {
            chainBuf[len++] = cur
            cur = parent[cur]
        }
        if (len < 2) continue

        val path = Path()
        val firstCenter = cellCenter(chainBuf[len - 1])
        path.moveTo(firstCenter.x, firstCenter.y)

        for (step in (len - 2) downTo 1) {
            val prevC = cellCenter(chainBuf[step + 1])
            val currC = cellCenter(chainBuf[step])
            val nextC = cellCenter(chainBuf[step - 1])

            val entryX = (prevC.x + currC.x) * 0.5f
            val entryY = (prevC.y + currC.y) * 0.5f
            val exitX = (currC.x + nextC.x) * 0.5f
            val exitY = (currC.y + nextC.y) * 0.5f

            path.lineTo(entryX, entryY)
            path.quadraticTo(currC.x, currC.y, exitX, exitY)
        }

        val lastCenter = cellCenter(cIdx)
        path.lineTo(lastCenter.x, lastCenter.y)
        cisternRoutePaths.add(path)
        cisternCenters.add(lastCenter)
        cisternCellOut.add(cIdx)
    }

    return CachedFlowPaths(
        bfsParent = parent,
        bfsInDir = inDir,
        wetBranchParents = branchParentList.toIntArray(),
        wetBranchChildren = branchChildList.toIntArray(),
        wetBranchStarts = wetBranchStarts,
        wetBranchEnds = wetBranchEnds,
        cisternRoutePaths = cisternRoutePaths,
        cisternCenters = cisternCenters,
        cisternCellIndices = cisternCellOut.toIntArray()
    )
}

private fun DrawScope.drawTile(
    type: Byte,
    mask: Int,
    flag: Int,
    tileSize: Float,
    isDark: Boolean,
    isWet: Boolean,
    fillProgress: Float,
    inDir: Int,
    isSealedWin: Boolean,
    gatesUnlocked: Boolean,
    isLockedUnderPressure: Boolean,
    leakMask: Int,
    flowPhase: Float,
    pulseAlpha: Float,
    drawNodeCaps: Boolean = true
) {
    val cx = tileSize * 0.5f
    val cy = tileSize * 0.5f
    val cr = tileSize * 0.16f

    if (type == PipeBits.TYPE_OBSTACLE) {
        drawRoundRect(
            color = ObstacleStone,
            topLeft = Offset.Zero,
            size = Size(tileSize, tileSize),
            cornerRadius = CornerRadius(cr)
        )
        drawRoundRect(
            color = ObstacleStoneLight.copy(alpha = 0.45f),
            topLeft = Offset(tileSize * 0.08f, tileSize * 0.08f),
            size = Size(tileSize * 0.84f, tileSize * 0.84f),
            cornerRadius = CornerRadius(cr * 0.7f),
            style = Stroke(width = 1.6.dp.toPx())
        )
        val rOff = tileSize * 0.18f
        val rRad = tileSize * 0.045f
        val rivetColor = ObstacleStoneLight
        drawCircle(rivetColor, rRad, Offset(rOff, rOff))
        drawCircle(rivetColor, rRad, Offset(tileSize - rOff, rOff))
        drawCircle(rivetColor, rRad, Offset(rOff, tileSize - rOff))
        drawCircle(rivetColor, rRad, Offset(tileSize - rOff, tileSize - rOff))
        return
    }

    val isBrassLocked = (flag and PipeBits.FLAG_LOCKED_BRASS.toInt()) != 0
    val isSlidable = (flag and PipeBits.FLAG_SLIDABLE.toInt()) != 0

    // Tile base card
    val tileSurface = when {
        isBrassLocked -> if (isDark) Color(0xFF2E2A1E) else Color(0xFFF6EED9)
        isSlidable -> if (isDark) Color(0xFF214252) else Color(0xFFE0F2F7)
        else -> if (isDark) Color(0xFF233E4C) else Color(0xFFF8FBFC)
    }

    drawRoundRect(
        color = tileSurface,
        topLeft = Offset.Zero,
        size = Size(tileSize, tileSize),
        cornerRadius = CornerRadius(cr)
    )

    // Subtle tile edge / pressure ring
    val borderColor = when {
        isLockedUnderPressure -> HydroGlow.copy(alpha = 0.65f)
        isBrassLocked -> BrassGold.copy(alpha = 0.7f)
        isSlidable -> HydroTurquoise.copy(alpha = 0.6f)
        else -> if (isDark) Color(0xFF335666) else Color(0xFFCBDBE0)
    }
    drawRoundRect(
        color = borderColor,
        topLeft = Offset.Zero,
        size = Size(tileSize, tileSize),
        cornerRadius = CornerRadius(cr),
        style = Stroke(width = if (isBrassLocked || isSlidable) 2.dp.toPx() else 1.2.dp.toPx())
    )

    // Draw pipe segments according to 4-bit mask
    val outerWidth = tileSize * 0.34f
    val innerWidth = tileSize * 0.17f
    val casingColor = if (isBrassLocked) BrassGold else if (isDark) CeramicPipeLight else Color(0xFFE5ECEF)
    val casingBorder = if (isBrassLocked) BrassDark else CeramicPipeShadow
    val dryBore = if (isDark) Color(0xFF102028) else Color(0xFF435A64)

    fun endpointFor(dir: Int): Offset = when (dir) {
        PipeBits.NORTH -> Offset(cx, 0f)
        PipeBits.EAST -> Offset(tileSize, cy)
        PipeBits.SOUTH -> Offset(cx, tileSize)
        else -> Offset(0f, cy)
    }

    val center = Offset(cx, cy)

    // 1. Pipe outer shadow/border
    for (bit in intArrayOf(PipeBits.NORTH, PipeBits.EAST, PipeBits.SOUTH, PipeBits.WEST)) {
        if ((mask and bit) != 0) {
            drawLine(
                color = casingBorder,
                start = center,
                end = endpointFor(bit),
                strokeWidth = outerWidth + 3.dp.toPx(),
                cap = StrokeCap.Butt
            )
        }
    }
    if (mask != 0) {
        drawCircle(color = casingBorder, radius = (outerWidth + 3.dp.toPx()) * 0.5f, center = center)
    }

    // 2. Pipe ceramic / brass body
    for (bit in intArrayOf(PipeBits.NORTH, PipeBits.EAST, PipeBits.SOUTH, PipeBits.WEST)) {
        if ((mask and bit) != 0) {
            drawLine(
                color = casingColor,
                start = center,
                end = endpointFor(bit),
                strokeWidth = outerWidth,
                cap = StrokeCap.Butt
            )
        }
    }
    if (mask != 0) {
        drawCircle(color = casingColor, radius = outerWidth * 0.5f, center = center)
    }

    // 3. Copper flange collars at port mouths
    val collarLen = tileSize * 0.10f
    val collarW = outerWidth * 1.14f
    val flangeColor = if (isBrassLocked) BrassDark else CopperFlange
    if ((mask and PipeBits.NORTH) != 0) {
        drawRoundRect(
            color = flangeColor,
            topLeft = Offset(cx - collarW * 0.5f, 0f),
            size = Size(collarW, collarLen),
            cornerRadius = CornerRadius(2.dp.toPx())
        )
    }
    if ((mask and PipeBits.SOUTH) != 0) {
        drawRoundRect(
            color = flangeColor,
            topLeft = Offset(cx - collarW * 0.5f, tileSize - collarLen),
            size = Size(collarW, collarLen),
            cornerRadius = CornerRadius(2.dp.toPx())
        )
    }
    if ((mask and PipeBits.WEST) != 0) {
        drawRoundRect(
            color = flangeColor,
            topLeft = Offset(0f, cy - collarW * 0.5f),
            size = Size(collarLen, collarW),
            cornerRadius = CornerRadius(2.dp.toPx())
        )
    }
    if ((mask and PipeBits.EAST) != 0) {
        drawRoundRect(
            color = flangeColor,
            topLeft = Offset(tileSize - collarLen, cy - collarW * 0.5f),
            size = Size(collarLen, collarW),
            cornerRadius = CornerRadius(2.dp.toPx())
        )
    }

    // 4. Inner bore fill: always draw dry channel, then progressively trail turquoise water in real time
    for (bit in intArrayOf(PipeBits.NORTH, PipeBits.EAST, PipeBits.SOUTH, PipeBits.WEST)) {
        if ((mask and bit) != 0) {
            drawLine(
                color = dryBore,
                start = center,
                end = endpointFor(bit),
                strokeWidth = innerWidth,
                cap = StrokeCap.Butt
            )
        }
    }
    if (mask != 0) {
        drawCircle(color = dryBore, radius = innerWidth * 0.5f, center = center)
    }

    val p = fillProgress.coerceIn(0f, 1f)
    if (isWet && p > 0.002f && mask != 0) {
        clipRect(left = 0f, top = 0f, right = tileSize, bottom = tileSize) {
            if (type == PipeBits.TYPE_SOURCE || inDir == 0) {
                val centerR = innerWidth * 0.5f * (p / 0.22f).coerceIn(0f, 1f)
                drawCircle(color = HydroTurquoise, radius = centerR, center = center)
                for (bit in intArrayOf(PipeBits.NORTH, PipeBits.EAST, PipeBits.SOUTH, PipeBits.WEST)) {
                    if ((mask and bit) == 0) continue
                    val outPt = endpointFor(bit)
                    val tip = Offset(
                        center.x + (outPt.x - center.x) * p,
                        center.y + (outPt.y - center.y) * p
                    )
                    drawLine(
                        color = HydroTurquoise,
                        start = center,
                        end = tip,
                        strokeWidth = innerWidth,
                        cap = StrokeCap.Round
                    )
                    if (p < 0.999f) {
                        drawCircle(color = HydroGlow.copy(alpha = 0.7f), radius = innerWidth * 0.56f, center = tip)
                        drawCircle(color = HydroHighlight, radius = innerWidth * 0.30f, center = tip)
                    }
                }
            } else {
                val inPt = endpointFor(inDir)
                val t1 = (p / 0.5f).coerceIn(0f, 1f)
                val midTip = Offset(
                    inPt.x + (center.x - inPt.x) * t1,
                    inPt.y + (center.y - inPt.y) * t1
                )
                drawLine(
                    color = HydroTurquoise,
                    start = inPt,
                    end = midTip,
                    strokeWidth = innerWidth,
                    cap = StrokeCap.Round
                )
                if (p < 0.5f) {
                    drawCircle(color = HydroGlow.copy(alpha = 0.7f), radius = innerWidth * 0.56f, center = midTip)
                    drawCircle(color = HydroHighlight, radius = innerWidth * 0.30f, center = midTip)
                }
                if (p >= 0.45f) {
                    drawCircle(color = HydroTurquoise, radius = innerWidth * 0.5f, center = center)
                }
                if (p > 0.5f) {
                    val t2 = ((p - 0.5f) / 0.5f).coerceIn(0f, 1f)
                    for (bit in intArrayOf(PipeBits.NORTH, PipeBits.EAST, PipeBits.SOUTH, PipeBits.WEST)) {
                        if ((mask and bit) == 0 || bit == inDir) continue
                        val outPt = endpointFor(bit)
                        val tip = Offset(
                            center.x + (outPt.x - center.x) * t2,
                            center.y + (outPt.y - center.y) * t2
                        )
                        drawLine(
                            color = HydroTurquoise,
                            start = center,
                            end = tip,
                            strokeWidth = innerWidth,
                            cap = StrokeCap.Round
                        )
                        if (p < 0.999f) {
                            drawCircle(color = HydroGlow.copy(alpha = 0.7f), radius = innerWidth * 0.56f, center = tip)
                            drawCircle(color = HydroHighlight, radius = innerWidth * 0.30f, center = tip)
                        }
                    }
                }
            }
        }
    }

    // 5. Corner markers for Locked Brass & Slidable Track tiles
    if (isBrassLocked) {
        val m = tileSize * 0.14f
        val r = tileSize * 0.04f
        drawCircle(BrassDark, r, Offset(m, m))
        drawCircle(BrassDark, r, Offset(tileSize - m, m))
        drawCircle(BrassDark, r, Offset(m, tileSize - m))
        drawCircle(BrassDark, r, Offset(tileSize - m, tileSize - m))
    }

    if (isSlidable) {
        val m = tileSize * 0.10f
        val arm = tileSize * 0.15f
        val sw = 2.2.dp.toPx()
        val trackCol = HydroGlow
        drawLine(trackCol, Offset(m, m + arm), Offset(m, m), sw, StrokeCap.Round)
        drawLine(trackCol, Offset(m, m), Offset(m + arm, m), sw, StrokeCap.Round)
        drawLine(trackCol, Offset(tileSize - m - arm, tileSize - m), Offset(tileSize - m, tileSize - m), sw, StrokeCap.Round)
        drawLine(trackCol, Offset(tileSize - m, tileSize - m), Offset(tileSize - m, tileSize - m - arm), sw, StrokeCap.Round)
    }

    if (drawNodeCaps) {
        drawTileCapsAndLeaks(
            type = type,
            tileSize = tileSize,
            isDark = isDark,
            isWet = isWet,
            fillProgress = fillProgress,
            isSealedWin = isSealedWin,
            gatesUnlocked = gatesUnlocked,
            leakMask = leakMask,
            flowPhase = flowPhase,
            pulseAlpha = pulseAlpha
        )
    }
}

private fun DrawScope.drawTileCapsAndLeaks(
    type: Byte,
    tileSize: Float,
    isDark: Boolean,
    isWet: Boolean,
    fillProgress: Float,
    isSealedWin: Boolean,
    gatesUnlocked: Boolean,
    leakMask: Int,
    flowPhase: Float,
    pulseAlpha: Float
) {
    val cx = tileSize * 0.5f
    val cy = tileSize * 0.5f
    val center = Offset(cx, cy)

    when (type) {
        PipeBits.TYPE_SOURCE -> {
            val r = tileSize * 0.30f
            drawCircle(
                brush = Brush.radialGradient(listOf(BrassLight, BrassGold, BrassDark)),
                radius = r,
                center = center
            )
            drawCircle(color = BrassDark, radius = r, center = center, style = Stroke(width = 2.dp.toPx()))
            val angleOffset = flowPhase * 6.283185f
            for (k in 0 until 4) {
                val a = angleOffset + k * 1.570796f
                drawLine(
                    color = Color(0xFF3E2707),
                    start = center,
                    end = Offset(cx + cos(a) * r * 0.72f, cy + sin(a) * r * 0.72f),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            drawCircle(color = HydroGlow, radius = r * 0.25f, center = center)
        }

        PipeBits.TYPE_CISTERN -> {
            val r = tileSize * 0.33f
            val cisternFillRatio = if (isWet) ((fillProgress - 0.35f) / 0.65f).coerceIn(0f, 1f) else 0f
            val rimColor = when {
                isWet && cisternFillRatio >= 0.75f && gatesUnlocked && leakMask == 0 -> SealedEmerald
                !gatesUnlocked -> BrassGold
                else -> HydroDeep
            }
            drawCircle(
                color = if (isDark) Color(0xFF0C1D24) else Color(0xFFCDE2E8),
                radius = r,
                center = center
            )
            if (isWet && cisternFillRatio > 0.02f) {
                val fillColor = if (gatesUnlocked) HydroGlow else HydroTurquoise.copy(alpha = 0.45f)
                val targetRadius = r * (if (isSealedWin) 0.86f else 0.72f) * cisternFillRatio
                drawCircle(
                    brush = Brush.radialGradient(listOf(HydroHighlight, fillColor, HydroDeep)),
                    radius = targetRadius.coerceAtLeast(1f),
                    center = center
                )
            }
            drawCircle(color = rimColor, radius = r, center = center, style = Stroke(width = 3.2.dp.toPx()))
            if (!gatesUnlocked) {
                drawCircle(color = BrassLight, radius = r * 0.22f, center = center)
            }
        }

        PipeBits.TYPE_PRESSURE_GATE -> {
            val r = tileSize * 0.23f
            val gatePressurized = isWet && fillProgress >= 0.45f
            val dialBg = if (gatePressurized) SealedEmerald else LeakAmber
            drawCircle(color = BrassDark, radius = r + 2.dp.toPx(), center = center)
            drawCircle(color = dialBg, radius = r, center = center)
            val needleAngle = if (gatePressurized) -0.4f else 2.4f
            drawLine(
                color = Color.White,
                start = center,
                end = Offset(cx + cos(needleAngle) * r * 0.72f, cy + sin(needleAngle) * r * 0.72f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(color = Color.White, radius = r * 0.18f, center = center)
        }
    }

    if (leakMask != 0) {
        val leakColor = LeakCoral.copy(alpha = pulseAlpha)
        val leakR = tileSize * 0.085f
        if ((leakMask and PipeBits.NORTH) != 0) drawCircle(leakColor, leakR, Offset(cx, leakR))
        if ((leakMask and PipeBits.EAST) != 0) drawCircle(leakColor, leakR, Offset(tileSize - leakR, cy))
        if ((leakMask and PipeBits.SOUTH) != 0) drawCircle(leakColor, leakR, Offset(cx, tileSize - leakR))
        if ((leakMask and PipeBits.WEST) != 0) drawCircle(leakColor, leakR, Offset(leakR, cy))
    }
}
