package com.prettygoodcomputing.m4.player

import android.content.Context
import android.provider.Settings
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.player.Brightness
import java.util.Calendar

/** What the brightness swipes on the list's toolbar and the player's right strip change. */
fun interface ScreenBrightness {
    fun step(brighter: Boolean)
}

/**
 * MainActivity.adjustBrightness and App.setScreenBrightness: the system's screen brightness, read on each swipe and
 * stepped as Brightness says, written only in Brightness's hours. Writing needs "Modify system settings", which M4
 * never asks for, as K4 (P3-D06): without it the write fails and is only logged. K4's brightness toast is built and
 * never shown, so nothing shows here either.
 */
class SystemBrightness(
    context: Context,
    private val log: M4Log,
    internal var hourOfDay: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) },
) : ScreenBrightness {
    private val resolver = context.contentResolver

    override fun step(brighter: Boolean) {
        val next = Brightness.next(read(), brighter)
        if (!Brightness.allowed(hourOfDay())) return
        try {
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, next)
        } catch (e: Exception) {
            log.w(TAG, "screen brightness $next not written", e)
        }
    }

    private fun read(): Int =
        try {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (e: Exception) {
            log.logException(TAG, e)
            -1
        }

    private companion object {
        const val TAG = "M4Brightness"
    }
}
