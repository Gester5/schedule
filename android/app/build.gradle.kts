plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "ru.kchkpz.schedule"
    compileSdk = 34
    defaultConfig {
        applicationId = "ru.kchkpz.schedule"
        minSdk = 26
        targetSdk = 34
        versionCode = 23
        versionName = "1.0.14"
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            storeFile = file("release.keystore")
            storePassword = "ChkpzSchedule2026"
            keyAlias = "chkpz_release"
            keyPassword = "ChkpzSchedule2026"
        }
    }
    buildTypes {
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
