plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "se.cuplex.bowerbird.source"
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
    api(project(":core:model"))
    api(libs.media3.exoplayer)
    api(libs.coroutines.android)
}
