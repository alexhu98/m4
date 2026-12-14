package com.prettygoodcomputing.m4

import android.app.Application
import androidx.test.runner.AndroidJUnitRunner
import com.prettygoodcomputing.m4.testing.TimePin

/** Every emulator case's runner: M4's application gets the tests' time profile before any case runs (P5-D13). */
class M4TestRunner : AndroidJUnitRunner() {
    override fun callApplicationOnCreate(app: Application) {
        super.callApplicationOnCreate(app)
        M4Application.timeProfile = TimePin.profile(M4Application.preferences)
    }
}
