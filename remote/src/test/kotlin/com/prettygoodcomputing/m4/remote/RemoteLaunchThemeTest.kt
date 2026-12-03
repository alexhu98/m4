package com.prettygoodcomputing.m4.remote

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.ContextThemeWrapper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The starting window and the splash screen are black, so the Remote never flashes white as it opens. */
@RunWith(RobolectricTestRunner::class)
class RemoteLaunchThemeTest {

    private val app get() = RuntimeEnvironment.getApplication()

    private fun color(attr: Int): Int {
        val value = TypedValue()
        check(ContextThemeWrapper(app, R.style.Theme_M4Remote).theme.resolveAttribute(attr, value, true))
        return value.data
    }

    @Test
    fun theRemoteUsesItsOwnTheme() {
        assertEquals(R.style.Theme_M4Remote, app.applicationInfo.theme)
    }

    @Test
    fun startingWindowAndSplashScreenAreBlack() {
        val background = ContextThemeWrapper(app, R.style.Theme_M4Remote).theme
            .obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
            .use { it.getDrawable(0) }
        assertEquals(Color.BLACK, (background as ColorDrawable).color)
        assertEquals(Color.BLACK, color(android.R.attr.windowSplashScreenBackground))
    }
}
