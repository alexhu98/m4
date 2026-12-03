# M4

M4 and M4 Remote: a Jetpack Compose and Media3 rewrite of K4 and K4 Remote, for Android.

- `app`: M4, the video player (`com.prettygoodcomputing.m4`).
- `remote`: M4 Remote (`com.prettygoodcomputing.m4.remote`).
- `m4-core`: the rules, in plain Kotlin with no Android code, so they can be unit tested.
- `test-fixtures`: shared test data and fakes, and the `@Covers` annotation that ties each test to feature numbers.
- `docs/features.json`: the numbered feature list (number, pick, phase and test type) that the coverage report reads.

Build and test: `./gradlew assembleDebug testDebugUnitTest :m4-core:test :test-fixtures:test`

M4 reports crashes and caught errors to Firebase Crashlytics. The build needs `app/google-services.json`, which is kept out of the repo: put your own copy there to build locally. CI writes it from the `GOOGLE_SERVICES_JSON` secret, so pull requests from forks, which get no secrets, fail that step.
