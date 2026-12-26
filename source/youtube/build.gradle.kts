plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "se.cuplex.bowerbird.youtube"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        buildConfig = true
    }
    // The extractor's networking library writes to Android's log, which tests don't have.
    testOptions.unitTests.isReturnDefaultValues = true
}

dependencies {
    coreLibraryDesugaring(libs.desugar)
    api(project(":source:api"))
    implementation(libs.pipepipe.extractor)
    implementation(libs.nanojson)
    implementation(libs.media3.dash)
    implementation(libs.media3.hls)
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

// These tests talk to the real YouTube, so they only run when asked for:
// ./gradlew :source:youtube:testDebugUnitTest -Plive
tasks.withType<Test>().configureEach {
    val live = providers.gradleProperty("live").isPresent
    onlyIf("needs -Plive") { live }
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
