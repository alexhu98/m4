package com.prettygoodcomputing.m4.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.player.Brightness
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/** What the brightness swipes on the list's toolbar and the player's right strip change. */
fun interface ScreenBrightness {
    fun step(brighter: Boolean)
}

/**
 * MainActivity.adjustBrightness and App.setScreenBrightness: the system's screen brightness, read on each swipe and
 * stepped as Brightness says, written only in Brightness's hours. Writing needs "Modify system settings": without it a
 * step writes nothing, as K4's failed write, and opens Android's page for M4's access, once per app run, where K4 asks
 * for nothing (P3-D06, P3-D141); from the player, leaving it for the page stops the video and closes M4. K4's
 * brightness toast is built and never shown, so nothing shows here either.
 */
class SystemBrightness(
    private val context: Context,
    private val log: M4Log,
    internal var hourOfDay: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) },
    internal var canWrite: () -> Boolean = { Settings.System.canWrite(context) },
) : ScreenBrightness {
    private val resolver = context.contentResolver

    override fun step(brighter: Boolean) {
        val current = read()
        val next = Brightness.next(current, brighter)
        val hour = hourOfDay()
        log.v(TAG, "step() brighter = $brighter, $current to $next, hour = $hour")
        if (!Brightness.allowed(hour)) return
        if (!canWrite()) {
            log.w(TAG, "screen brightness $next not written: no Modify system settings")
            if (askedForAccess.compareAndSet(false, true)) openAccessPage()
            return
        }
        try {
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, next)
        } catch (e: Exception) {
            log.w(TAG, "screen brightness $next not written", e)
        }
    }

    private fun openAccessPage() {
        val page = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(page)
        } catch (e: Exception) {
            log.w(TAG, "no page for Modify system settings", e)
        }
    }

    private fun read(): Int =
        try {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (e: Exception) {
            log.logException(TAG, e)
            -1
        }

    internal companion object {
        private const val TAG = "M4Brightness"

        val askedForAccess = AtomicBoolean(false)
    }
}
