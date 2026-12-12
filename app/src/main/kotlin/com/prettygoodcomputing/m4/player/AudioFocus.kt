package com.prettygoodcomputing.m4.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.prettygoodcomputing.m4.core.playback.FocusRules

/**
 * PlayerController's audio focus and becoming-noisy receiver on Android: K4's focus request (the music stream, pausing
 * rather than ducking), its debug toast when the focus is refused, and the receiver for unplugged headphones or a lost
 * audio route. Once granted, the focus is held until abandoned, through short losses too, as K4's
 * requestAudioFocusGranted; a refused request asks again next time (P4-D46). Focus changes and the noisy broadcast
 * arrive on looper. The broadcast is protected, so only the system can send it.
 */
class AudioFocus(
    private val context: Context,
    looper: Looper,
    private val onChange: (FocusRules.Change) -> Unit,
    private val onNoisy: () -> Unit,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(looper)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setLegacyStreamType(AudioManager.STREAM_MUSIC).build())
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener(::focusChanged, handler)
        .build()
    private var granted = false
    private var noisyRegistered = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) onNoisy()
        }
    }

    fun request(): Boolean {
        if (!granted) {
            granted = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        return granted
    }

    fun abandon() {
        if (granted) {
            audioManager.abandonAudioFocusRequest(request)
            granted = false
        }
    }

    fun showRefused(pushed: Boolean) {
        Toast.makeText(context, if (pushed) PUSHED_REFUSED_TOAST else REFUSED_TOAST, Toast.LENGTH_SHORT).show()
    }

    fun registerNoisy() {
        if (noisyRegistered) return
        noisyRegistered = true
        ContextCompat.registerReceiver(
            context,
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            null,
            handler,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    fun unregisterNoisy() {
        if (!noisyRegistered) return
        noisyRegistered = false
        context.unregisterReceiver(noisy)
    }

    private fun focusChanged(focusChange: Int) {
        val change = when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            -> FocusRules.Change.GAIN
            AudioManager.AUDIOFOCUS_LOSS -> FocusRules.Change.LOSS
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> FocusRules.Change.LOSS_TRANSIENT
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> FocusRules.Change.LOSS_TRANSIENT_CAN_DUCK
            else -> return
        }
        onChange(change)
    }

    companion object {
        // PlayerController.resumePlayer's toast with PlayerFragment's tag while the player shows, and with
        // PlayerService's once the playlist was pushed to the background (P4-D10)
        const val REFUSED_TOAST = "PF.PlayerController requestAudioFocusGranted failed"
        const val PUSHED_REFUSED_TOAST = "PS.PlayerController requestAudioFocusGranted failed"
    }
}
