package com.prettygoodcomputing.m4.streaming

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.streaming.ServerPaths
import com.prettygoodcomputing.m4.testing.Covers
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class StreamingSetupTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val servers = mutableListOf<MockWebServer>()

    private fun server(code: () -> Int): MockWebServer = MockWebServer().also { server ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse.Builder().code(code()).body("[]").build()
        }
        server.start()
        servers += server
    }

    private fun setServers(value: String) {
        app.getSharedPreferences(StreamingSetting.fileName(app), Context.MODE_PRIVATE).edit().putString(ServerPaths.KEY, value).commit()
    }

    private fun waitForActive(expected: String) {
        val deadline = System.currentTimeMillis() + 5_000
        while (M4Application.streamingServer.getActive() != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertEquals(expected, M4Application.streamingServer.getActive())
    }

    @After
    fun tearDown() {
        servers.forEach { it.close() }
    }

    @Test
    @Covers(81)
    fun theSettingIsEmptyUntilSetAndReadUnderK4sKey() {
        assertEquals("", StreamingSetting(app).value())
        assertEquals("", M4Application.streamingServer.primary())

        setServers("http://192.0.2.1:8003, http://192.0.2.2:8003/")

        assertEquals(listOf("http://192.0.2.1:8003/", "http://192.0.2.2:8003/"), M4Application.streamingServer.paths())
        assertEquals("${app.packageName}_preferences", StreamingSetting.fileName(app))
    }

    @Test
    @Covers(108)
    fun theServerIsLookedUpAgainWhenTheNetworkChanges() {
        val mainCode = AtomicInteger(503)
        val main = server { mainCode.get() }
        val backup = server { 200 }
        val mainPath = main.url("/").toString()
        val backupPath = backup.url("/").toString()
        setServers("$mainPath,$backupPath")
        val callbacks = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks
        assertEquals(1, callbacks.size)
        val network = ShadowNetwork.newInstance(1)

        callbacks.single().onAvailable(network)
        waitForActive(backupPath)

        mainCode.set(200)
        callbacks.single().onLost(network)
        waitForActive(mainPath)
    }

    @Test
    @Covers(110)
    fun plainHttpIsAllowedForTheServerAndStreams() {
        assertTrue(app.applicationInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0)
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        assertTrue(Manifest.permission.INTERNET in permissions.orEmpty())
    }
}
