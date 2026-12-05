package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.engine.GameMode
import com.example.engine.Tier
import com.example.ui.game.PlayPhase
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

private val Context.plumbyDataStore: DataStore<Preferences> by preferencesDataStore(name = "plumby_progress")

data class LevelRecord(
    val levelNumber: Int,
    val stars: Int = 0,
    val bestMoves: Int = 0,
    val bestTimeSeconds: Int = 0
)

data class PlayerSettings(
    val defaultMode: GameMode = GameMode.LIVE_FLOW,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val hapticsEnabled: Boolean = true,
    val soundEffectsEnabled: Boolean = true,
    val unlockAllSandbox: Boolean = false
)

data class SavedLevelSession(
    val levelNumber: Int,
    val seed: Long,
    val isCustomSeed: Boolean,
    val mode: GameMode,
    val gridSize: Int,
    val moves: Int,
    val elapsedSeconds: Int,
    val flowRadius: Int,
    val prepRemainingMs: Long,
    val phase: PlayPhase,
    val types: ByteArray,
    val masks: ByteArray,
    val flags: ByteArray,
    val undoStack: IntArray,
    val resumeOnLaunch: Boolean,
    val hintCooldownRemainingMs: Long = 0L
)

data class ProgressSnapshot(
    val isLoaded: Boolean = false,
    val highestUnlockedLevel: Int = 1,
    val records: Map<Int, LevelRecord> = emptyMap(),
    val totalStars: Int = 0,
    val completedCount: Int = 0,
    val hintCount: Int = ProgressRepository.DEFAULT_STARTING_HINTS,
    val claimedStarMilestones: Int = 0,
    val lastDailyHintDay: Long = -1L,
    val settings: PlayerSettings = PlayerSettings(),
    val savedSession: SavedLevelSession? = null
) {
    val canClaimDailyHint: Boolean
        get() = lastDailyHintDay != ProgressRepository.currentEpochDay()

    val starsTowardNextHint: Int
        get() = totalStars % ProgressRepository.STARS_PER_HINT_MILESTONE
}

class ProgressRepository(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(context: Context) : this(context.applicationContext.plumbyDataStore)

    private val _state = MutableStateFlow(ProgressSnapshot())
    val state: StateFlow<ProgressSnapshot> = _state.asStateFlow()

    private val pendingWrites = java.util.concurrent.atomic.AtomicInteger(0)
    private val writeChannel = Channel<suspend (MutablePreferences) -> Unit>(Channel.UNLIMITED)

    init {
        dataStore.data
            .catch { err ->
                if (err is IOException) emit(emptyPreferences()) else throw err
            }
            .onEach { prefs ->
                val decoded = decodeSnapshot(prefs)
                _state.update { cur ->
                    if (pendingWrites.get() == 0) {
                        decoded
                    } else if (!cur.isLoaded) {
                        cur.copy(isLoaded = true)
                    } else {
                        cur
                    }
                }
            }
            .launchIn(scope)

        scope.launch {
            for (mutation in writeChannel) {
                try {
                    dataStore.edit { prefs ->
                        mutation(prefs)
                    }
                } finally {
                    pendingWrites.decrementAndGet()
                }
            }
        }
    }

    private fun enqueueEdit(mutation: suspend (MutablePreferences) -> Unit) {
        pendingWrites.incrementAndGet()
        if (!writeChannel.trySend(mutation).isSuccess) {
            pendingWrites.decrementAndGet()
        }
    }

    private fun decodeSnapshot(prefs: Preferences): ProgressSnapshot {
        val highest = (prefs[KEY_HIGHEST_UNLOCKED] ?: 1).coerceIn(1, Tier.TOTAL_CAMPAIGN_LEVELS)
        val records = HashMap<Int, LevelRecord>()
        var totalStars = 0

        val packedAll = prefs[KEY_RECORDS_BLOB]
        if (!packedAll.isNullOrEmpty()) {
            val entries = packedAll.split(';')
            for (entry in entries) {
                if (entry.isEmpty()) continue
                val parts = entry.split(',')
                if (parts.size == 4) {
                    val lvl = parts[0].toIntOrNull() ?: continue
                    val stars = (parts[1].toIntOrNull() ?: 0).coerceIn(0, 3)
                    val moves = parts[2].toIntOrNull() ?: 0
                    val time = parts[3].toIntOrNull() ?: 0
                    if (stars > 0) {
                        records[lvl] = LevelRecord(lvl, stars, moves, time)
                        totalStars += stars
                    }
                }
            }
        }

        val modeName = prefs[KEY_DEFAULT_MODE] ?: GameMode.LIVE_FLOW.name
        val defaultMode = runCatching { GameMode.valueOf(modeName) }.getOrDefault(GameMode.LIVE_FLOW)

        val themeName = prefs[KEY_THEME_MODE] ?: AppThemeMode.SYSTEM.name
        val themeMode = runCatching { AppThemeMode.valueOf(themeName) }.getOrDefault(AppThemeMode.SYSTEM)

        val settings = PlayerSettings(
            defaultMode = defaultMode,
            themeMode = themeMode,
            hapticsEnabled = prefs[KEY_HAPTICS] ?: true,
            soundEffectsEnabled = prefs[KEY_SOUND] ?: true,
            unlockAllSandbox = prefs[KEY_UNLOCK_ALL] ?: false
        )

        val session = prefs[KEY_ACTIVE_SESSION]?.let(::decodeSession)
        val hintCount = (prefs[KEY_HINT_COUNT] ?: DEFAULT_STARTING_HINTS).coerceIn(0, MAX_HINT_COUNT)
        val starMilestones = (prefs[KEY_STAR_MILESTONES] ?: (totalStars / STARS_PER_HINT_MILESTONE)).coerceAtLeast(0)
        val lastDailyHintDay = prefs[KEY_LAST_DAILY_HINT_DAY] ?: -1L

        return ProgressSnapshot(
            isLoaded = true,
            highestUnlockedLevel = highest,
            records = records,
            totalStars = totalStars,
            completedCount = records.size,
            hintCount = hintCount,
            claimedStarMilestones = starMilestones,
            lastDailyHintDay = lastDailyHintDay,
            settings = settings,
            savedSession = session
        )
    }

    fun recordCompletion(levelNumber: Int, starsEarned: Int, moves: Int, elapsedSeconds: Int): Int {
        var hintsEarnedNow = 0
        _state.update { current ->
            val mutable = current.records.toMutableMap()
            var nextUnlocked = current.highestUnlockedLevel
            var nextMilestones = current.claimedStarMilestones
            val clampedStars = starsEarned.coerceIn(1, 3)

            if (levelNumber > 0) {
                val prev = mutable[levelNumber]
                val bestStars = maxOf(prev?.stars ?: 0, clampedStars)
                val bestMoves = if (prev == null || prev.bestMoves == 0) moves else minOf(prev.bestMoves, moves)
                val bestTime = if (prev == null || prev.bestTimeSeconds == 0) elapsedSeconds else minOf(prev.bestTimeSeconds, elapsedSeconds)

                mutable[levelNumber] = LevelRecord(
                    levelNumber = levelNumber,
                    stars = bestStars,
                    bestMoves = bestMoves,
                    bestTimeSeconds = bestTime
                )
                nextUnlocked = maxOf(
                    current.highestUnlockedLevel,
                    (levelNumber + 1).coerceAtMost(Tier.TOTAL_CAMPAIGN_LEVELS)
                )
            }

            val totalStars = mutable.values.sumOf { it.stars }
            val totalMilestones = totalStars / STARS_PER_HINT_MILESTONE
            if (levelNumber > 0 && totalMilestones > nextMilestones) {
                hintsEarnedNow = totalMilestones - nextMilestones
                nextMilestones = totalMilestones
            } else if (levelNumber == 0) {
                // Random Practice Basins reward +1 hint (+2 for 3-star Par clears)
                hintsEarnedNow = if (clampedStars >= 3) 2 else 1
            }

            val nextHints = (current.hintCount + hintsEarnedNow).coerceIn(0, MAX_HINT_COUNT)
            val packed = encodeRecords(mutable)

            enqueueEdit { prefs ->
                prefs[KEY_HIGHEST_UNLOCKED] = nextUnlocked
                prefs[KEY_RECORDS_BLOB] = packed
                prefs[KEY_HINT_COUNT] = nextHints
                prefs[KEY_STAR_MILESTONES] = nextMilestones
                prefs.remove(KEY_ACTIVE_SESSION)
            }

            current.copy(
                highestUnlockedLevel = nextUnlocked,
                records = mutable,
                totalStars = totalStars,
                completedCount = mutable.size,
                hintCount = nextHints,
                claimedStarMilestones = nextMilestones,
                savedSession = null
            )
        }
        return hintsEarnedNow
    }

    fun consumeHint(): Boolean {
        var consumed = false
        _state.update { current ->
            if (current.hintCount <= 0) {
                current
            } else {
                consumed = true
                val nextHints = current.hintCount - 1
                enqueueEdit { prefs ->
                    prefs[KEY_HINT_COUNT] = nextHints
                }
                current.copy(hintCount = nextHints)
            }
        }
        return consumed
    }

    fun addHints(amount: Int) {
        if (amount <= 0) return
        _state.update { current ->
            val nextHints = (current.hintCount + amount).coerceIn(0, MAX_HINT_COUNT)
            enqueueEdit { prefs ->
                prefs[KEY_HINT_COUNT] = nextHints
            }
            current.copy(hintCount = nextHints)
        }
    }

    fun claimDailyHintBonus(todayEpochDay: Long = currentEpochDay()): Boolean {
        var claimed = false
        _state.update { current ->
            if (current.lastDailyHintDay == todayEpochDay) {
                current
            } else {
                claimed = true
                val nextHints = (current.hintCount + DAILY_HINT_BONUS).coerceIn(0, MAX_HINT_COUNT)
                enqueueEdit { prefs ->
                    prefs[KEY_HINT_COUNT] = nextHints
                    prefs[KEY_LAST_DAILY_HINT_DAY] = todayEpochDay
                }
                current.copy(
                    hintCount = nextHints,
                    lastDailyHintDay = todayEpochDay
                )
            }
        }
        return claimed
    }

    fun saveActiveSession(session: SavedLevelSession) {
        val encoded = encodeSession(session)
        _state.update { it.copy(savedSession = session) }
        enqueueEdit { prefs ->
            prefs[KEY_ACTIVE_SESSION] = encoded
        }
    }

    fun setResumeOnLaunch(resume: Boolean) {
        val curSession = _state.value.savedSession ?: return
        if (curSession.resumeOnLaunch == resume) return
        val updated = curSession.copy(resumeOnLaunch = resume)
        saveActiveSession(updated)
    }

    fun clearActiveSession() {
        _state.update { it.copy(savedSession = null) }
        enqueueEdit { prefs ->
            prefs.remove(KEY_ACTIVE_SESSION)
        }
    }

    fun updateSettings(transform: (PlayerSettings) -> PlayerSettings) {
        _state.update { current ->
            val updated = transform(current.settings)
            enqueueEdit { prefs ->
                prefs[KEY_DEFAULT_MODE] = updated.defaultMode.name
                prefs[KEY_THEME_MODE] = updated.themeMode.name
                prefs[KEY_HAPTICS] = updated.hapticsEnabled
                prefs[KEY_SOUND] = updated.soundEffectsEnabled
                prefs[KEY_UNLOCK_ALL] = updated.unlockAllSandbox
            }
            current.copy(settings = updated)
        }
    }

    fun resetProgress() {
        _state.update { current ->
            current.copy(
                highestUnlockedLevel = 1,
                records = emptyMap(),
                totalStars = 0,
                completedCount = 0,
                hintCount = DEFAULT_STARTING_HINTS,
                claimedStarMilestones = 0,
                lastDailyHintDay = -1L,
                savedSession = null
            )
        }
        enqueueEdit { prefs ->
            prefs.remove(KEY_HIGHEST_UNLOCKED)
            prefs.remove(KEY_RECORDS_BLOB)
            prefs.remove(KEY_ACTIVE_SESSION)
            prefs.remove(KEY_HINT_COUNT)
            prefs.remove(KEY_STAR_MILESTONES)
            prefs.remove(KEY_LAST_DAILY_HINT_DAY)
        }
    }

    private fun encodeRecords(records: Map<Int, LevelRecord>): String {
        val sb = StringBuilder(records.size * 14)
        for (rec in records.values) {
            if (sb.isNotEmpty()) sb.append(';')
            sb.append(rec.levelNumber).append(',')
                .append(rec.stars).append(',')
                .append(rec.bestMoves).append(',')
                .append(rec.bestTimeSeconds)
        }
        return sb.toString()
    }

    companion object {
        const val DEFAULT_STARTING_HINTS = 3
        const val MAX_HINT_COUNT = 99
        const val STARS_PER_HINT_MILESTONE = 3
        const val DAILY_HINT_BONUS = 2

        fun currentEpochDay(): Long = System.currentTimeMillis() / 86_400_000L

        private val KEY_HIGHEST_UNLOCKED = intPreferencesKey("highest_unlocked_level")
        private val KEY_RECORDS_BLOB = stringPreferencesKey("records_blob")
        private val KEY_DEFAULT_MODE = stringPreferencesKey("default_mode")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_HAPTICS = booleanPreferencesKey("haptics")
        private val KEY_SOUND = booleanPreferencesKey("sound_fx")
        private val KEY_UNLOCK_ALL = booleanPreferencesKey("unlock_all")
        private val KEY_ACTIVE_SESSION = stringPreferencesKey("active_level_session")
        private val KEY_HINT_COUNT = intPreferencesKey("hint_count")
        private val KEY_STAR_MILESTONES = intPreferencesKey("claimed_star_milestones")
        private val KEY_LAST_DAILY_HINT_DAY = longPreferencesKey("last_daily_hint_day")

        internal fun encodeSession(s: SavedLevelSession): String {
            return buildString(256) {
                append(s.levelNumber).append('|')
                append(s.seed).append('|')
                append(if (s.isCustomSeed) 1 else 0).append('|')
                append(s.mode.name).append('|')
                append(s.gridSize).append('|')
                append(s.moves).append('|')
                append(s.elapsedSeconds).append('|')
                append(s.flowRadius).append('|')
                append(s.prepRemainingMs).append('|')
                append(s.phase.name).append('|')
                append(if (s.resumeOnLaunch) 1 else 0).append('|')
                appendBytesHex(s.types).append('|')
                appendBytesHex(s.masks).append('|')
                appendBytesHex(s.flags).append('|')
                for (i in s.undoStack.indices) {
                    if (i > 0) append(',')
                    append(s.undoStack[i])
                }
                append('|').append(s.hintCooldownRemainingMs)
            }
        }

        internal fun decodeSession(raw: String): SavedLevelSession? {
            if (raw.isEmpty()) return null
            val parts = raw.split('|')
            if (parts.size < 14) return null
            val levelNumber = parts[0].toIntOrNull() ?: return null
            val seed = parts[1].toLongOrNull() ?: return null
            val isCustom = parts[2] == "1"
            val mode = runCatching { GameMode.valueOf(parts[3]) }.getOrNull() ?: return null
            val gridSize = parts[4].toIntOrNull() ?: return null
            val total = gridSize * gridSize
            if (gridSize !in 5..8) return null
            val moves = parts[5].toIntOrNull() ?: return null
            val elapsed = parts[6].toIntOrNull() ?: return null
            val flowRadius = parts[7].toIntOrNull() ?: return null
            val prepMs = parts[8].toLongOrNull() ?: return null
            val phase = runCatching { PlayPhase.valueOf(parts[9]) }.getOrNull() ?: return null
            if (phase == PlayPhase.WON || phase == PlayPhase.SPILLED) return null
            val resumeOnLaunch = parts[10] == "1"
            val types = parseHexBytes(parts[11], total) ?: return null
            val masks = parseHexBytes(parts[12], total) ?: return null
            val flags = parseHexBytes(parts[13], total) ?: return null
            val undoRaw = parts.getOrNull(14).orEmpty()
            val undoStack = if (undoRaw.isEmpty()) {
                IntArray(0)
            } else {
                undoRaw.split(',').mapNotNull { it.toIntOrNull() }.toIntArray()
            }
            val hintCooldownMs = parts.getOrNull(15)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

            return SavedLevelSession(
                levelNumber = levelNumber,
                seed = seed,
                isCustomSeed = isCustom,
                mode = mode,
                gridSize = gridSize,
                moves = moves,
                elapsedSeconds = elapsed,
                flowRadius = flowRadius,
                prepRemainingMs = prepMs,
                phase = phase,
                types = types,
                masks = masks,
                flags = flags,
                undoStack = undoStack,
                resumeOnLaunch = resumeOnLaunch,
                hintCooldownRemainingMs = hintCooldownMs
            )
        }

        private fun StringBuilder.appendBytesHex(bytes: ByteArray): StringBuilder {
            val hex = "0123456789abcdef"
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append(hex[v ushr 4])
                append(hex[v and 0x0F])
            }
            return this
        }

        private fun parseHexBytes(hexStr: String, expectedLen: Int): ByteArray? {
            if (hexStr.length != expectedLen * 2) return null
            val out = ByteArray(expectedLen)
            for (i in 0 until expectedLen) {
                val hi = Character.digit(hexStr[i * 2], 16)
                val lo = Character.digit(hexStr[i * 2 + 1], 16)
                if (hi < 0 || lo < 0) return null
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }
    }
}
