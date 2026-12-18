import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ver = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }

android {
    namespace = "com.navimusic.ytm"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.navimusic.ytm"
        minSdk = 26
        targetSdk = 34
        versionCode = ver.getProperty("versionCode").toInt()
        versionName = ver.getProperty("versionName")
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    // The key is a CI secret (NM_KEYSTORE_B64 and its passwords), never in the repo.
    signingConfigs {
        create("navimusic") {
            storeFile = file(System.getenv("NM_KEYSTORE") ?: "missing.jks")
            storePassword = System.getenv("NM_KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("NM_KEY_ALIAS") ?: "navimusic"
            keyPassword = System.getenv("NM_KEY_PASSWORD") ?: ""
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            // Without the secret (first runs): the debug key, so the build still installs.
            signingConfig = if (System.getenv("NM_KEYSTORE") != null) signingConfigs.getByName("navimusic") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
    buildFeatures { aidl = true }          // Waze Mod Data API (AIDL), from NaviMusic Bridge
}
