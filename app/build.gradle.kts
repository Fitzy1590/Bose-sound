plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.fitzy.beampresets"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fitzy.beampresets"
        minSdk = 26
        targetSdk = 35
        // CI passes -PversionCode=<run number> so every build is newer than the last.
        val code = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionCode = code
        versionName = "0.1.$code"
    }

    // A fixed debug key, committed on purpose, so every CI build is signed the
    // same way and a new APK installs over the old one on the Shield and phone.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
