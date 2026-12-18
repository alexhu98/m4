package com.prettygoodcomputing.m4.player

import android.content.Context
import android.media.AudioManager
import com.prettygoodcomputing.m4.core.playback.RemoteStarts
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol

/**
 * PlayerService.onRemoteCommand: a command goes to M4's started screen, as K4's local broadcast reaches MainActivity
 * from its onStart to its onStop, or with none to the background player while it holds a pushed playlist, as K4's
 * enabled background controller; otherwise it is dropped (row 318). The remote's swipes come in dp and go on in px of
 * this screen, so the same swipe goes as far as it would on it (P6-D19). Seek forward, seek backward and repeat stop do
 * nothing (P6-D15).
 */
class BackgroundRemoteCommands(
    private val engine: PlayerEngine,
    private val screen: () -> PlaybackService.Screen?,
    private val density: () -> Float,
    // TimeProfile.quietMode, read at each corner tap
    private val quietMode: () -> Boolean,
    // PlayerService.stopForegroundService, which ends the server; the service lets STOP_DELAY pass first, so the stop's
    // reply still goes out, as K4's server outlives the stop until the service's onDestroy (P6-D40)
    private val stopService: () -> Unit,
    private val adjustVolume: (direction: Int) -> Unit,
) {
    fun onRemoteCommand(command: RemoteCommand) {
        val inPx = command.inPx(density())
        val screen = screen()
        when {
            screen != null -> screen.remoteCommand(inPx)
            engine.isPushed -> run(inPx)
        }
    }

    private fun run(command: RemoteCommand) {
        when (command.name) {
            RemoteProtocol.COMMAND_REPEAT_START -> engine.startSeekForwardRepeat()
            RemoteProtocol.COMMAND_REPEAT_FAST_ON -> engine.setSeekRepeatFast(true)
            RemoteProtocol.COMMAND_REPEAT_FAST_OFF -> engine.setSeekRepeatFast(false)
            RemoteProtocol.COMMAND_PLAY -> if (!isPlaying()) engine.resume()
            RemoteProtocol.COMMAND_PAUSE -> if (isPlaying()) engine.pause()
            RemoteProtocol.COMMAND_NEXT -> {
                if ((command as? RemoteCommand.Next)?.markFinished == true) engine.markFinished()
                engine.playNext()
            }
            RemoteProtocol.COMMAND_PREVIOUS -> {
                if ((command as? RemoteCommand.Previous)?.markFinished == true) engine.markFinished()
                engine.playPrevious()
            }
            // the Forward button: play when paused, leave a repeat for a hold to toggle, otherwise seek forward; the
            // player's top corner steps the speed instead in quiet mode
            RemoteProtocol.COMMAND_TAP, RemoteProtocol.COMMAND_CORNER_TAP -> {
                engine.markRestStart()
                when {
                    command.name == RemoteProtocol.COMMAND_CORNER_TAP && quietMode() -> engine.stepSpeed()
                    !isPlaying() -> engine.resume()
                    !engine.isSeekRepeat -> {
                        engine.markJumpStart()
                        engine.seekForward()
                    }
                }
            }
            // the Back button: leave a repeat for the lift to stop, otherwise seek backward
            RemoteProtocol.COMMAND_BACK_TAP -> {
                engine.markRestStart()
                if (!engine.isSeekRepeat) {
                    engine.markJumpStart()
                    engine.seekBackward()
                }
            }
            // a hold: undo the seek its tap made on the finger down and go back 10 s more, then pause
            RemoteProtocol.COMMAND_HOLD_PAUSE -> {
                engine.rewindToRestStart(RemoteStarts.HOLD_REWIND)
                if (isPlaying()) engine.pause()
            }
            RemoteProtocol.COMMAND_TAP_RELEASE -> engine.cancelSeekRepeat()
            RemoteProtocol.COMMAND_JUMP -> (command as? RemoteCommand.Jump)?.let { engine.jump(it.distance, it.velocity) }
            // there is no file list in the background, so stop as the notification's Stop does, which ends the service
            RemoteProtocol.COMMAND_STOP -> {
                engine.stop()
                stopService()
            }
            // in the background the volume keys only change the volume, with the system's panel
            RemoteProtocol.COMMAND_VOLUME_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            RemoteProtocol.COMMAND_VOLUME_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
        }
    }

    // PlayerController.isPlaying (P6-D29)
    private fun isPlaying(): Boolean = engine.player.playWhenReady

    companion object {
        const val STOP_DELAY = 500L

        fun musicVolume(context: Context): (Int) -> Unit = { direction ->
            context.getSystemService(AudioManager::class.java)
                .adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        }
    }
}

// the swipe's distance and speed in px of a screen of this density
internal fun RemoteCommand.inPx(density: Float): RemoteCommand = when (this) {
    is RemoteCommand.Jump -> copy(distance = distance * density, velocity = velocity * density)
    is RemoteCommand.Next -> copy(distance = distance * density, velocity = velocity * density)
    is RemoteCommand.Previous -> copy(distance = distance * density, velocity = velocity * density)
    else -> this
}
