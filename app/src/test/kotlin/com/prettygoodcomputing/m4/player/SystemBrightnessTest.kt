package com.prettygoodcomputing.m4.player

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Without "Modify system settings", a brightness swipe, dimmer or brighter, opens Android's page for M4's access, once
 * per run; the list and the player share the one SystemBrightness, and ScreenBrightnessTest swipes the player's strip.
 * The repeat button's toggle opens nothing.
 */
@RunWith(RobolectricTestRunner::class)
class SystemBrightnessTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private var access = false
    private var hour = 12
    private val brightness = SystemBrightness(application, log, hourOfDay = { hour }, canWrite = { access })

    @Before
    fun startARun() {
        SystemBrightness.askedForAccess.set(false)
        Settings.System.putInt(application.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 102)
    }

    @After
    fun endTheRun() = SystemBrightness.askedForAccess.set(false)

    private fun nextPage(): Intent? = shadowOf(application).nextStartedActivity

    private fun level(): Int = Settings.System.getInt(application.contentResolver, Settings.System.SCREEN_BRIGHTNESS)

    @Test
    @Covers(28)
    fun withoutAccessTheListsSwipeOpensTheAccessPageOncePerRunAndWritesNothing() {
        brightness.step(true)
        val page = nextPage()!!
        assertEquals(Settings.ACTION_MANAGE_WRITE_SETTINGS, page.action)
        assertEquals("package:${application.packageName}", page.dataString)
        assertTrue("from the application, in a task of its own", page.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(102, level())

        brightness.step(false)
        SystemBrightness(application, log, hourOfDay = { hour }, canWrite = { access }).step(true)
        assertNull("once per run, whichever screen's instance asks", nextPage())
        assertEquals(102, level())
    }

    @Test
    fun withoutAccessADimmerFirstSwipeAsksTooAndABrighterOneAfterItDoesnt() {
        brightness.step(false)
        assertEquals(Settings.ACTION_MANAGE_WRITE_SETTINGS, nextPage()?.action)
        assertEquals(102, level())
        SystemBrightness(application, log, hourOfDay = { hour }, canWrite = { access }).step(true)
        assertNull("the run's one ask was the dimmer swipe's", nextPage())
    }

    @Test
    fun outsideTheHoursNoPageOpens() {
        hour = 22
        brightness.step(true)
        hour = 7
        brightness.step(true)
        assertNull(nextPage())
        hour = 8
        brightness.step(true)
        assertEquals("the hours' first swipe still asks", Settings.ACTION_MANAGE_WRITE_SETTINGS, nextPage()?.action)
    }

    @Test
    fun withAccessTheSwipeWritesAndOpensNoPage() {
        access = true
        brightness.step(true)
        assertNull(nextPage())
        assertEquals(204, level())
    }

    @Test
    @Covers(257)
    fun theRepeatButtonsToggleStepsDimmerOnlyInTheHoursAndWithoutAccessOpensNothing() {
        brightness.toggle()
        assertNull("no page, as K4 (P4-D01)", nextPage())
        assertEquals(102, level())
        assertTrue("and later swipes still ask", !SystemBrightness.askedForAccess.get())

        access = true
        brightness.toggle()
        assertEquals(26, level())
        brightness.toggle()
        assertEquals(13, level())
        brightness.toggle()
        assertEquals("from below 26 straight to the brightest", 255, level())

        hour = 22
        brightness.toggle()
        assertEquals(255, level())
        hour = 7
        brightness.toggle()
        assertEquals(255, level())
        hour = 21
        brightness.toggle()
        assertEquals(204, level())
        assertNull(nextPage())
    }
}
