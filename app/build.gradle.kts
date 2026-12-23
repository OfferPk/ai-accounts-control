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
        versionCode = 33
        versionName = "1.33"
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
    // One AndroidX library only: WebKit, for per-account WebView
    // profiles in the Workspace (v1.30). No Compose, no network
    // library of our own; pages load in the system WebView and the
    // login stays only on this phone.
    implementation("androidx.webkit:webkit:1.12.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
