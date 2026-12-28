plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.taz.glasskeys"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.taz.glasskeys"
        minSdk = 31
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }
    // Every real build is signed with the same private key, so updates keep the saved clips. The repo is public, so the key
    // itself lives in a GitHub secret and never in the code. Without it, builds are throwaway test builds.
    val key = file("release.keystore")
    signingConfigs {
        if (key.exists()) create("release") {
            storeFile = key
            storePassword = System.getenv("KEY_PASSWORD") ?: "glasskeyboard"
            keyAlias = "glasskeyboard"
            keyPassword = System.getenv("KEY_PASSWORD") ?: "glasskeyboard"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (key.exists()) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
}
