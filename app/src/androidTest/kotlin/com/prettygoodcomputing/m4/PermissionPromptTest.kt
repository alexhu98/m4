package com.prettygoodcomputing.m4

import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.prettygoodcomputing.m4.core.StartupPermissions
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
@Covers(300)
class PermissionPromptTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    // M4 leaves its service running after the screen goes without an exit, as K4
    @After
    fun stopService() {
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    @Test
    fun firstStartAsksOnlyWhenAndroidHasSomethingToAsk() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val expected = StartupPermissions.toRequest(Build.VERSION.SDK_INT) {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            val prompt = device.wait(Until.hasObject(By.pkg(Pattern.compile(".*(permissioncontroller|packageinstaller)"))), 15000) == true
            if (prompt) device.pressBack()
            assertEquals("permissions to ask: $expected", expected.isNotEmpty(), prompt)
        }
    }
}
