package com.prettygoodcomputing.m4.core.playback

/**
 * K4's PlayerController.onAudioFocusChange: a full loss stops; a short loss (a call) pauses, and so does ducking while
 * playing, since K4 asks to pause when ducked; the sound coming back resumes only a player such a loss paused, and only
 * within 60 s of the loss. A resume or a stop in between clears the resume. An active player is one that isn't
 * released, as K4's `!disabled && (backgroundController || !mReleased)`.
 */
class FocusRules(private val elapsedRealtime: () -> Long) {
    enum class Change { GAIN, LOSS, LOSS_TRANSIENT, LOSS_TRANSIENT_CAN_DUCK }

    enum class Action { NONE, STOP, PAUSE, RESUME }

    private var lostTime = 0L
    private var resumeOnGain = false

    fun onChange(change: Change, playing: Boolean, active: Boolean): Action {
        val now = elapsedRealtime()
        return when (change) {
            Change.GAIN -> {
                val resume = active && resumeOnGain && lostTime > 0L && now - lostTime < MAX_RESUME_TIME
                resumeOnGain = false
                if (resume) Action.RESUME else Action.NONE
            }
            Change.LOSS -> {
                lostTime = now
                Action.STOP
            }
            Change.LOSS_TRANSIENT -> {
                lostTime = now
                when (active) {
                    true -> {
                        resumeOnGain = resumeOnGain || playing
                        Action.PAUSE
                    }
                    false -> Action.NONE
                }
            }
            Change.LOSS_TRANSIENT_CAN_DUCK -> when (playing) {
                true -> {
                    lostTime = now
                    resumeOnGain = true
                    Action.PAUSE
                }
                false -> Action.NONE
            }
        }
    }

    // PlayerController.resumePlayer and stopPlayer
    fun clearResume() {
        resumeOnGain = false
    }

    companion object {
        // PlayerController.AUDIO_FOCUS_MAX_RESUME_TIME
        const val MAX_RESUME_TIME = 60_000L
    }
}
