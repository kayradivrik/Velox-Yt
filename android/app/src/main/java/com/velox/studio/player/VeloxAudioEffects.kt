package com.velox.studio.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import com.velox.studio.core.VeloxLog
import com.velox.studio.data.EqPresetId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EqRuntimeState(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val preset: EqPresetId = EqPresetId.FLAT,
    val bandLabels: List<String> = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz"),
    val bandLevelsMb: List<Int> = listOf(0, 0, 0, 0, 0),
    val minLevelMb: Int = -1500,
    val maxLevelMb: Int = 1500,
    val bassBoostStrength: Int = 0, // 0..1000
    val loudnessEnabled: Boolean = false
)

/**
 * 100% Native Android AudioEffect DSP engine (Equalizer + BassBoost) bound to ExoPlayer's
 * audioSessionId. Every native call is guarded against device-specific DSP exceptions so
 * unsupported hardware or Bluetooth codec transitions never crash or silence playback.
 */
object VeloxAudioEffects {

    private val lock = Any()
    private var attachedSessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private const val STUDIO_LOUDNESS_GAIN_MB = 450 // +4.5 dB clean loudness leveling

    private val _state = MutableStateFlow(EqRuntimeState())
    val state: StateFlow<EqRuntimeState> = _state.asStateFlow()

    /**
     * Pure 5-band preset curves in millibels (-1500..1500) + recommended bass boost (0..1000).
     */
    fun presetCurveFor(preset: EqPresetId): Pair<List<Int>, Int> = when (preset) {
        EqPresetId.FLAT -> listOf(0, 0, 0, 0, 0) to 0
        EqPresetId.BASS_BOOST -> listOf(750, 450, 0, 100, 200) to 650
        EqPresetId.ROCK -> listOf(500, 250, -150, 350, 550) to 300
        EqPresetId.POP -> listOf(-100, 300, 450, 250, -100) to 200
        EqPresetId.VOCAL -> listOf(-250, 100, 550, 450, 150) to 0
        EqPresetId.CUSTOM -> _state.value.bandLevelsMb to _state.value.bassBoostStrength
    }

    fun clampBandMb(value: Int, minMb: Int = -1500, maxMb: Int = 1500): Int =
        value.coerceIn(minMb, maxMb)

    fun clampBassStrength(value: Int): Int = value.coerceIn(0, 1000)

    fun attachToSession(
        audioSessionId: Int,
        enabled: Boolean,
        preset: EqPresetId,
        bandLevelsMb: List<Int>,
        bassStrength: Int,
        loudnessEnabled: Boolean = false
    ) {
        if (audioSessionId <= 0) return
        synchronized(lock) {
            if (attachedSessionId == audioSessionId && equalizer != null) {
                applyLocked(enabled, preset, bandLevelsMb, bassStrength, loudnessEnabled)
                return
            }
            releaseLocked()
            attachedSessionId = audioSessionId

            var eqOk = false
            var minMb = -1500
            var maxMb = 1500
            val labels = mutableListOf<String>()

            try {
                val eq = Equalizer(0, audioSessionId)
                val numBands = eq.numberOfBands.toInt().coerceAtLeast(1)
                val range = eq.bandLevelRange
                minMb = range[0].toInt()
                maxMb = range[1].toInt()
                for (b in 0 until minOf(numBands, 5)) {
                    val centerHz = eq.getCenterFreq(b.toShort()) / 1000
                    labels.add(if (centerHz >= 1000) "${"%.1f".format(centerHz / 1000f)}kHz" else "${centerHz}Hz")
                }
                while (labels.size < 5) labels.add("Band ${labels.size + 1}")
                equalizer = eq
                eqOk = true
            } catch (t: Throwable) {
                VeloxLog.warn("AudioFX", "Device Equalizer unavailable on session $audioSessionId", "EQ_UNSUP", t)
            }

            try {
                val bb = BassBoost(0, audioSessionId)
                bassBoost = bb
            } catch (t: Throwable) {
                VeloxLog.warn("AudioFX", "Device BassBoost unavailable on session $audioSessionId", "BB_UNSUP", t)
            }

            try {
                loudnessEnhancer = LoudnessEnhancer(audioSessionId)
            } catch (t: Throwable) {
                VeloxLog.warn("AudioFX", "Device LoudnessEnhancer unavailable on session $audioSessionId", "LE_UNSUP", t)
            }

            _state.value = _state.value.copy(
                supported = eqOk || bassBoost != null || loudnessEnhancer != null,
                bandLabels = if (labels.size == 5) labels else _state.value.bandLabels,
                minLevelMb = minMb,
                maxLevelMb = maxMb
            )
            applyLocked(enabled, preset, bandLevelsMb, bassStrength, loudnessEnabled)
            if (eqOk) {
                VeloxLog.info("AudioFX", "Attached 5-band EQ, BassBoost & LoudnessEnhancer to session $audioSessionId", "EQ_ATTACH")
            }
        }
    }

    fun applySettings(
        enabled: Boolean,
        preset: EqPresetId,
        bandLevelsMb: List<Int>,
        bassStrength: Int,
        loudnessEnabled: Boolean = _state.value.loudnessEnabled
    ) {
        synchronized(lock) {
            applyLocked(enabled, preset, bandLevelsMb, bassStrength, loudnessEnabled)
        }
    }

    private fun applyLocked(
        enabled: Boolean,
        preset: EqPresetId,
        bandLevelsMb: List<Int>,
        bassStrength: Int,
        loudnessEnabled: Boolean
    ) {
        val cur = _state.value
        val normalizedBands = List(5) { idx ->
            clampBandMb(bandLevelsMb.getOrElse(idx) { 0 }, cur.minLevelMb, cur.maxLevelMb)
        }
        val clampedBass = clampBassStrength(bassStrength)

        try {
            equalizer?.let { eq ->
                eq.enabled = enabled
                val count = minOf(eq.numberOfBands.toInt(), normalizedBands.size)
                for (i in 0 until count) {
                    eq.setBandLevel(i.toShort(), normalizedBands[i].toShort())
                }
            }
        } catch (t: Throwable) {
            VeloxLog.warn("AudioFX", "Equalizer parameter apply warning", "EQ_APPLY", t)
        }

        try {
            bassBoost?.let { bb ->
                bb.enabled = enabled && clampedBass > 0
                if (bb.strengthSupported) {
                    bb.setStrength(clampedBass.toShort())
                }
            }
        } catch (t: Throwable) {
            VeloxLog.warn("AudioFX", "BassBoost apply warning", "BB_APPLY", t)
        }

        try {
            loudnessEnhancer?.let { le ->
                le.setTargetGain(if (loudnessEnabled) STUDIO_LOUDNESS_GAIN_MB else 0)
                le.enabled = loudnessEnabled
            }
        } catch (t: Throwable) {
            VeloxLog.warn("AudioFX", "LoudnessEnhancer apply warning", "LE_APPLY", t)
        }

        _state.value = _state.value.copy(
            enabled = enabled,
            preset = preset,
            bandLevelsMb = normalizedBands,
            bassBoostStrength = clampedBass,
            loudnessEnabled = loudnessEnabled
        )
    }

    fun release() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        try {
            equalizer?.release()
        } catch (t: Throwable) {
            VeloxLog.warn("AudioFX", "Equalizer release warning", "EQ_REL", t)
        }
        try {
            bassBoost?.release()
        } catch (t: Throwable) {
            VeloxLog.warn("AudioFX", "BassBoost release warning", "BB_REL", t)
        }
        try {
            loudnessEnhancer?.release()
        } catch (t: Throwable) {
            VeloxLog.warn("AudioFX", "LoudnessEnhancer release warning", "LE_REL", t)
        }
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
        attachedSessionId = 0
    }
}
