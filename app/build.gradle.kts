plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "pk.offer.aiaccounts"
    compileSdk = 34

    defaultConfig {
        applicationId = "pk.offer.aiaccounts"
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "1.10"
    }

    // One fixed signing key for every version, from v1.0 onward, so each new
    // APK installs over the old one. app/debug.keystore is a PKCS12 keystore
    // (password "android", alias "androiddebugkey") committed on purpose,
    // the same approach as babar's other apps. NEVER replace this file:
    // a different key would break update-over-install for everyone.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            storeFile = file("debug.keystore")
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            isShrinkResources = false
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
    // Framework only at runtime: no AndroidX, no Compose, no network library.
    // The app has no INTERNET permission; data never leaves the phone.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
