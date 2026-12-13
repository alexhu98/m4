package com.prettygoodcomputing.m4.player

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.session.PlaybackPendingIntentBuilder
import androidx.media3.session.SessionCommand
import com.google.common.collect.ImmutableList
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import java.util.WeakHashMap

/**
 * PlayerService.buildNotification while a file plays or is paused: Next file, Seek back, Seek forward and Stop, with
 * K4's "10" icons for files of 15 min or less, Seek back and Stop in the compact view, the file name as the only text,
 * local only, on K4's low-importance "Playing" channel. Media3 sets the rest as K4 does: a tap opens the session
 * activity, a swipe sends Stop, and while playing the elapsed time runs as a chronometer. Android 13 and later draw
 * the controls from the session instead: Seek back and Seek forward in the previous and next slots, and Next file and
 * Stop from [platformButtons].
 */
@OptIn(UnstableApi::class)
class PlayingNotification(private val context: Context, playingDuration: () -> Long) : MediaNotification.Provider {
    private val k4Buttons = K4Buttons(context, playingDuration).apply { setSmallIcon(R.drawable.ic_notification_icon) }

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val notification = k4Buttons.createNotification(mediaSession, mediaButtonPreferences, actionFactory) {
            onNotificationChangedCallback.onNotificationChanged(localAndK4Coloured(it))
        }
        return localAndK4Coloured(notification)
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean =
        k4Buttons.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        k4Buttons.notificationChannelInfo

    private fun localAndK4Coloured(media: MediaNotification): MediaNotification {
        media.notification.flags = media.notification.flags or Notification.FLAG_LOCAL_ONLY
        media.notification.color = context.getColor(R.color.color_primary_dark)
        return media
    }

    private class K4Buttons(private val context: Context, private val playingDuration: () -> Long) :
        DefaultMediaNotificationProvider(context, ::notificationId, CHANNEL_ID, R.string.channel_playing) {

        override fun getMediaButtons(
            session: MediaSession,
            playerCommands: Player.Commands,
            mediaButtonPreferences: ImmutableList<CommandButton>,
            showPauseButton: Boolean,
        ): ImmutableList<CommandButton> {
            val short = PlaybackRules.isShort(playingDuration())
            return ImmutableList.of(
                button(R.drawable.ic_media_next, R.string.media_next, Player.COMMAND_SEEK_FORWARD),
                button(
                    if (short) R.drawable.ic_media_seek_backward_10 else R.drawable.ic_media_seek_backward,
                    R.string.media_seek_backward,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    compactViewIndex = 0,
                ),
                button(
                    if (short) R.drawable.ic_media_seek_forward_10 else R.drawable.ic_media_seek_forward,
                    R.string.media_seek_forward,
                    Player.COMMAND_SEEK_TO_NEXT,
                ),
                button(R.drawable.ic_media_stop, R.string.media_stop, Player.COMMAND_STOP, compactViewIndex = 1),
            )
        }

        override fun getNotificationContentText(metadata: MediaMetadata): CharSequence? = null

        private fun button(
            @DrawableRes icon: Int,
            @StringRes name: Int,
            command: @Player.Command Int,
            compactViewIndex: Int? = null,
        ): CommandButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(icon)
            .setDisplayName(context.getString(name))
            .setPlayerCommand(command)
            .apply {
                if (compactViewIndex != null) setExtras(Bundle().apply { putInt(COMMAND_KEY_COMPACT_VIEW_INDEX, compactViewIndex) })
            }
            .build()
    }

    companion object {
        const val CHANNEL_ID = "com.prettygoodcomputing.m4.player_service_playing"
        private const val FIRST_NOTIFICATION_ID = 201
        private const val REQUEST_LAUNCH_APP = 201
        private val sessionNotificationIds = WeakHashMap<MediaSession, Int>()
        private var nextNotificationId = FIRST_NOTIFICATION_ID

        @Synchronized
        fun notificationId(session: MediaSession): Int = sessionNotificationIds.getOrPut(session) { nextNotificationId++ }

        @Synchronized
        fun notificationIdOrNull(session: MediaSession): Int? = sessionNotificationIds[session]

        // PlayerService.buildNotification with nothing playing: Play and Stop, both in the compact view, and no title,
        // under the session's own id, so the playing notification takes its place
        fun idle(context: Context, session: MediaSession, tapUrl: String): Notification {
            createChannel(context)
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("")
                .setContentIntent(tapIntent(context, tapUrl))
                .setSmallIcon(R.drawable.ic_notification_icon)
                .setColor(context.getColor(R.color.color_primary_dark))
                .addAction(mediaAction(context, session, R.drawable.ic_media_play, R.string.media_play, Player.COMMAND_PLAY_PAUSE))
                .addAction(mediaAction(context, session, R.drawable.ic_media_stop, R.string.media_stop, Player.COMMAND_STOP))
                .setLocalOnly(true)
                .setShowWhen(false)
                .setUsesChronometer(false)
                .setSilent(true)
                .setStyle(MediaStyleNotificationHelper.MediaStyle(session).setShowActionsInCompactView(0, 1))
                .build()
        }

        // Media3's shutdown notification, for a start the service takes to the foreground only to stop at once
        fun shutdown(context: Context): Notification {
            createChannel(context)
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_icon)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setSilent(true)
                .build()
        }

        private fun createChannel(context: Context) = NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.channel_playing))
                .build(),
        )

        // MediaButtonReceiver.buildMediaButtonPendingIntent: the button's key goes to the session through the service
        private fun mediaAction(
            context: Context,
            session: MediaSession,
            @DrawableRes icon: Int,
            @StringRes name: Int,
            command: @Player.Command Int,
        ) = NotificationCompat.Action(
            icon,
            context.getString(name),
            PlaybackPendingIntentBuilder(context, command, PlaybackService::class.java).setSessionId(session.id).build(),
        )

        // PlayerService.startNotification's custom actions, which Android 13 and later show beside the previous and
        // next slots; K4's Brightness button there waits for row 256
        fun platformButtons(context: Context): ImmutableList<CommandButton> = ImmutableList.of(
            platformButton(context, R.drawable.ic_media_next, R.string.media_next, PlaybackCommands.NEXT_FILE),
            platformButton(context, R.drawable.ic_media_stop, R.string.media_stop, PlaybackCommands.STOP),
        )

        private fun platformButton(context: Context, @DrawableRes icon: Int, @StringRes name: Int, command: SessionCommand) =
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(icon)
                .setDisplayName(context.getString(name))
                .setSessionCommand(command)
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()

        // PlayerService.buildNotification's content intent: opens M4 afresh with the playing file; auto play from it
        // waits for row 276
        fun tapIntent(context: Context, url: String): PendingIntent = PendingIntent.getActivity(
            context,
            REQUEST_LAUNCH_APP,
            launchIntent(context, url),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // also PlayerService.onPlayFromMediaId's launch of M4 on a car's pick
        fun launchIntent(context: Context, url: String): Intent {
            val intent = Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (url.isNotEmpty()) intent.data = Uri.parse(url)
            return intent
        }
    }
}
