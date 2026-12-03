package com.prettygoodcomputing.m4.core.remote

/**
 * K4 Remote's BedSensors without the sensor: from gravity along the screen normal, reports when the phone has been
 * turned face down, and whether the screen is covered (face down) so that touches from the mattress can be ignored.
 *
 * The proximity sensor is not used: a hand resting near it while tapping switched touches off.
 */
class FaceDown(private val timers: Timers, private val listener: Listener) {

    interface Listener {
        fun onFaceDown()
        fun onCoveredChanged(covered: Boolean)
    }

    private var faceDown = false
    private var faceDownTimer: Cancelable? = null

    /** z is gravity along the screen normal in m/s². */
    fun onGravityChanged(z: Float) {
        // hysteresis so that a phone lying slightly tilted does not flicker between states
        when {
            !faceDown && z < FACE_DOWN_Z -> {
                faceDown = true
                listener.onCoveredChanged(true)
                // only a phone that stays face down blanks the player, not one passing through while being picked up
                faceDownTimer = timers.post(FACE_DOWN_DELAY) {
                    faceDownTimer = null
                    listener.onFaceDown()
                }
            }
            faceDown && z > FACE_UP_Z -> {
                faceDown = false
                cancelFaceDownTimer()
                listener.onCoveredChanged(false)
            }
        }
    }

    /** The sensor stopped: the phone counts as face up again. */
    fun stop() {
        cancelFaceDownTimer()
        if (faceDown) {
            faceDown = false
            listener.onCoveredChanged(false)
        }
    }

    private fun cancelFaceDownTimer() {
        faceDownTimer?.cancel()
        faceDownTimer = null
    }

    companion object {
        // m/s² along the screen normal: -9.8 is flat face down
        const val FACE_DOWN_Z = -8f
        const val FACE_UP_Z = -5f
        const val FACE_DOWN_DELAY = 500L
    }
}
