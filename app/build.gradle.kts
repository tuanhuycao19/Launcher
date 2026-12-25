import java.time.Duration

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.glasstile.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.glasstile.launcher"
        minSdk = 28
        targetSdk = 35
        versionCode = 11
        versionName = "1.10"
    }

    // Play Protect refuses to install sideloaded apps that declare a notification listener or an
    // accessibility service, so only
    // "live" has it. "live" has to be installed with adb.
    flavorDimensions += "tiles"
    productFlavors {
        create("standard") { dimension = "tiles" }
        create("live") { dimension = "tiles" }
    }

    // Personal sideload key, deliberately not secret (same idea as Android's debug.keystore).
    // It is kept in the repo so that every build can be installed over the previous one.
    // Use a private key before publishing to a store.
    signingConfigs {
        create("sideload") {
            storeFile = file("sideload.keystore")
            storePassword = "android"
            keyAlias = "sideload"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("sideload") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("sideload")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.timeout.set(Duration.ofMinutes(5))
            it.maxParallelForks = 2
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("org.mockito:mockito-core:5.15.2")
}
