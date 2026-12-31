package com.prettygoodcomputing.m4.core.playback

import kotlin.math.log10

/**
 * K4's Audio Effects numbers (AudioEffectSettings.kt): the DynamicsProcessing plan for each mode (row 235), with the
 * media volume, quiet or faded, folded into the effect's gain while it is on (row 236), the modes' stored values,
 * the silence held until the effect settles and the fade-in's curve. M4's own voice mode for 5.1 sound (row 417) adds
 * the level of the channels beside the centre and its fade, and plays 5.1 sound through a gentler compressor with less
 * gain after it, which keeps the voice about as loud.
 */
object AudioEffectSettings {

    const val COMPRESSOR_BAND_CUTOFF_HZ = 20000f
    const val LIMITER_THRESHOLD_DB = -1f
    const val LIMITER_RATIO = 10f
    const val LIMITER_ATTACK_MS = 1f
    const val LIMITER_RELEASE_MS = 60f
    const val LIMITER_LINK_GROUP = 0
    const val MIN_GAIN_DB = -60f
    const val NEUTRAL_RATIO = 1f
    const val FRAME_DURATION_MS = 20f
    const val LOUD_THRESHOLD_DB = -53.5f
    const val LOUD_RATIO = 5.5f
    const val LOUD_ATTACK_MS = 7f
    const val LOUD_RELEASE_MS = 1150f
    const val LOUD_KNEE_WIDTH_DB = 18f
    const val NORMALIZE_POST_GAIN_DB = 31f
    const val LOUD_POST_GAIN_DB = 48f
    const val LOUD_EXPANDER_THRESHOLD_DB = -62.5f
    const val LOUD_EXPANDER_RATIO = 2.7f
    const val LOUD_LIMITER_THRESHOLD_DB = -6f
    const val FADE_IN_MS = 200f
    const val FADE_IN_STEP_MS = 20L
    const val VOICE_RATIO = 3f
    const val VOICE_NORMALIZE_POST_GAIN_DB = 26.7f
    const val VOICE_LOUD_POST_GAIN_DB = 43.7f
    const val VOICE_OTHERS_GAIN = 0.05f
    const val VOICE_FADES_PER_SECOND = 10

    data class Compressor(
        val thresholdDb: Float,
        val ratio: Float,
        val attackMs: Float,
        val releaseMs: Float,
        val kneeWidthDb: Float,
    )

    val NEUTRAL_COMPRESSOR = Compressor(0f, NEUTRAL_RATIO, 10f, 200f, 0f)

    data class Expander(val thresholdDb: Float, val ratio: Float)

    val EXPANDER_OFF = Expander(-90f, 1f)

    data class Plan(
        val enabled: Boolean,
        val playerVolume: Float,
        val compressor: Compressor,
        val postGainDb: Float,
        val expander: Expander,
        val limiterThresholdDb: Float,
    )

    val LOUD_PLAN = Plan(
        true,
        1f,
        Compressor(LOUD_THRESHOLD_DB, LOUD_RATIO, LOUD_ATTACK_MS, LOUD_RELEASE_MS, LOUD_KNEE_WIDTH_DB),
        LOUD_POST_GAIN_DB,
        Expander(LOUD_EXPANDER_THRESHOLD_DB, LOUD_EXPANDER_RATIO),
        LOUD_LIMITER_THRESHOLD_DB,
    )

    private val EFFECT_OFF_PLAN = Plan(false, 1f, NEUTRAL_COMPRESSOR, 0f, EXPANDER_OFF, LIMITER_THRESHOLD_DB)

    /**
     * Off, or no effect on this phone: the player plays at [mediaVolume]. Normalize and Loud: the player stays at full
     * volume and [mediaVolume] comes off the effect's gain after the compressor, which is gentler for 5.1 sound.
     */
    fun plan(mode: EffectsMode, mediaVolume: Float, effectAvailable: Boolean, is51: Boolean = false): Plan {
        if (mode == EffectsMode.OFF || !effectAvailable) {
            return EFFECT_OFF_PLAN.copy(playerVolume = mediaVolume)
        }
        val volumeDb = toDb(mediaVolume)
        if (is51) {
            return LOUD_PLAN.copy(
                compressor = LOUD_PLAN.compressor.copy(ratio = VOICE_RATIO),
                postGainDb = mode.voicePostGainDb + volumeDb,
            )
        }
        return LOUD_PLAN.copy(postGainDb = mode.postGainDb + volumeDb)
    }

    enum class EffectsMode(val prefValue: String, val postGainDb: Float, val voicePostGainDb: Float) {
        OFF("0", 0f, 0f),
        NORMALIZE("5", NORMALIZE_POST_GAIN_DB, VOICE_NORMALIZE_POST_GAIN_DB),
        LOUD("4", LOUD_POST_GAIN_DB, VOICE_LOUD_POST_GAIN_DB),
        ;

        fun next(): EffectsMode = entries[(ordinal + 1) % entries.size]
    }

    fun parseEffectsMode(value: String?): EffectsMode = EffectsMode.entries.firstOrNull { it.prefValue == value } ?: EffectsMode.OFF

    fun holdsSilence(mediaVolume: Float, effectWanted: Boolean, effectSettled: Boolean): Boolean =
        mediaVolume < 1f && effectWanted && !effectSettled

    fun fadeInGain(elapsedMs: Long): Float {
        val progress = (elapsedMs / FADE_IN_MS).coerceIn(0f, 1f)
        return progress * progress
    }

    fun voiceOthersGain(fadedFrames: Int, fadeFrames: Int): Float =
        VOICE_OTHERS_GAIN + (1f - VOICE_OTHERS_GAIN) * (fadeFrames - fadedFrames) / fadeFrames

    fun toDb(volume: Float): Float = if (volume <= 0f) MIN_GAIN_DB else (20f * log10(volume)).coerceAtLeast(MIN_GAIN_DB)
}
