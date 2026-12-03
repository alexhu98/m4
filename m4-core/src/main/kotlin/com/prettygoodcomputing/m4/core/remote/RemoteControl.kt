package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus

/**
 * What K4 Remote's RemoteActivity does with the pad's gestures and the poller's results: which command each gesture
 * sends, which gestures tick, and when to look for the player again.
 */
class RemoteControl(
    client: RemoteClient,
    private val pad: GesturePad,
    private val discovery: Discovery,
    private val host: Host,
    private val timers: Timers,
    clock: () -> Long,
) : GesturePad.Listener, StatusPoller.Listener {

    interface Host {
        fun hasAddress(): Boolean
        fun isWatched(): Boolean
        fun onStatusResult()
        // a command went out at the user's hand
        fun onCommand()
        fun tick()
        fun exit()
    }

    interface Discovery {
        fun isRunning(): Boolean
        fun start()
        fun stop()
    }

    val poller = StatusPoller(client, this, timers, clock)

    // the hold's tap played the last item from the file list, so the hold must not pause it
    private var tapFromFileList = false
    private var holdPause: HoldPause? = null
    private var stopDiscoveryTimer: Cancelable? = null

    init {
        pad.listener = this
    }

    fun start() {
        if (!host.hasAddress()) {
            discovery.start()
        }
        poller.start()
    }

    /** The Remote left the screen. */
    fun leave() {
        poller.stop()
        poller.sendDisconnect()
        cancelStopDiscovery()
        discovery.stop()
    }

    /** Discovery found the player and its address is saved. */
    fun onServerFound() {
        cancelStopDiscovery()
        discovery.stop()
        poller.resetFailureCount()
        poller.poll()
    }

    fun isControllable() = poller.connected && poller.status.active

    fun sendCommand(name: String, onDone: (() -> Unit)? = null) = sendCommand(RemoteCommand.Plain(name), onDone)

    fun sendCommand(command: RemoteCommand, onDone: (() -> Unit)? = null) {
        host.onCommand()
        poller.send(command, onDone)
    }

    override fun isWatched() = host.isWatched()

    override fun onStatusResult() {
        // in the file list a tap plays and a swipe only moves the selection, so a tap waits longer
        // to be told apart from a swipe
        pad.slowTap = !poller.status.active
        host.onStatusResult()
    }

    override fun onServerUnreachable() {
        if (!discovery.isRunning()) {
            discovery.start()
            cancelStopDiscovery()
            stopDiscoveryTimer = timers.post(StatusPoller.DISCOVERY_TIME) {
                stopDiscoveryTimer = null
                discovery.stop()
            }
        }
    }

    override fun onFingerDown() {
        poller.wakeWifi()
    }

    override fun onGesture(gesture: GesturePad.Gesture) {
        if (ticksOn(gesture)) {
            host.tick()
        }
        // not gated on isControllable(), the last poll may be behind
        when (gesture) {
            GesturePad.Gesture.TAP -> sendTapCommand(RemoteProtocol.COMMAND_TAP)
            GesturePad.Gesture.CORNER_TAP -> sendTapCommand(RemoteProtocol.COMMAND_CORNER_TAP)
            GesturePad.Gesture.BACK_TAP -> sendTapCommand(RemoteProtocol.COMMAND_BACK_TAP)
            // only a running repeat needs the lift; the tap's own reply has usually updated the status by now
            GesturePad.Gesture.TAP_RELEASE -> if (poller.status.repeat) sendCommand(RemoteProtocol.COMMAND_TAP_RELEASE)
            GesturePad.Gesture.HOLD,
            GesturePad.Gesture.BACK_HOLD -> sendHoldPause()
            GesturePad.Gesture.HOLD_RELEASE -> releaseHoldPause()
            GesturePad.Gesture.SWIPE_UP,
            GesturePad.Gesture.SWIPE_DOWN,
            GesturePad.Gesture.SWIPE_UP_LEFT,
            GesturePad.Gesture.SWIPE_DOWN_LEFT -> {}
            GesturePad.Gesture.TWO_FINGER_TAP -> sendToggleCommand(::getTwoFingerTapCommand)
            GesturePad.Gesture.TWO_FINGER_HOLD -> sendCommand(RemoteProtocol.COMMAND_STOP)
            // like Exit in the menu
            GesturePad.Gesture.THREE_FINGER_HOLD -> host.exit()
            GesturePad.Gesture.REST -> blankDuringHoldPause()
        }
    }

    override fun onSwipe(gesture: GesturePad.Gesture, distance: Float, velocity: Float) {
        when (gesture) {
            GesturePad.Gesture.SWIPE_UP -> sendCommand(RemoteCommand.Previous(false, distance, velocity))
            GesturePad.Gesture.SWIPE_DOWN -> sendCommand(RemoteCommand.Next(false, distance, velocity))
            GesturePad.Gesture.SWIPE_UP_LEFT -> sendCommand(RemoteCommand.Previous(true, distance, velocity))
            GesturePad.Gesture.SWIPE_DOWN_LEFT -> sendCommand(RemoteCommand.Next(true, distance, velocity))
            else -> {}
        }
    }

    override fun onJump(distance: Float, velocity: Float) {
        sendCommand(RemoteCommand.Jump(distance, velocity))
    }

    override fun onPinch(scale: Float, angle: Float) {
        sendCommand(RemoteCommand.Pinch(scale, angle))
    }

    private fun cancelStopDiscovery() {
        stopDiscoveryTimer?.cancel()
        stopDiscoveryTimer = null
    }

    private fun sendTapCommand(name: String) {
        tapFromFileList = !isControllable()
        sendCommand(name)
    }

    private fun sendHoldPause() {
        if (tapFromFileList) {
            holdPause = null
            return
        }
        val newHoldPause = HoldPause()
        holdPause = newHoldPause
        sendHoldPauseCommand(newHoldPause, RemoteProtocol.COMMAND_HOLD_PAUSE)
    }

    private fun blankDuringHoldPause() {
        val current = holdPause
        if (current == null || current.released) {
            sendCommand(RemoteProtocol.COMMAND_BLANK)
            return
        }
        current.blanked = true
        sendHoldPauseCommand(current, RemoteProtocol.COMMAND_BLANK)
    }

    // the finger may lift before the player has answered, then play waits for the answers so it cannot overtake them
    private fun sendHoldPauseCommand(pause: HoldPause, name: String) {
        pause.replies++
        sendCommand(name) {
            pause.replies--
            resumeAfterHoldPause(pause)
        }
    }

    private fun releaseHoldPause() {
        val current = holdPause ?: return
        current.released = true
        resumeAfterHoldPause(current)
    }

    // with no player open, play starts the last item, which is the paused one only when the rest blanked the screen
    private fun resumeAfterHoldPause(pause: HoldPause) {
        if (pause !== holdPause || !pause.released || pause.replies > 0) {
            return
        }
        holdPause = null
        if (isControllable() || pause.blanked) {
            sendCommand(RemoteProtocol.COMMAND_PLAY)
        }
    }

    private fun sendToggleCommand(getCommand: (RemoteStatus) -> RemoteCommand?) {
        host.onCommand()
        poller.sendToggle(getCommand)
    }

    // a hold that paused, until its finger lifts and the player has answered its commands
    private class HoldPause {
        var replies = 0
        var released = false
        // the finger rested long enough to blank the screen
        var blanked = false
    }

    companion object {
        const val TICK_DURATION = 30L
        const val OLD_PHONE_TICK_DURATION = 50L
        private const val ANDROID_10 = 29

        // the only haptic: two- and three-finger holds fire while the fingers are still down, the tick says they can
        // lift; a corner tap or a two-finger tap ticks so the finger can tell it was recognized without looking;
        // no tick on a rest, whoever is resting there is likely asleep
        fun ticksOn(gesture: GesturePad.Gesture) = when (gesture) {
            GesturePad.Gesture.CORNER_TAP,
            GesturePad.Gesture.TWO_FINGER_TAP,
            GesturePad.Gesture.TWO_FINGER_HOLD,
            GesturePad.Gesture.THREE_FINGER_HOLD -> true
            else -> false
        }

        // as short as a phone motor still renders, longer on Android 9 and older, whose smaller, older phones have
        // weaker motors
        fun getTickDuration(sdkInt: Int) = when (sdkInt < ANDROID_10) {
            true -> OLD_PHONE_TICK_DURATION
            false -> TICK_DURATION
        }

        // toggles between repeat and fast, like holding the player's Forward button
        fun getTwoFingerTapCommand(status: RemoteStatus) = RemoteCommand.Plain(when {
            !status.active -> RemoteProtocol.COMMAND_SELECT_OPPOSITE
            !status.repeat -> RemoteProtocol.COMMAND_REPEAT_START
            status.repeatFast -> RemoteProtocol.COMMAND_REPEAT_FAST_OFF
            else -> RemoteProtocol.COMMAND_REPEAT_FAST_ON
        })
    }
}
