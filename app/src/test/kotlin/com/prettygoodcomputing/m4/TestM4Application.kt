package com.prettygoodcomputing.m4

import com.prettygoodcomputing.m4.testing.TimePin

/** Every Robolectric case's application (robolectric.properties): M4's, with the tests' time profile (P5-D13). */
class TestM4Application : M4Application() {
    override fun onCreate() {
        super.onCreate()
        timeProfile = TimePin.profile(preferences)
    }
}
