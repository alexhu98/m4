plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.prettygoodcomputing.m4.baselineprofile"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    targetProjectPath = ":app"

    defaultConfig {
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main").assets.directories.add("../app/src/androidTest/assets")
    }
}

baselineProfile {
    useConnectedDevices = true
}

tasks.named { it.startsWith("connected") && it.endsWith("ReleaseAndroidTest") }.configureEach {
    val serial = providers.environmentVariable("ANDROID_SERIAL")
    doFirst {
        if (!serial.getOrElse("").matches(Regex("emulator-\\d+"))) {
            throw GradleException("no emulator: set ANDROID_SERIAL to a running emulator's serial, such as emulator-5554")
        }
    }
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
}
