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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.coroutines.android)
}
