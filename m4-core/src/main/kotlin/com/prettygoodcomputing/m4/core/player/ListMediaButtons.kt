package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers

/** The media keys Android's media session takes; Play/Pause includes the headset hook. */
enum class MediaButton { PLAY, PLAY_PAUSE, PAUSE, STOP, NEXT, PREVIOUS, FAST_FORWARD, REWIND, RECORD, AUDIO_TRACK }

/**
 * The media buttons while the file list shows, as K4's session sends them to MainActivity's list branch: Play plays,
 * Stop exits, and Pause, Next, Previous, fast forward, rewind, record and audio track do nothing. Play/Pause counts at
 * its release, and not at all once held long enough to repeat, as Android's MediaSessionService passes the headset's
 * voice key on (its long press is the voice assistant, which the list doesn't start). It then waits for the double tap
 * time, as Android's MediaSession.Callback.onMediaButtonEvent does: a second one in that time is its Next, so neither
 * plays; another key plays the waiting one at once and drops one still held.
 */
class ListMediaButtons(
    private val timers: Timers,
    private val doubleTapMillis: Long,
    private val onPlay: () -> Unit,
    private val onStop: () -> Unit,
) {
    private var waiting: Cancelable? = null
    private var playPauseHeld = false

    fun press(button: MediaButton, repeatCount: Int) {
        if (button == MediaButton.PLAY_PAUSE) {
            playPauseHeld = repeatCount == 0
            return
        }
        playPauseHeld = false
        playWaiting()
        when (button) {
            MediaButton.PLAY -> onPlay()
            MediaButton.STOP -> onStop()
            else -> {}
        }
    }

    fun release(button: MediaButton) {
        if (button != MediaButton.PLAY_PAUSE || !playPauseHeld) return
        playPauseHeld = false
        when (waiting) {
            null -> waiting = timers.post(doubleTapMillis, ::playWaiting)
            else -> dropWaiting()
        }
    }

    // drops a waiting or held Play/Pause, as the list goes
    fun cancel() {
        dropWaiting()
        playPauseHeld = false
    }

    private fun dropWaiting() {
        waiting?.cancel()
        waiting = null
    }

    private fun playWaiting() {
        if (waiting == null) return
        dropWaiting()
        onPlay()
    }
}
