package com.prettygoodcomputing.m4.player

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver

/**
 * K4's manifest MediaButtonReceiver: Android sends it a Play from a headset, a car or its own controls while M4's
 * session isn't active, and it starts the service with the press, whose playback resumption hands it to M4's started
 * screen (row 264). With no screen started, the service isn't started: nothing would play there, as K4's background
 * controller is disabled until something is pushed, and a service started into the foreground must post its
 * notification (P4-D69).
 */
@OptIn(UnstableApi::class)
class MediaButtonsReceiver : MediaButtonReceiver() {
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean = PlaybackService.screen != null
}
