plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.prettygoodcomputing.m4"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.prettygoodcomputing.m4"
        minSdk = 27
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "com.prettygoodcomputing.m4.M4TestRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // -PlookCheck=<png path> renders the player with its overlay, and the list beside it as <name>-list.png, at
            // the S26's size for the look check
            val lookCheck = project.findProperty("lookCheck")?.toString().orEmpty()
            it.systemProperty("m4.lookCheck", lookCheck)
            if (lookCheck.isNotEmpty()) {
                it.outputs.file(lookCheck)
                it.outputs.file(lookCheck.removeSuffix(".png") + "-list.png")
            }
        }
    }

    sourceSets {
        getByName("androidTest").assets.directories.add("src/test/resources")
    }
}

baselineProfile {
    saveInSrc = true
    automaticGenerationDuringBuild = false
}

tasks.named { it == "copyReleaseBaselineProfileIntoSrc" }.configureEach {
    doLast {
        val unmarkedMethodRule = Regex("(?m)^(?=[SP])")
        outputs.files.asFileTree.forEach { it.writeText(it.readText().replace(unmarkedMethodRule, "H")) }
    }
}

dependencies {
    implementation(project(":m4-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.ui)
    implementation(libs.media3.ui.compose)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.crashlytics)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    baselineProfile(project(":baselineprofile"))

    testImplementation(project(":test-fixtures"))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.media3.test.utils)
    testImplementation(libs.media3.test.utils.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)

    androidTestImplementation(project(":test-fixtures"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}
