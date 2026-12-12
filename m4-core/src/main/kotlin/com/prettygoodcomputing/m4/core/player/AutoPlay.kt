package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.store.FolderUrls

/**
 * MainActivity.onStart's auto play, and what it does with the service's background player (rows 242, 278): opened from
 * the playing notification with a file, or in split screen, and not cancelled, M4 auto plays; daytime auto play waits
 * for row 275 (P4-D15). A playlist pushed to the background then goes back to the screen only while it plays a file of
 * the first folder, as PlayerService.handOffBackgroundPlayer; otherwise, and whenever M4 opens without auto play, it
 * stops. Nothing else in the player is K4's background player, so nothing else stops.
 */
object AutoPlay {
    enum class Background { NONE, HAND_BACK, STOP }

    fun isOn(fromNotification: Boolean, inMultiWindow: Boolean, cancelled: Boolean): Boolean =
        (fromNotification || inMultiWindow) && !cancelled

    fun background(pushed: Boolean, autoPlay: Boolean, playing: Boolean, url: String, firstFolder: String): Background = when {
        !pushed -> Background.NONE
        autoPlay && playing && url.isNotEmpty() && FolderUrls.parseSelectedFolder(url) == firstFolder -> Background.HAND_BACK
        else -> Background.STOP
    }
}
