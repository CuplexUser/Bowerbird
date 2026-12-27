import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing reads keystore.properties in the project root (git-ignored). Until it is filled in,
// release builds are left unsigned.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// The Google client for choosing a YouTube channel, from google-client.properties (git-ignored).
// Google knows that apps can't hide this kind of secret. Without it, Android's own sign-in is used.
val googleClient = Properties().apply {
    val file = rootProject.file("google-client.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// Opens the download of updates on the website, from update-key.properties (git-ignored).
val updateKey = Properties().apply {
    val file = rootProject.file("update-key.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// The version is set in version.properties in the project root.
val versionProperties = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

android {
    namespace = "se.cuplex.bowerbird"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "se.cuplex.bowerbird"
        minSdk = 26
        targetSdk = 36
        versionCode = versionProperties.getProperty("versionCode").trim().toInt()
        versionName = versionProperties.getProperty("versionName").trim()
        for ((field, key) in listOf(
            "GOOGLE_CLIENT_ID" to "clientId", "GOOGLE_CLIENT_SECRET" to "clientSecret",
        )) {
            buildConfigField("String", field, "\"${googleClient.getProperty(key).orEmpty().trim()}\"")
        }
        buildConfigField(
            "String", "UPDATE_KEY", "\"${updateKey.getProperty("updateKey").orEmpty().trim()}\"",
        )
    }

    signingConfigs {
        keystoreProperties.getProperty("storeFile")?.takeIf(String::isNotBlank)?.let { path ->
            create("release") {
                storeFile = rootProject.file(path)
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("META-INF/*.md", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/9/OSGI-INF/**", "META-INF/DEPENDENCIES")
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar)
    implementation(project(":core:data"))
    implementation(project(":core:player"))
    implementation(project(":source:youtube"))
    implementation(project(":source:rumble"))
    implementation(libs.okhttp)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.media3.ui)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.work)
    implementation(libs.play.services.auth)
}
