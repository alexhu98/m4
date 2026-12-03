package com.prettygoodcomputing.m4.remote

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.prettygoodcomputing.m4.core.remote.RemoteControl

/** The Remote's only vibration, the tick RemoteControl asks for. */
class Haptics(context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        context.getSystemService(Vibrator::class.java)
    }

    fun tick() {
        vibrator?.vibrate(
            VibrationEffect.createOneShot(RemoteControl.getTickDuration(Build.VERSION.SDK_INT), VibrationEffect.DEFAULT_AMPLITUDE)
        )
    }
}
