package com.prettygoodcomputing.m4

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TimePinTest {

    @Test
    fun everyCaseRunsWithQuietModeDaytimeAutoPlayAndTheNightRulesOff() {
        assertTrue(ApplicationProvider.getApplicationContext<Application>() is TestM4Application)
        val profile = M4Application.timeProfile
        assertFalse(profile.quietMode())
        assertFalse(profile.dayTimeAutoPlay())
        assertFalse(profile.nightTimeSilence())
        assertFalse(profile.nightTimeInteractiveRequired())
    }
}
