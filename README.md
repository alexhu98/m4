# M4

M4 and M4 Remote: a Jetpack Compose and Media3 rewrite of K4 and K4 Remote, for Android.

- `app`: M4, the video player (`com.prettygoodcomputing.m4`).
- `remote`: M4 Remote (`com.prettygoodcomputing.m4.remote`).
- `remote-protocol`: the requests and replies M4 Remote and the player exchange, copied from K4's module of the same name; plain Kotlin.
- `m4-core`: the rules, in plain Kotlin with no Android code, so they can be unit tested.
- `test-fixtures`: shared test data and fakes, and the `@Covers` annotation that ties each test to feature numbers.
- `baselineprofile`: generates M4's baseline profile on an API 36 emulator, run by hand with `ANDROID_SERIAL=<the emulator's serial> ./gradlew :app:generateReleaseBaselineProfile`; it refuses to run on a phone. CI and the nightly never run it.
- `docs/features.json`: the numbered feature list (number, pick, phase and test type) that the coverage report reads.

Build and test: `./gradlew assembleDebug :app:assembleRelease testDebugUnitTest :m4-core:test :remote-protocol:test :test-fixtures:test :app:assembleDebugAndroidTest :remote:assembleDebugAndroidTest`

M4 reports crashes and caught errors to Firebase Crashlytics. The build needs `app/google-services.json`, which is kept out of the repo: put your own copy there to build locally. CI writes it from the `GOOGLE_SERVICES_JSON` secret, so pull requests from forks, which get no secrets, fail that step.
