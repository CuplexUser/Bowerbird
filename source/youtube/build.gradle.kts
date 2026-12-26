plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "se.cuplex.bowerbird.youtube"
    compileSdk {
        version = release(37)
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
}

dependencies {
    coreLibraryDesugaring(libs.desugar)
    api(libs.media3.exoplayer)
    implementation(libs.pipepipe.extractor)
    implementation(libs.nanojson)
    implementation(libs.media3.dash)
    implementation(libs.media3.hls)
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.coroutines.android)
}
