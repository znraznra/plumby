package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.example.R

/**
 * Lightweight, low-memory audio & haptic feedback engine.
 * - SoundPool decodes ~40KB total of pre-synthesized PCM WAV assets into native audio buffers.
 * - HapticFeedbackConstants (with VibrationEffect fallback) provides crisp tactile feedback on tile interactions.
 */
class FeedbackController(context: Context) {

    private val appContext = context.applicationContext

    private val soundPool: SoundPool
    private val loadedSamples = HashSet<Int>(4)
    private val rotateSoundId: Int
    private val slideSoundId: Int
    private val liquidFlowSoundId: Int

    private var activeFlowStreamId: Int = 0
    private var pendingFlowPlay: Boolean = false
    private var pendingFlowVolume: Float = 0.82f
    private var clickPitchToggle: Boolean = false

    private val vibrator: Vibrator? = resolveVibrator(appContext)

    init {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        soundPool = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(attributes)
            .build()

        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loadedSamples.add(sampleId)
                if (sampleId == liquidFlowSoundId && pendingFlowPlay) {
                    pendingFlowPlay = false
                    stopFlowSound()
                    activeFlowStreamId = soundPool.play(
                        liquidFlowSoundId,
                        pendingFlowVolume,
                        pendingFlowVolume,
                        1,
                        0,
                        1.04f
                    )
                }
            }
        }

        rotateSoundId = soundPool.load(appContext, R.raw.sfx_pipe_click, 1)
        slideSoundId = soundPool.load(appContext, R.raw.sfx_pipe_slide, 1)
        liquidFlowSoundId = soundPool.load(appContext, R.raw.sfx_liquid_flow, 1)
    }

    fun onPipeRotated(soundEnabled: Boolean, hapticsEnabled: Boolean, view: View? = null) {
        if (soundEnabled) {
            clickPitchToggle = !clickPitchToggle
            val rate = if (clickPitchToggle) 1.03f else 0.97f
            playSample(rotateSoundId, volume = 0.88f, rate = rate)
        }
        if (hapticsEnabled) {
            if (!performViewHaptic(view, HapticFeedbackConstants.CONTEXT_CLICK)) {
                vibrateRotate()
            }
        }
    }

    fun onPipeGrabbed(hapticsEnabled: Boolean, view: View? = null) {
        if (!hapticsEnabled) return
        if (!performViewHaptic(view, HapticFeedbackConstants.CLOCK_TICK)) {
            vibrateLightTick()
        }
    }

    fun onPipeSlid(soundEnabled: Boolean, hapticsEnabled: Boolean, view: View? = null) {
        if (soundEnabled) {
            playSample(slideSoundId, volume = 0.92f, rate = 1.0f)
        }
        if (hapticsEnabled) {
            val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
            if (!performViewHaptic(view, constant)) {
                vibrateSlide()
            }
        }
    }

    fun onPipeBlocked(hapticsEnabled: Boolean, view: View? = null) {
        if (!hapticsEnabled) return
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        if (!performViewHaptic(view, constant)) {
            vibrateLightTick()
        }
    }

    fun onFlowStarted(
        soundEnabled: Boolean,
        hapticsEnabled: Boolean,
        view: View? = null,
        volume: Float = 0.82f
    ) {
        if (soundEnabled) {
            stopFlowSound()
            if (liquidFlowSoundId != 0 && loadedSamples.contains(liquidFlowSoundId)) {
                activeFlowStreamId = soundPool.play(
                    liquidFlowSoundId,
                    volume,
                    volume,
                    1,
                    0,
                    1.04f
                )
            } else if (liquidFlowSoundId != 0) {
                pendingFlowVolume = volume
                pendingFlowPlay = true
            }
        }
        if (hapticsEnabled) {
            if (!performViewHaptic(view, HapticFeedbackConstants.CONTEXT_CLICK)) {
                vibrateRotate()
            }
        }
    }

    fun stopFlowSound() {
        pendingFlowPlay = false
        if (activeFlowStreamId != 0) {
            soundPool.stop(activeFlowStreamId)
            activeFlowStreamId = 0
        }
    }

    fun onUiClick(soundEnabled: Boolean, hapticsEnabled: Boolean, view: View? = null) {
        if (soundEnabled) {
            playSample(rotateSoundId, volume = 0.45f, rate = 1.15f)
        }
        if (hapticsEnabled) {
            if (!performViewHaptic(view, HapticFeedbackConstants.CLOCK_TICK)) {
                vibrateRotate()
            }
        }
    }

    fun onLevelCompleted(soundEnabled: Boolean, hapticsEnabled: Boolean, view: View? = null) {
        stopFlowSound()
        if (soundEnabled) {
            activeFlowStreamId = playSample(liquidFlowSoundId, volume = 0.95f, rate = 1.0f)
        }
        if (hapticsEnabled) {
            val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            if (!performViewHaptic(view, constant)) {
                vibrateWin()
            }
        }
    }

    fun onSpilled(soundEnabled: Boolean, hapticsEnabled: Boolean, view: View? = null) {
        stopFlowSound()
        if (soundEnabled) {
            playSample(slideSoundId, volume = 0.78f, rate = 0.65f)
        }
        if (hapticsEnabled) {
            val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.REJECT
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            if (!performViewHaptic(view, constant)) {
                vibrateWin()
            }
        }
    }

    fun onValveShut(soundEnabled: Boolean, hapticsEnabled: Boolean, view: View? = null) {
        stopFlowSound()
        if (soundEnabled) {
            playSample(slideSoundId, volume = 0.72f, rate = 0.78f)
        }
        if (hapticsEnabled) {
            if (!performViewHaptic(view, HapticFeedbackConstants.VIRTUAL_KEY)) {
                vibrateSlide()
            }
        }
    }

    private fun performViewHaptic(view: View?, hapticConstant: Int): Boolean {
        if (view == null) return false
        return view.performHapticFeedback(
            hapticConstant,
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        )
    }

    private fun playSample(sampleId: Int, volume: Float, rate: Float): Int {
        if (sampleId != 0 && loadedSamples.contains(sampleId)) {
            return soundPool.play(sampleId, volume, volume, 1, 0, rate)
        }
        return 0
    }

    private fun vibrateLightTick() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(12L, 95))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(12L)
        }
    }

    private fun vibrateRotate() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(18L, 145))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(18L)
        }
    }

    private fun vibrateSlide() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val timings = longArrayOf(0L, 12L, 18L, 24L)
            val amplitudes = intArrayOf(0, 105, 0, 215)
            v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(longArrayOf(0L, 12L, 18L, 24L), -1)
        }
    }

    private fun vibrateWin() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val timings = longArrayOf(0L, 24L, 55L, 44L)
            val amplitudes = intArrayOf(0, 145, 0, 235)
            v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(longArrayOf(0L, 24L, 55L, 44L), -1)
        }
    }

    fun release() {
        stopFlowSound()
        loadedSamples.clear()
        soundPool.release()
    }

    companion object {
        private fun resolveVibrator(context: Context): Vibrator? {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }
    }
}

