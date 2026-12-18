package com.prettygoodcomputing.m4

import com.prettygoodcomputing.m4.core.playback.RemoteStarts
import com.prettygoodcomputing.m4.core.player.VolumeKey
import com.prettygoodcomputing.m4.player.PlayerControls
import com.prettygoodcomputing.m4.player.PlayerScreenState
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol

/**
 * MainActivity.onRemoteCommand: a remote command while M4's screen is started (row 318), its swipes already in px. With
 * the player showing, it goes to the player as K4's PlayerFragment takes it, the overlay showing as its showControls
 * does: with its seek bar after a play, a pause, a jump and a repeat's stop, without it after a seek and the hold's
 * repeat. The corner tap, the pinch and the volume keys act as the screen's own top corner, two fingers and keys, and
 * Blank closes to the blank screen as a face down would, without muting. Seek forward, seek backward and repeat stop do
 * nothing (P6-D15). With the list showing, only the play button's commands (play and the taps), the selection's moves,
 * stop, Blank and the volume keys reach it, as K4's list filter, and go to the list.
 */
class ScreenRemoteCommands(
    private val controls: PlayerControls,
    // the player screen's state while it shows, null with the list
    private val player: () -> PlayerScreenState?,
    // TimeProfile.quietMode, which K4's corner tap and Blank read
    private val quietMode: () -> Boolean,
    // MainActivity.onPlayerFragmentFinish once the player stopped: to the list, or with blankScreen to the list under
    // the blank screen, unmuted
    private val closePlayer: (blankScreen: Boolean) -> Unit,
    // setSelectedItem and saveDatabase: the file Blank's rewind put back selected in the list
    private val selectItem: (url: String) -> Unit,
    private val list: RemoteList,
) {
    /** MainActivity's list side of K4's onRemoteCommand, with no player open; swipes in px. */
    interface RemoteList {
        // playLastItemFromRemote: the blank screen removed, then the page's selected file played, or its first
        fun playLastItem()

        // selectAdjacentItemFromRemote in direction (1 or -1) and selectOppositeItemFromRemote
        fun selectAdjacent(direction: Int, distance: Float, velocity: Float)

        fun selectOpposite()

        // exitApp(), keeping deleted records
        fun exit()

        // showBlankScreen() without muting
        fun blank()

        // onKeyDown's list branch
        fun pressVolumeKey(key: VolumeKey)
    }

    fun onRemoteCommand(command: RemoteCommand) {
        val state = player() ?: return onListCommand(command)
        when (command.name) {
            RemoteProtocol.COMMAND_REPEAT_START -> seek(state, controls::startSeekForwardRepeat)
            RemoteProtocol.COMMAND_REPEAT_FAST_ON -> seek(state) { controls.setSeekRepeatFast(true) }
            RemoteProtocol.COMMAND_REPEAT_FAST_OFF -> seek(state) { controls.setSeekRepeatFast(false) }
            RemoteProtocol.COMMAND_PLAY -> if (!controls.isPlaying) pauseOrResume(state)
            RemoteProtocol.COMMAND_PAUSE -> if (controls.isPlaying) pauseOrResume(state)
            RemoteProtocol.COMMAND_NEXT -> controls.playNext((command as? RemoteCommand.Next)?.markFinished == true)
            RemoteProtocol.COMMAND_PREVIOUS -> controls.playPrevious((command as? RemoteCommand.Previous)?.markFinished == true)
            RemoteProtocol.COMMAND_TAP -> tap(state)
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
            // the player's top corner: the speed steps in quiet mode (pressTopCorner), otherwise the Forward button
            RemoteProtocol.COMMAND_CORNER_TAP -> when (quietMode()) {
                true -> {
                    controls.markRestStart()
                    controls.stepSpeed()
                    state.showOverlay()
                }
                false -> tap(state)
            }
            // PlayerFragment.exitPlayer(): back to the file list
            RemoteProtocol.COMMAND_STOP -> {
                controls.stop()
                closePlayer(false)
            }
            // a finger left resting on the remote, likely fallen asleep: in quiet mode as if the phone was turned face
            // down, back where the finger landed, before its hold's repeat sought on, but unmuted, so the next play from
            // the remote isn't silent; the repeat may have moved on to a later file, so the list selects the one rewound
            RemoteProtocol.COMMAND_BLANK -> if (quietMode()) {
                controls.rewindToRestStart(0L) { url -> if (url.isNotEmpty()) selectItem(url) }
                controls.stop()
                closePlayer(true)
            }
            RemoteProtocol.COMMAND_JUMP -> (command as? RemoteCommand.Jump)?.let {
                controls.jump(it.distance, it.velocity)
                state.showOverlay()
            }
            RemoteProtocol.COMMAND_PINCH -> (command as? RemoteCommand.Pinch)?.let { state.pinch(it.scale, it.angle) }
            // as the phone's volume keys, resume, pause and close to the list on them included
            RemoteProtocol.COMMAND_VOLUME_UP -> state.pressVolumeKey(VolumeKey.UP)
            RemoteProtocol.COMMAND_VOLUME_DOWN -> state.pressVolumeKey(VolumeKey.DOWN)
        }
    }

    // with no player open only play and the taps (the play button), next, previous and select opposite (the selection's
    // moves), stop (exit), Blank and the volume keys apply; the corner tap is a tap here, quiet mode or not
    private fun onListCommand(command: RemoteCommand) {
        when (command.name) {
            RemoteProtocol.COMMAND_PLAY,
            RemoteProtocol.COMMAND_TAP,
            RemoteProtocol.COMMAND_BACK_TAP,
            RemoteProtocol.COMMAND_CORNER_TAP -> list.playLastItem()
            RemoteProtocol.COMMAND_NEXT -> (command as? RemoteCommand.Next)?.let {
                list.selectAdjacent(1, it.distance, it.velocity)
            }
            RemoteProtocol.COMMAND_PREVIOUS -> (command as? RemoteCommand.Previous)?.let {
                list.selectAdjacent(-1, it.distance, it.velocity)
            }
            RemoteProtocol.COMMAND_SELECT_OPPOSITE -> list.selectOpposite()
            RemoteProtocol.COMMAND_STOP -> list.exit()
            RemoteProtocol.COMMAND_BLANK -> if (quietMode()) list.blank()
            RemoteProtocol.COMMAND_VOLUME_UP -> list.pressVolumeKey(VolumeKey.UP)
            RemoteProtocol.COMMAND_VOLUME_DOWN -> list.pressVolumeKey(VolumeKey.DOWN)
        }
    }

    // the Forward button: play when paused, leave a repeat for a hold to toggle, otherwise seek forward
    private fun tap(state: PlayerScreenState) {
        controls.markRestStart()
        when {
            !controls.isPlaying -> pauseOrResume(state)
            !controls.seekRepeat.repeat -> {
                controls.markJumpStart()
                seek(state, controls::seekForward)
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
