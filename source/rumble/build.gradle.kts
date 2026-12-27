plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "se.cuplex.bowerbird.rumble"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
    }
    // The networking library writes to Android's log, which tests don't have.
    testOptions.unitTests.isReturnDefaultValues = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar)
    api(project(":source:api"))
    implementation(libs.jsoup)
    implementation(libs.media3.hls)
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

// Tests named "Live" talk to the real Rumble, so they only run when asked for:
// ./gradlew :source:rumble:testDebugUnitTest -Plive
tasks.withType<Test>().configureEach {
    if (!providers.gradleProperty("live").isPresent) exclude("**/*LiveTest*")
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
