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
    api(project(":remote-protocol"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.nanohttpd)
    testImplementation(project(":test-fixtures"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.withType<Test>().configureEach {
    // -Pk4Contract=<k4 host:port>/<code>,<m4 host:port>/<code> runs RemoteContractTest against both servers, every time
    val k4Contract = project.findProperty("k4Contract")?.toString().orEmpty()
    systemProperty("m4.k4Contract", k4Contract)
    if (k4Contract.isNotEmpty()) {
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
}
