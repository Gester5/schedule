import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProps = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.isFile) propsFile.inputStream().use { load(it) }
}

fun signingProp(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty(propName)?.takeIf { it.isNotBlank() }

android {
    namespace = "ru.kchkpz.schedule"
    compileSdk = 34
    defaultConfig {
        applicationId = "ru.kchkpz.schedule"
        minSdk = 26
        targetSdk = 34
        versionCode = 56
        versionName = "3.0.5"
    }
    signingConfigs {
        create("release") {
            val sf = signingProp("RELEASE_STORE_FILE", "storeFile") ?: "release.keystore"
            val sp = signingProp("RELEASE_STORE_PASS", "storePassword")
            val ka = signingProp("RELEASE_KEY_ALIAS", "keyAlias")
            val kp = signingProp("RELEASE_KEY_PASS", "keyPassword")
            if (sp != null && ka != null && kp != null) {
                storeFile = file(sf)
                storePassword = sp
                keyAlias = ka
                keyPassword = kp
            }
        }
    }
    buildTypes {
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
            val relCfg = signingConfigs.getByName("release")
            if (relCfg.storeFile != null && relCfg.storeFile!!.exists()) {
                signingConfig = relCfg
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
