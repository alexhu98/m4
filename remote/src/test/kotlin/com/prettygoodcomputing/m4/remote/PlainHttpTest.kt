package com.prettygoodcomputing.m4.remote

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlainHttpTest {

    @Test
    @Covers(392)
    fun remoteTalksPlainHttpOnTheLocalNetwork() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(app.applicationInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0)
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        assertTrue(Manifest.permission.INTERNET in permissions.orEmpty())
        assertEquals("http", HttpRemoteClient.buildStatusUrl("192.0.2.13:8765", null)?.scheme)
    }
}
