package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EXPANDER_OFF
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.FADE_IN_MS
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.LIMITER_RATIO
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.LIMITER_THRESHOLD_DB
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.LOUD_PLAN
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.LOUD_POST_GAIN_DB
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.MIN_GAIN_DB
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.NEUTRAL_COMPRESSOR
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.NORMALIZE_POST_GAIN_DB
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.Plan
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.fadeInGain
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.holdsSilence
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.parseEffectsMode
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.plan
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.toDb
import com.prettygoodcomputing.m4.core.store.SelectedFolderOptions
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K4's AudioEffectSettingsTest, its 13 cases copied, with M4's row 235, 236 and 417 checks and the folder's mode. */
class AudioEffectSettingsTest {

    @Test
    fun offTurnsTheEffectOff() {
        assertEquals(Plan(false, 1f, NEUTRAL_COMPRESSOR, 0f, EXPANDER_OFF, LIMITER_THRESHOLD_DB), plan(EffectsMode.OFF, 1f, true))
    }

    @Test
    fun offInQuietModePlaysTheQuietVolumeOnThePlayer() {
        val result = plan(EffectsMode.OFF, 0.05f, true)
        assertFalse(result.enabled)
        assertEquals(0.05f, result.playerVolume, 0f)
    }

    @Test
    fun theDoubleTapCyclesOffNormalizeLoud() {
        assertEquals(EffectsMode.NORMALIZE, EffectsMode.OFF.next())
        assertEquals(EffectsMode.LOUD, EffectsMode.NORMALIZE.next())
        assertEquals(EffectsMode.OFF, EffectsMode.LOUD.next())
    }

    @Test
    fun effectsModeDefaultsToOff() {
        assertEquals(EffectsMode.OFF, parseEffectsMode(null))
        assertEquals(EffectsMode.OFF, parseEffectsMode("9"))
        assertEquals(EffectsMode.OFF, parseEffectsMode("0"))
        assertEquals(EffectsMode.LOUD, parseEffectsMode("4"))
        assertEquals(EffectsMode.NORMALIZE, parseEffectsMode("5"))
    }

    @Test
    fun theStoredValuesOfRemovedModesPlayAsOff() {
        assertEquals(EffectsMode.OFF, parseEffectsMode("1"))
        assertEquals(EffectsMode.OFF, parseEffectsMode("2"))
        assertEquals(EffectsMode.OFF, parseEffectsMode("3"))
        assertEquals(EffectsMode.OFF, parseEffectsMode("6"))
    }

    @Test
    fun eachModeReadsBackTheValueItStores() {
        EffectsMode.entries.forEach {
            assertEquals(it, parseEffectsMode(it.prefValue))
        }
    }

    @Test
    fun aFolderReadsItsStoredModeAndStartsOff() {
        assertEquals(EffectsMode.OFF, SelectedFolderOptions().effectsMode)
        assertEquals("0", SelectedFolderOptions().audioEffectsMode)
        assertEquals(EffectsMode.NORMALIZE, SelectedFolderOptions(audioEffectsMode = "5").effectsMode)
        assertEquals(EffectsMode.LOUD, SelectedFolderOptions(audioEffectsMode = "4").effectsMode)
        assertEquals(EffectsMode.OFF, SelectedFolderOptions(audioEffectsMode = "2").effectsMode)
    }

    @Test
    @Covers(235)
    fun theEffectCompressesExpandsAndLimitsWithK4sNumbers() {
        listOf(EffectsMode.NORMALIZE, EffectsMode.LOUD).forEach { mode ->
            val result = plan(mode, 1f, true)
            assertTrue(result.enabled)
            assertEquals(-53.5f, result.compressor.thresholdDb, 0f)
            assertEquals(5.5f, result.compressor.ratio, 0f)
            assertEquals(-62.5f, result.expander.thresholdDb, 0f)
            assertEquals(2.7f, result.expander.ratio, 0f)
            assertEquals(-6f, result.limiterThresholdDb, 0f)
        }
        assertEquals(10f, LIMITER_RATIO, 0f)
    }

    @Test
    @Covers(235)
    fun outsideQuietModeEachModePlaysTheLoudPresetAtItsOwnGain() {
        assertEquals(LOUD_PLAN, plan(EffectsMode.LOUD, 1f, true))
        assertEquals(LOUD_POST_GAIN_DB, LOUD_PLAN.postGainDb, 0f)
        assertEquals(LOUD_PLAN.copy(postGainDb = NORMALIZE_POST_GAIN_DB), plan(EffectsMode.NORMALIZE, 1f, true))
        assertEquals(1f, LOUD_PLAN.playerVolume, 0f)
    }

    @Test
    @Covers(417)
    fun for51SoundNormalizeAndLoudCompressLessWithLessGainAndKeepTheRest() {
        val gentler = LOUD_PLAN.copy(compressor = LOUD_PLAN.compressor.copy(ratio = 3f))
        assertEquals(gentler.copy(postGainDb = 26.7f), plan(EffectsMode.NORMALIZE, 1f, true, is51 = true))
        assertEquals(gentler.copy(postGainDb = 43.7f), plan(EffectsMode.LOUD, 1f, true, is51 = true))
        for (volume in listOf(0f, 0.05f, 0.5f)) {
            assertEquals(gentler.copy(postGainDb = 26.7f + toDb(volume)), plan(EffectsMode.NORMALIZE, volume, true, is51 = true))
            assertEquals(gentler.copy(postGainDb = 43.7f + toDb(volume)), plan(EffectsMode.LOUD, volume, true, is51 = true))
        }
    }

    @Test
    @Covers(417)
    fun for51SoundOffAndNoEffectPlayAsAnyOtherSound() {
        for (volume in listOf(0.05f, 1f)) {
            assertEquals(plan(EffectsMode.OFF, volume, true), plan(EffectsMode.OFF, volume, true, is51 = true))
            EffectsMode.entries.forEach { mode ->
                assertEquals(plan(mode, volume, false), plan(mode, volume, false, is51 = true))
            }
        }
    }

    @Test
    @Covers(236)
    fun inQuietModeEachModeKeepsItsGainAndTheQuietVolumeComesOffAfterTheCompressor() {
        for (percent in 1..99) {
            val volume = percent / 100f
            listOf(EffectsMode.NORMALIZE, EffectsMode.LOUD).forEach { mode ->
                val result = plan(mode, volume, true)
                assertEquals(plan(mode, 1f, true).copy(postGainDb = mode.postGainDb + toDb(volume)), result)
                assertEquals(1f, result.playerVolume, 0f)
            }
        }
    }

    @Test
    @Covers(236)
    fun withTheEffectOnTheFadeComesOffTheEffectsGainNotThePlayer() {
        val quietVolume = 0.05f
        listOf(0L, 50L, 100L, 150L, 200L).forEach { elapsed ->
            val faded = quietVolume * fadeInGain(elapsed)
            val result = plan(EffectsMode.LOUD, faded, true)
            assertEquals(1f, result.playerVolume, 0f)
            assertEquals(LOUD_POST_GAIN_DB + toDb(faded), result.postGainDb, 0.001f)
        }
        assertEquals(LOUD_POST_GAIN_DB + MIN_GAIN_DB, plan(EffectsMode.LOUD, 0f, true).postGainDb, 0f)
        assertEquals(0.5f * fadeInGain(100), plan(EffectsMode.OFF, 0.5f * fadeInGain(100), true).playerVolume, 0f)
    }

    @Test
    fun normalizeSitsBelowLoud() {
        assertTrue(NORMALIZE_POST_GAIN_DB < LOUD_POST_GAIN_DB)
    }

    @Test
    fun withoutTheEffectEveryModeKeepsTheMediaVolumeOnThePlayer() {
        EffectsMode.entries.forEach { mode ->
            val result = plan(mode, 0.05f, false)
            assertFalse(result.enabled)
            assertEquals(0.05f, result.playerVolume, 0f)
            assertEquals(1f, plan(mode, 1f, false).playerVolume, 0f)
        }
    }

    @Test
    fun silenceIsHeldOnlyInQuietModeUntilTheWantedEffectSettles() {
        assertTrue(holdsSilence(0.05f, true, false))
        assertFalse(holdsSilence(0.05f, true, true))
        assertFalse(holdsSilence(0.05f, false, false))
        assertFalse(holdsSilence(1f, true, false))
    }

    @Test
    fun toDbConvertsAndFloors() {
        assertEquals(0f, toDb(1f), 0.001f)
        assertEquals(-20f, toDb(0.1f), 0.001f)
        assertEquals(-40f, toDb(0.01f), 0.001f)
        assertEquals(MIN_GAIN_DB, toDb(0f), 0f)
        assertEquals(MIN_GAIN_DB, toDb(0.00001f), 0f)
    }

    @Test
    fun theFadeInRisesOnASquareCurveFromSilenceToFullOverItsLength() {
        assertEquals(0f, fadeInGain(0), 0f)
        assertEquals(0.25f, fadeInGain((FADE_IN_MS / 2).toLong()), 0.001f)
        assertEquals(1f, fadeInGain(FADE_IN_MS.toLong()), 0f)
        assertEquals(1f, fadeInGain(FADE_IN_MS.toLong() * 10), 0f)
        assertEquals(0f, fadeInGain(-5), 0f)
    }
}
