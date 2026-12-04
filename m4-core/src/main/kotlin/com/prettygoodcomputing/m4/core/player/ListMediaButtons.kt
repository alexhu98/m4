package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers

/** The media keys Android's media session takes; Play/Pause includes the headset hook. */
enum class MediaButton { PLAY, PLAY_PAUSE, PAUSE, STOP, NEXT, PREVIOUS, FAST_FORWARD, REWIND }

/**
 * The media buttons while the file list shows, as K4's session sends them to MainActivity's list branch: Play plays,
 * Stop exits, and Pause, Next, Previous, fast forward and rewind do nothing. Play/Pause waits for the double tap time,
 * as Android's MediaSession.Callback.onMediaButtonEvent does: a second press in that time is its Next, so neither
 * plays; a held press or another key plays the waiting one at once.
 */
class ListMediaButtons(
    private val timers: Timers,
    private val doubleTapMillis: Long,
    private val onPlay: () -> Unit,
    private val onStop: () -> Unit,
) {
    private var waiting: Cancelable? = null

    fun press(button: MediaButton, repeatCount: Int) {
        if (button == MediaButton.PLAY_PAUSE) {
            when {
                repeatCount > 0 -> playWaiting()
                waiting != null -> cancel()
                else -> waiting = timers.post(doubleTapMillis, ::playWaiting)
            }
            return
        }
        playWaiting()
        when (button) {
            MediaButton.PLAY -> onPlay()
            MediaButton.STOP -> onStop()
            else -> {}
        }
    }

    // drops a waiting Play/Pause, as the list goes
    fun cancel() {
        waiting?.cancel()
        waiting = null
    }

    private fun playWaiting() {
        if (waiting == null) return
        cancel()
        onPlay()
    }
}
