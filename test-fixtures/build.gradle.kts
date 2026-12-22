import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

dependencies {
    api(project(":m4-core"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    val features = rootProject.file("docs/features.json")
    inputs.file(features).withPathSensitivity(PathSensitivity.NONE).withPropertyName("features")
    systemProperty("m4.features", features.path)
    val baselineProfile = rootProject.file("app/src/release/generated/baselineProfiles/baseline-prof.txt")
    inputs.file(baselineProfile).withPathSensitivity(PathSensitivity.NONE).withPropertyName("baselineProfile")
    systemProperty("m4.baselineProfile", baselineProfile.path)
    mustRunAfter(":app:copyReleaseBaselineProfileIntoSrc")
}

tasks.register<JavaExec>("coverageReport") {
    group = "verification"
    description = "Lists ported rows in docs/features.json with no @Covers test; fails on tags it can't read or that point at Later, Drop or unknown rows (plan 5.4)."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.prettygoodcomputing.m4.testing.CoverageReportKt")
    args(
        rootProject.file("docs/features.json").path,
        layout.buildDirectory.file("reports/covers/coverage.md").get().asFile.path,
        rootDir.path,
        *rootProject.subprojects.map { it.projectDir.path }.toTypedArray(),
    )
}
