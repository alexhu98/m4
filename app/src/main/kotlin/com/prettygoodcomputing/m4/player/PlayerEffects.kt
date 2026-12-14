package com.prettygoodcomputing.m4.player

import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderUrls

/**
 * The player's Audio Effects (PlayerFragment.cycleEffectsMode and effectsModeLabel): the playing file's folder's mode,
 * none with no file or before Android 9, and the top strip's double tap moving it on to the next, saved as K4's
 * DataStore.setAudioEffectsMode, with no rescan; the engine's effect follows through the folder's options listeners.
 */
class PlayerEffects(private val settings: FolderSettings, private val supported: Boolean = AudioEffects.isSupported()) {
    fun mode(url: String): EffectsMode? =
        if (url.isEmpty() || !supported) null else settings.options(FolderUrls.parseSelectedFolder(url)).effectsMode

    // false when there is nothing to change, so the overlay stays as it is
    fun cycle(url: String): Boolean {
        val mode = mode(url) ?: return false
        settings.setAudioEffectsMode(FolderUrls.parseSelectedFolder(url), mode.next())
        return true
    }
}
