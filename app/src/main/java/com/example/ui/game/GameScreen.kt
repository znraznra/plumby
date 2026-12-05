package com.example.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.audio.FeedbackController
import com.example.engine.GameMode
import com.example.engine.PipeBits
import com.example.engine.Tier
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.BrassGold
import com.example.ui.theme.BrassLight
import com.example.ui.theme.HydroTurquoise
import com.example.ui.theme.LeakAmber
import com.example.ui.theme.LeakCoral
import com.example.ui.theme.SealedEmerald

@Composable
fun GameScreen(
    uiState: GameUiState,
    themeMode: AppThemeMode,
    hapticsEnabled: Boolean,
    soundEnabled: Boolean,
    hintCount: Int,
    canClaimDailyHint: Boolean,
    starsTowardNextHint: Int,
    feedbackController: FeedbackController,
    onBack: () -> Unit,
    onRotateTile: (Int) -> Boolean,
    onSlideTile: (Int, Int) -> Boolean,
    onUndo: () -> Boolean,
    onRestart: () -> Unit,
    onHint: () -> Boolean,
    onClaimDailyHints: () -> Boolean,
    onPlayPracticeBasin: () -> Unit,
    onSetPausedForDialog: (Boolean) -> Unit,
    onSwitchMode: (GameMode) -> Unit,
    onOpenValveNow: () -> Unit,
    onSetSurge: (Boolean) -> Unit,
    onNextLevel: () -> Unit
) {
    BackHandler { onBack() }

    val view = LocalView.current
    var showWonDialog by remember(uiState.levelNumber, uiState.seed) { mutableStateOf(false) }
    var showHintWorkshop by remember(uiState.levelNumber, uiState.seed) { mutableStateOf(false) }
    var lastObservedPhase by remember(uiState.levelNumber, uiState.seed, uiState.mode) {
        mutableStateOf(uiState.phase)
    }
    var lastObservedWetCount by remember(uiState.levelNumber, uiState.seed, uiState.mode) {
        mutableIntStateOf(uiState.flowSummary.wetCount)
    }

    LaunchedEffect(showHintWorkshop) {
        onSetPausedForDialog(showHintWorkshop)
    }

    DisposableEffect(Unit) {
        onDispose {
            feedbackController.stopFlowSound()
        }
    }

    LaunchedEffect(soundEnabled) {
        if (!soundEnabled) {
            feedbackController.stopFlowSound()
        }
    }

    LaunchedEffect(uiState.phase, uiState.flowSummary.wetCount, uiState.levelNumber, uiState.seed, uiState.mode) {
        val prevPhase = lastObservedPhase
        val prevWet = lastObservedWetCount
        lastObservedPhase = uiState.phase
        lastObservedWetCount = uiState.flowSummary.wetCount

        if (uiState.mode == GameMode.LIVE_FLOW &&
            prevPhase == PlayPhase.PREP_COUNTDOWN &&
            uiState.phase == PlayPhase.ACTIVE_FLOW
        ) {
            feedbackController.onFlowStarted(soundEnabled, hapticsEnabled, view)
        } else if (uiState.mode == GameMode.BLUEPRINT &&
            uiState.phase == PlayPhase.ACTIVE_FLOW &&
            prevWet <= 1 &&
            uiState.flowSummary.wetCount > 1
        ) {
            feedbackController.onFlowStarted(soundEnabled, hapticsEnabled = false, view = view, volume = 0.58f)
        }

        if (uiState.phase == PlayPhase.PREP_COUNTDOWN) {
            feedbackController.stopFlowSound()
        }
    }

    LaunchedEffect(uiState.phase, uiState.levelNumber, uiState.seed) {
        if (uiState.phase == PlayPhase.WON) {
            feedbackController.onLevelCompleted(soundEnabled, hapticsEnabled, view)
            kotlinx.coroutines.delay(1150L)
            showWonDialog = true
        } else {
            showWonDialog = false
            if (uiState.phase == PlayPhase.SPILLED) {
                feedbackController.onSpilled(soundEnabled, hapticsEnabled, view)
            }
        }
    }

    fun playRotateFeedback() {
        feedbackController.onPipeRotated(soundEnabled, hapticsEnabled, view)
    }

    fun playSlideFeedback() {
        feedbackController.onPipeSlid(soundEnabled, hapticsEnabled, view)
    }

    fun playUiFeedback() {
        feedbackController.onUiClick(soundEnabled, hapticsEnabled, view)
    }

    fun handleBoardRotate(idx: Int) {
        if (onRotateTile(idx)) {
            playRotateFeedback()
        } else if (uiState.types.getOrElse(idx) { PipeBits.TYPE_EMPTY } != PipeBits.TYPE_EMPTY) {
            feedbackController.onPipeBlocked(hapticsEnabled, view)
        }
    }

    fun handleBoardSlide(from: Int, to: Int) {
        if (onSlideTile(from, to)) {
            playSlideFeedback()
        }
    }

    fun handleBoardGrab() {
        feedbackController.onPipeGrabbed(hapticsEnabled, view)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            val isWide = maxWidth >= 700.dp && maxWidth > maxHeight

            if (isWide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        PlumbyBoardCanvas(
                            uiState = uiState,
                            themeMode = themeMode,
                            onRotateTile = ::handleBoardRotate,
                            onSlideTile = ::handleBoardSlide,
                            onTileGrabbed = ::handleBoardGrab,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Column(
                        modifier = Modifier
                            .width(320.dp)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            GameTopHud(
                                uiState = uiState,
                                onBack = onBack,
                                onUndo = { if (onUndo()) playRotateFeedback() },
                                onRestart = {
                                    playUiFeedback()
                                    onRestart()
                                }
                            )
                            LiveFlowStatusStrip(
                                uiState = uiState,
                                onOpenValveNow = onOpenValveNow,
                                onSetSurge = { active ->
                                    if (active) feedbackController.onUiClick(soundEnabled, hapticsEnabled, view)
                                    onSetSurge(active)
                                }
                            )
                            TelemetryStrip(uiState = uiState)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActiveHintBanner(hint = uiState.hint)
                            BottomActionBar(
                                uiState = uiState,
                                hintCount = hintCount,
                                onHint = {
                                    if (hintCount <= 0) {
                                        playUiFeedback()
                                        showHintWorkshop = true
                                    } else if (onHint()) {
                                        playUiFeedback()
                                    }
                                },
                                onOpenHintWorkshop = {
                                    playUiFeedback()
                                    showHintWorkshop = true
                                },
                                onSwitchMode = {
                                    playUiFeedback()
                                    val next = if (uiState.mode == GameMode.LIVE_FLOW) GameMode.BLUEPRINT else GameMode.LIVE_FLOW
                                    onSwitchMode(next)
                                }
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GameTopHud(
                            uiState = uiState,
                            onBack = onBack,
                            onUndo = { if (onUndo()) playRotateFeedback() },
                            onRestart = {
                                playUiFeedback()
                                onRestart()
                            }
                        )
                        LiveFlowStatusStrip(
                            uiState = uiState,
                            onOpenValveNow = onOpenValveNow,
                            onSetSurge = { active ->
                                if (active) feedbackController.onUiClick(soundEnabled, hapticsEnabled, view)
                                onSetSurge(active)
                            }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        PlumbyBoardCanvas(
                            uiState = uiState,
                            themeMode = themeMode,
                            onRotateTile = ::handleBoardRotate,
                            onSlideTile = ::handleBoardSlide,
                            onTileGrabbed = ::handleBoardGrab,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryStrip(uiState = uiState)
                        ActiveHintBanner(hint = uiState.hint)
                        BottomActionBar(
                            uiState = uiState,
                            hintCount = hintCount,
                            onHint = {
                                if (hintCount <= 0) {
                                    playUiFeedback()
                                    showHintWorkshop = true
                                } else if (onHint()) {
                                    playUiFeedback()
                                }
                            },
                            onOpenHintWorkshop = {
                                playUiFeedback()
                                showHintWorkshop = true
                            },
                            onSwitchMode = {
                                playUiFeedback()
                                val next = if (uiState.mode == GameMode.LIVE_FLOW) GameMode.BLUEPRINT else GameMode.LIVE_FLOW
                                onSwitchMode(next)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showHintWorkshop) {
        HintWorkshopDialog(
            hintCount = hintCount,
            canClaimDaily = canClaimDailyHint,
            starsTowardNextHint = starsTowardNextHint,
            onClaimDaily = {
                if (onClaimDailyHints()) playSlideFeedback()
            },
            onPlayPracticeBasin = {
                showHintWorkshop = false
                onPlayPracticeBasin()
            },
            onDismiss = { showHintWorkshop = false }
        )
    } else if (uiState.phase == PlayPhase.WON && showWonDialog) {
        StageWonDialog(
            uiState = uiState,
            onReplay = {
                showWonDialog = false
                onRestart()
            },
            onNextLevel = {
                showWonDialog = false
                onNextLevel()
            },
            onBackToMenu = onBack
        )
    } else if (uiState.phase == PlayPhase.SPILLED) {
        StageSpilledDialog(
            uiState = uiState,
            onRetry = onRestart,
            onSwitchBlueprint = { onSwitchMode(GameMode.BLUEPRINT) },
            onBackToMenu = onBack
        )
    }
}

@Composable
private fun GameTopHud(
    uiState: GameUiState,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRestart: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("game_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to stages"
                )
            }
            Column {
                Text(
                    text = if (uiState.isCustomSeed) "Random Basin" else "Stage ${uiState.levelNumber}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${uiState.tier.title} · ${uiState.gridSize}×${uiState.gridSize}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MoveCounter(
                moves = uiState.moves,
                parMoves = uiState.parMoves
            )

            IconButton(
                onClick = onUndo,
                enabled = uiState.canUndo && uiState.phase != PlayPhase.WON && uiState.phase != PlayPhase.SPILLED,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("undo_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "Undo last move"
                )
            }

            IconButton(
                onClick = onRestart,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("restart_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Reset basin"
                )
            }
        }
    }
}

@Composable
private fun LiveFlowStatusStrip(
    uiState: GameUiState,
    onOpenValveNow: () -> Unit,
    onSetSurge: (Boolean) -> Unit
) {
    if (uiState.mode != GameMode.LIVE_FLOW) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.GridView,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Blueprint Mode · Tap to rotate · Drag corner-bracket tiles",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        return
    }

    val isPrep = uiState.phase == PlayPhase.PREP_COUNTDOWN
    val hasWarning = uiState.flowSummary.frontierWarningCount > 0

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = when {
            hasWarning -> LeakCoral.copy(alpha = 0.14f)
            isPrep -> BrassGold.copy(alpha = 0.14f)
            else -> HydroTurquoise.copy(alpha = 0.12f)
        },
        border = BorderStroke(
            1.dp,
            when {
                hasWarning -> LeakCoral.copy(alpha = 0.6f)
                isPrep -> BrassGold.copy(alpha = 0.55f)
                else -> HydroTurquoise.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (isPrep) {
                    val secs = (uiState.prepRemainingMs / 1000f)
                    Text(
                        text = "VALVE OPENING IN ${"%.1f".format(secs)}s",
                        style = MaterialTheme.typography.labelMedium,
                        color = BrassGold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { 1f - (uiState.prepRemainingMs / 4000f).coerceIn(0f, 1f) },
                        color = BrassGold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                    )
                } else {
                    Text(
                        text = if (hasWarning) {
                            "LEAK ALERT AT FRONT! SEAL OPEN PIPE!"
                        } else if (uiState.isSurgeActive) {
                            "FAST-FLOW SURGE ACTIVE · DEPTH ${uiState.flowRadius}"
                        } else {
                            "CANAL FLOWING · DEPTH ${uiState.flowRadius}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasWarning) LeakCoral else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            if (isPrep) {
                FilledTonalButton(
                    onClick = onOpenValveNow,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("open_valve_button")
                ) {
                    Text("Open Now", style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (uiState.isSurgeActive) HydroTurquoise else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("fast_flow_surge_button")
                        .pointerInput(uiState.phase) {
                            if (uiState.phase != PlayPhase.ACTIVE_FLOW) return@pointerInput
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                onSetSurge(true)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    if (ev.changes.none { it.pressed }) break
                                }
                                onSetSurge(false)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FastForward,
                            contentDescription = "Hold for Fast-Flow Surge",
                            tint = if (uiState.isSurgeActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Surge",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (uiState.isSurgeActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryStrip(uiState: GameUiState) {
    val summary = uiState.flowSummary
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TelemetryChip(
            label = "CISTERNS ${summary.wetCisterns}/${summary.totalCisterns}",
            highlightColor = if (summary.wetCisterns == summary.totalCisterns) SealedEmerald else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
        )
        if (summary.totalGates > 0) {
            TelemetryChip(
                label = "GATES ${summary.pressurizedGates}/${summary.totalGates}",
                highlightColor = if (summary.gatesUnlocked) SealedEmerald else LeakAmber,
                modifier = Modifier.weight(1f)
            )
        }
        TelemetryChip(
            label = "LEAKS ${summary.leakCount}",
            highlightColor = if (summary.leakCount == 0) SealedEmerald else LeakCoral,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun TelemetryChip(
    label: String,
    highlightColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = highlightColor.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, highlightColor.copy(alpha = 0.4f)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier.padding(vertical = 7.dp, horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = highlightColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ActiveHintBanner(hint: HintSuggestion?) {
    AnimatedVisibility(
        visible = hint != null,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        if (hint != null) {
            val message = when {
                hint.slideTargetCell != -1 -> "Hint: Slide highlighted track tile into the glowing slot"
                hint.rotationsNeeded > 1 -> "Hint: Tap highlighted tile ${hint.rotationsNeeded}× clockwise for optimal seal"
                else -> "Hint: Tap highlighted tile 1× clockwise for optimal seal"
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = BrassGold.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, BrassGold.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("active_hint_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lightbulb,
                        contentDescription = null,
                        tint = BrassGold,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomActionBar(
    uiState: GameUiState,
    hintCount: Int,
    onHint: () -> Unit,
    onOpenHintWorkshop: () -> Unit,
    onSwitchMode: () -> Unit
) {
    val isRecharging = uiState.hintCooldownRemainingMs > 0L
    val isActiveStage = uiState.phase != PlayPhase.WON && uiState.phase != PlayPhase.SPILLED
    val canPressHintButton = isActiveStage && (hintCount <= 0 || (!isRecharging && uiState.hint == null))
    val totalCooldown = uiState.hintCooldownTotalMs.coerceAtLeast(1L)
    val rechargeFraction = if (isRecharging) {
        (1f - uiState.hintCooldownRemainingMs.toFloat() / totalCooldown).coerceIn(0f, 1f)
    } else {
        1f
    }
    val secsLeft = ((uiState.hintCooldownRemainingMs + 999L) / 1000L).toInt()

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = onHint,
            enabled = canPressHintButton,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("hint_button")
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                if (isRecharging && hintCount > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(rechargeFraction)
                            .align(Alignment.CenterStart)
                            .background(BrassGold.copy(alpha = 0.16f))
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 10.dp)
                ) {
                    Icon(
                        imageVector = if (isRecharging && hintCount > 0) Icons.Rounded.HourglassTop else Icons.Rounded.Lightbulb,
                        contentDescription = null,
                        tint = if (isRecharging || hintCount <= 0) MaterialTheme.colorScheme.onSurfaceVariant else BrassGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            hintCount <= 0 -> "Get Hints (0)"
                            isRecharging -> "Hint (${secsLeft}s)"
                            uiState.hint != null -> "Hint Active"
                            else -> "Hint · $hintCount"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        IconButton(
            onClick = onOpenHintWorkshop,
            enabled = isActiveStage,
            modifier = Modifier
                .size(48.dp)
                .testTag("earn_hints_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Earn more hints",
                tint = BrassGold
            )
        }

        FilledTonalButton(
            onClick = onSwitchMode,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("switch_mode_button")
        ) {
            Icon(
                imageVector = if (uiState.mode == GameMode.LIVE_FLOW) Icons.Rounded.GridView else Icons.Rounded.Bolt,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (uiState.mode == GameMode.LIVE_FLOW) "Blueprint" else "Live-Flow",
                maxLines = 1
            )
        }
    }
}

@Composable
private fun StageWonDialog(
    uiState: GameUiState,
    onReplay: () -> Unit,
    onNextLevel: () -> Unit,
    onBackToMenu: () -> Unit
) {
    Dialog(onDismissRequest = onBackToMenu) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = SealedEmerald,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = "Basin 100% Sealed!",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in 1..3) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            tint = if (s <= uiState.starsEarned) BrassLight else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                if (uiState.hintsEarnedOnWin > 0) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = BrassGold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, BrassGold.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lightbulb,
                                contentDescription = null,
                                tint = BrassGold,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "+${uiState.hintsEarnedOnWin} ${if (uiState.hintsEarnedOnWin == 1) "Hint" else "Hints"} Earned!",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = BrassGold
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("MOVES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${uiState.moves}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("PAR", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${uiState.parMoves}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("TIME", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${uiState.elapsedSeconds}s", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }

                Button(
                    onClick = onNextLevel,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("next_stage_button")
                ) {
                    Text(
                        text = if (uiState.isCustomSeed) "Next Random Basin"
                        else if (uiState.levelNumber < Tier.TOTAL_CAMPAIGN_LEVELS) "Next Stage (${uiState.levelNumber + 1})"
                        else "Back to Campaign"
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onReplay,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Replay")
                    }
                    OutlinedButton(
                        onClick = onBackToMenu,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Menu")
                    }
                }
            }
        }
    }
}

@Composable
private fun StageSpilledDialog(
    uiState: GameUiState,
    onRetry: () -> Unit,
    onSwitchBlueprint: () -> Unit,
    onBackToMenu: () -> Unit
) {
    val spillIdx = uiState.flowSummary.spillCellIndex
    val n = uiState.gridSize.coerceAtLeast(1)
    val spillRow = if (spillIdx >= 0) (spillIdx / n) + 1 else 1
    val spillCol = if (spillIdx >= 0) (spillIdx % n) + 1 else 1

    Dialog(onDismissRequest = onRetry) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = LeakCoral,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = "Pipe Overflow!",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "An open pipe end at Row $spillRow, Col $spillCol leaked water into the basin before it was sealed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = LeakCoral),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("retry_spill_button")
                ) {
                    Text("Retry Stage")
                }

                OutlinedButton(
                    onClick = onSwitchBlueprint,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Practice in Blueprint Mode")
                }

                OutlinedButton(
                    onClick = onBackToMenu,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Back to Stages")
                }
            }
        }
    }
}
