plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// Official-build flag: true exactly when the owner keystore is supplied via
// env (the same condition the signing config below uses). CI builds with the
// Tarique keystore get OFFICIAL_BUILD=true and enforce the in-app signature
// self-check; local/fallback builds keep the debug signature and skip it, so
// a test build can never be bricked by the check.
val officialBuild = !System.getenv("KEYSTORE_PATH").isNullOrBlank()

android {
    namespace = "com.saif.hisab"
    compileSdk = 34

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "bd.info.saif.culus"
        minSdk = 26
        targetSdk = 34
        versionCode = 22
        versionName = "3.2.17"
        buildConfigField("boolean", "OFFICIAL_BUILD", officialBuild.toString())
    }

    // Owner signing: CI supplies the Tarique keystore via env vars
    // (KEYSTORE_PATH / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD, backed
    // by GitHub Secrets). Without them, builds keep the default debug
    // signature so nothing breaks outside CI.
    signingConfigs {
        val ksPath = System.getenv("KEYSTORE_PATH")
        if (!ksPath.isNullOrBlank()) {
            create("owner") {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("owner")?.let { signingConfig = it }
        }
        release {
            // The shipped build is a proper RELEASE build (not debuggable):
            // signed with the owner keystore when CI supplies it.
            signingConfigs.findByName("owner")?.let { signingConfig = it }
            // R8 obfuscation + shrinking: the anti-tamper checks (and the
            // rest of the code) become far harder to locate and patch out.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.biometric:biometric:1.1.0")

    // Offline-first local database (Room) + coroutines.
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
