package com.prettygoodcomputing.m4

import com.prettygoodcomputing.m4.core.playback.RemoteStarts
import com.prettygoodcomputing.m4.player.PlayerControls
import com.prettygoodcomputing.m4.player.PlayerScreenState
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol

/**
 * MainActivity.onRemoteCommand: a remote command while M4's screen is started (row 318), its swipes already in px. With
 * the player showing, it goes to the player as K4's PlayerFragment takes it, the overlay showing as its showControls
 * does: with its seek bar after a play, a pause, a jump and a repeat's stop, without it after a seek and the hold's
 * repeat. Seek forward, seek backward and repeat stop do nothing (P6-D15). With the list showing, nothing yet.
 */
class ScreenRemoteCommands(
    private val controls: PlayerControls,
    // the player screen's state while it shows, null with the list
    private val player: () -> PlayerScreenState?,
    // MainActivity.onPlayerFragmentFinish once the player stopped: to the list
    private val closePlayer: () -> Unit,
) {
    fun onRemoteCommand(command: RemoteCommand) {
        val state = player() ?: return
        when (command.name) {
            RemoteProtocol.COMMAND_REPEAT_START -> seek(state, controls::startSeekForwardRepeat)
            RemoteProtocol.COMMAND_REPEAT_FAST_ON -> seek(state) { controls.setSeekRepeatFast(true) }
            RemoteProtocol.COMMAND_REPEAT_FAST_OFF -> seek(state) { controls.setSeekRepeatFast(false) }
            RemoteProtocol.COMMAND_PLAY -> if (!controls.isPlaying) pauseOrResume(state)
            RemoteProtocol.COMMAND_PAUSE -> if (controls.isPlaying) pauseOrResume(state)
            RemoteProtocol.COMMAND_NEXT -> controls.playNext((command as? RemoteCommand.Next)?.markFinished == true)
            RemoteProtocol.COMMAND_PREVIOUS -> controls.playPrevious((command as? RemoteCommand.Previous)?.markFinished == true)
            // the Forward button: play when paused, leave a repeat for a hold to toggle, otherwise seek forward
            RemoteProtocol.COMMAND_TAP -> {
                controls.markRestStart()
                when {
                    !controls.isPlaying -> pauseOrResume(state)
                    !controls.seekRepeat.repeat -> {
                        controls.markJumpStart()
                        seek(state, controls::seekForward)
                    }
                }
            }
            // the Back button: leave a repeat for the lift to stop, otherwise seek backward
            RemoteProtocol.COMMAND_BACK_TAP -> {
                controls.markRestStart()
                if (!controls.seekRepeat.repeat) {
                    controls.markJumpStart()
                    seek(state, controls::seekBackward)
                }
            }
            // a hold: undo the seek its tap made on the finger down and go back 10 s more, then pause
            RemoteProtocol.COMMAND_HOLD_PAUSE -> {
                controls.rewindToRestStart(RemoteStarts.HOLD_REWIND)
                if (controls.isPlaying) pauseOrResume(state)
            }
            RemoteProtocol.COMMAND_TAP_RELEASE -> if (controls.seekRepeat.repeat) {
                controls.cancelSeekRepeat()
                state.showOverlay()
            }
            // PlayerFragment.exitPlayer(): back to the file list
            RemoteProtocol.COMMAND_STOP -> {
                controls.stop()
                closePlayer()
            }
            RemoteProtocol.COMMAND_JUMP -> (command as? RemoteCommand.Jump)?.let {
                controls.jump(it.distance, it.velocity)
                state.showOverlay()
            }
        }
    }

    private fun pauseOrResume(state: PlayerScreenState) {
        controls.pauseOrResume()
        state.showOverlay()
    }

    private fun seek(state: PlayerScreenState, action: () -> Unit) {
        action()
        state.showOverlay(withSeekBar = false)
    }
}
