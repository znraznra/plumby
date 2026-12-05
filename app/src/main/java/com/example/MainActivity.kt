package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.audio.FeedbackController
import com.example.data.ProgressRepository
import com.example.engine.Tier
import com.example.ui.game.GameScreen
import com.example.ui.game.GameViewModel
import com.example.ui.game.ValveShutTransitionOverlay
import com.example.ui.home.HomeScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.PlumbyTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class AppRoute {
    HOME,
    GAME,
    SETTINGS
}

class MainActivity : ComponentActivity() {
    private lateinit var feedbackController: FeedbackController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = ProgressRepository(applicationContext)
        feedbackController = FeedbackController(applicationContext)
        setContent {
            PlumbyApp(
                repository = repository,
                feedbackController = feedbackController
            )
        }
    }

    override fun onDestroy() {
        if (::feedbackController.isInitialized) {
            feedbackController.release()
        }
        super.onDestroy()
    }
}

@Composable
private fun PlumbyApp(
    repository: ProgressRepository,
    feedbackController: FeedbackController
) {
    val progress by repository.state.collectAsStateWithLifecycle()
    val gameViewModel: GameViewModel = viewModel(
        factory = remember(repository) {
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return GameViewModel(repository) as T
                }
            }
        }
    )
    val gameUiState by gameViewModel.uiState.collectAsStateWithLifecycle()

    var route by rememberSaveable { mutableStateOf(AppRoute.HOME) }
    var activeMode by rememberSaveable { mutableStateOf(progress.settings.defaultMode) }
    var didInitialDataStoreSync by rememberSaveable { mutableStateOf(false) }

    val transitionScope = rememberCoroutineScope()
    val valveClosure = remember { Animatable(0f) }
    var isValveClosingPhase by remember { mutableStateOf(true) }
    var isValveTransitionRunning by remember { mutableStateOf(false) }
    var valveStatusLabel by remember { mutableStateOf("CLOSING MAIN VALVE") }

    fun launchValveTransition(
        closingText: String,
        openingText: String,
        onMidpointSwap: () -> Unit
    ) {
        if (isValveTransitionRunning) return
        isValveTransitionRunning = true
        transitionScope.launch {
            isValveClosingPhase = true
            valveStatusLabel = closingText
            feedbackController.onValveShut(
                soundEnabled = progress.settings.soundEffectsEnabled,
                hapticsEnabled = progress.settings.hapticsEnabled
            )
            valveClosure.snapTo(0f)
            valveClosure.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 310, easing = FastOutSlowInEasing)
            )
            onMidpointSwap()
            isValveClosingPhase = false
            valveStatusLabel = openingText
            delay(110L)
            valveClosure.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing)
            )
            isValveTransitionRunning = false
        }
    }

    LaunchedEffect(progress.isLoaded) {
        if (progress.isLoaded && !didInitialDataStoreSync) {
            didInitialDataStoreSync = true
            activeMode = progress.settings.defaultMode
            val saved = progress.savedSession
            if (saved != null && saved.resumeOnLaunch) {
                activeMode = saved.mode
                gameViewModel.resumeSavedSession(saved)
                route = AppRoute.GAME
            }
        }
    }

    PlumbyTheme(themeMode = progress.settings.themeMode) {
        if (!progress.isLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
            return@PlumbyTheme
        }

        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = route,
                transitionSpec = {
                    fadeIn(animationSpec = tween(240)) togetherWith fadeOut(animationSpec = tween(200))
                },
                label = "plumby_route_fade"
            ) { currentRoute ->
                when (currentRoute) {
                    AppRoute.HOME -> {
                        HomeScreen(
                            progress = progress,
                            selectedMode = activeMode,
                            onSelectMode = { mode ->
                                activeMode = mode
                                repository.updateSettings { it.copy(defaultMode = mode) }
                            },
                            onPlayLevel = { levelNum ->
                                gameViewModel.startLevel(levelNum, activeMode)
                                route = AppRoute.GAME
                            },
                            onPlayRandomSeed = { seed ->
                                gameViewModel.startLevel(0, activeMode, customSeed = seed)
                                route = AppRoute.GAME
                            },
                            onResumeSession = { saved ->
                                activeMode = saved.mode
                                gameViewModel.resumeSavedSession(saved)
                                route = AppRoute.GAME
                            },
                            onDiscardSession = repository::clearActiveSession,
                            onClaimDailyHints = { repository.claimDailyHintBonus() },
                            onOpenSettings = {
                                route = AppRoute.SETTINGS
                            }
                        )
                    }

                    AppRoute.GAME -> {
                        GameScreen(
                            uiState = gameUiState,
                            themeMode = progress.settings.themeMode,
                            hapticsEnabled = progress.settings.hapticsEnabled,
                            soundEnabled = progress.settings.soundEffectsEnabled,
                            hintCount = progress.hintCount,
                            canClaimDailyHint = progress.canClaimDailyHint,
                            starsTowardNextHint = progress.starsTowardNextHint,
                            feedbackController = feedbackController,
                            onBack = {
                                gameViewModel.pauseToMenu()
                                route = AppRoute.HOME
                            },
                            onRotateTile = gameViewModel::rotateTile,
                            onSlideTile = gameViewModel::slideTile,
                            onUndo = gameViewModel::undoLastMove,
                            onRestart = gameViewModel::restartStage,
                            onHint = gameViewModel::showHint,
                            onClaimDailyHints = { repository.claimDailyHintBonus() },
                            onPlayPracticeBasin = {
                                val practiceSeed = abs(System.nanoTime() xor 0x6D2B79F5L)
                                gameViewModel.startLevel(0, activeMode, customSeed = practiceSeed)
                            },
                            onSetPausedForDialog = gameViewModel::setPausedForDialog,
                            onSwitchMode = { nextMode ->
                                activeMode = nextMode
                                gameViewModel.switchMode(nextMode)
                            },
                            onOpenValveNow = gameViewModel::openValveNow,
                            onSetSurge = gameViewModel::setSurge,
                            onNextLevel = {
                                if (gameUiState.isCustomSeed) {
                                    val nextSeed = abs(System.nanoTime() xor gameUiState.seed xor 0x3C6EF372FE94F82AL)
                                    launchValveTransition(
                                        closingText = "VALVE SHUT · BASIN SEALED",
                                        openingText = "OPENING NEXT RANDOM BASIN"
                                    ) {
                                        gameViewModel.startLevel(0, activeMode, customSeed = nextSeed)
                                    }
                                } else if (gameUiState.levelNumber < Tier.TOTAL_CAMPAIGN_LEVELS) {
                                    val curNum = gameUiState.levelNumber
                                    val nextNum = curNum + 1
                                    launchValveTransition(
                                        closingText = "VALVE SHUT · STAGE $curNum SEALED",
                                        openingText = "OPENING STAGE $nextNum"
                                    ) {
                                        gameViewModel.startLevel(nextNum, activeMode)
                                    }
                                } else {
                                    launchValveTransition(
                                        closingText = "VALVE SHUT · CAMPAIGN COMPLETE",
                                        openingText = "RETURNING TO BASINS"
                                    ) {
                                        route = AppRoute.HOME
                                    }
                                }
                            }
                        )
                    }

                    AppRoute.SETTINGS -> {
                        SettingsScreen(
                            settings = progress.settings,
                            onBack = { route = AppRoute.HOME },
                            onUpdateSettings = repository::updateSettings,
                            onResetProgress = repository::resetProgress
                        )
                    }
                }
            }

            if (isValveTransitionRunning || valveClosure.value > 0.005f) {
                ValveShutTransitionOverlay(
                    closureProgress = valveClosure.value,
                    isClosingPhase = isValveClosingPhase,
                    statusLabel = valveStatusLabel
                )
            }
        }
    }
}
