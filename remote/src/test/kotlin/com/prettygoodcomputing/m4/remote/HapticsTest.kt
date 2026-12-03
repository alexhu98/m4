package com.prettygoodcomputing.m4.remote

import android.Manifest
import android.content.pm.PackageManager
import android.os.Vibrator
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class HapticsTest {

    @Test
    @Covers(375)
    fun tickIsAThirtyMillisecondVibration() {
        val app = RuntimeEnvironment.getApplication()
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        assertTrue(Manifest.permission.VIBRATE in permissions.orEmpty())
        Haptics(app).tick()
        val vibrator = shadowOf(app.getSystemService(Vibrator::class.java))
        assertTrue(vibrator.isVibrating)
        assertEquals(30L, vibrator.milliseconds)
    }
}
