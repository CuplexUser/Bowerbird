plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "se.cuplex.bowerbird.player"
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
    api(project(":source:api"))
    api(libs.media3.session)
    implementation(libs.androidx.core.ktx)
    implementation(libs.media3.hls)
}
