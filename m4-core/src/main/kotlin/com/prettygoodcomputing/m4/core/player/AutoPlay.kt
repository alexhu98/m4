package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.store.FolderUrls

/**
 * MainActivity.onStart's auto play, and what it does with the service's background player (rows 242, 275, 278): by day
 * with auto play enabled (TimeProfile.dayTimeAutoPlay), opened from the playing notification with a file, or in split
 * screen, and not cancelled, M4 auto plays. A playlist pushed to the background then goes back to the screen only while it plays a file of
 * the first folder, as PlayerService.handOffBackgroundPlayer; otherwise, and whenever M4 opens without auto play, it
 * stops. Nothing else in the player is K4's background player, so nothing else stops. With auto play and nothing taken
 * back, MainActivity.autoPlay names the last played file in a bar, if it is a file of the first folder and that folder
 * was the last one shown, for 500 ms from the notification and Snackbar.LENGTH_SHORT otherwise, between its slides in and
 * out (row 276); the bar gone without a Cancel plays it, if its folder's list still has it. Cancel, or any of the
 * list's actions, cancels auto play until the screen is created again (row 277).
 */
object AutoPlay {
    enum class Background { NONE, HAND_BACK, STOP }

    fun isOn(dayTime: Boolean, fromNotification: Boolean, inMultiWindow: Boolean, cancelled: Boolean): Boolean =
        (dayTime || fromNotification || inMultiWindow) && !cancelled

    fun background(pushed: Boolean, autoPlay: Boolean, playing: Boolean, url: String, firstFolder: String): Background = when {
        !pushed -> Background.NONE
        autoPlay && playing && url.isNotEmpty() && FolderUrls.parseSelectedFolder(url) == firstFolder -> Background.HAND_BACK
        else -> Background.STOP
    }

    // MainActivity.SNACK_BAR_LENGTH_VERY_SHORT, and Material's SnackbarManager.SHORT_DURATION_MS for LENGTH_SHORT
    const val NOTIFICATION_BAR_MILLIS = 500L
    const val BAR_MILLIS = 1_500L

    fun barMillis(fromNotification: Boolean): Long = if (fromNotification) NOTIFICATION_BAR_MILLIS else BAR_MILLIS

    // BaseTransientBottomBar.DEFAULT_SLIDE_ANIMATION_DURATION, in and out; the time counts from the slide in's end and
    // onDismissed comes at the slide out's end
    const val BAR_SLIDE_MILLIS = 250L

    // the file the bar names, if any
    fun lastItem(lastSelectedFolder: String, firstFolder: String, lastPlayItem: String): String? =
        lastPlayItem.takeIf { lastSelectedFolder == firstFolder && it.isNotEmpty() && it.startsWith(lastSelectedFolder) }

    // Snackbar.onDismissed
    fun playsAfterBar(cancelled: Boolean, listed: List<String>, item: String): Boolean = !cancelled && item in listed

    // onListFragmentFileListUpdated: the first folder's list prepares the last played file only with the player closed
    // and auto play not cancelled, so after Cancel or any action (row 277) it waits for the screen to be created again
    fun preparesLastItem(playerShown: Boolean, cancelled: Boolean): Boolean = !playerShown && !cancelled
}
