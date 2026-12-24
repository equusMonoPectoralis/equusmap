plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.equusmap"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "io.github.equusmap"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"
    }
    // The release key never enters the repository: its path and passwords come from the environment.
    val keyFile = System.getenv("EQUUSMAP_KEYSTORE")
    signingConfigs {
        if (keyFile != null) create("release") {
            storeFile = file(keyFile)
            storePassword = System.getenv("EQUUSMAP_KEYSTORE_PASSWORD")
            keyAlias = "equusmap"
            keyPassword = System.getenv("EQUUSMAP_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Its rules keep hundreds of classes for an interface that this app does not use.
            optimization { keepRules { ignoreFrom("io.github.rallista:valhalla-mobile") } }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    // One small file per kind of phone, and one that fits all.
    splits {
        abi {
            isEnable = providers.gradleProperty("splitApks").isPresent
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
    // Removes the debug symbols of the native libraries: 130 MB become 8 MB.
    ndkVersion = "28.2.13676358"
    packaging {
        // Only old emulators use 32-bit Intel, and Android no longer runs on the others.
        jniLibs.excludes += setOf("lib/x86/**", "lib/armeabi/**", "lib/mips/**", "lib/mips64/**")
        // Compressed: the files to download are half as large, and the phone only keeps the engines it can run.
        jniLibs.useLegacyPackaging = true
        // One copy of each licence is enough.
        resources.excludes += "META-INF/androidx/**/LICENSE.txt"
    }
    // The libraries bring their texts in 80 languages.
    androidResources { localeFilters += setOf("en", "fr", "kab") }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // F-Droid rejects the encrypted dependency block added by the Android plugin.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    lint { warningsAsErrors = false; abortOnError = true }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.preview)
    implementation(libs.activity.compose)
    implementation(libs.ferrostar.core)
    implementation(libs.maplibre)
    implementation(libs.okhttp)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.zxing)
    implementation(libs.serialization.json)
    implementation(libs.splash)
    implementation(libs.valhalla)
    // Named by a constructor of the engine, which brings it only at run time.
    compileOnly(libs.moshi)
    implementation(libs.car)
    // Lets the emulator of a car run a debug build.
    debugImplementation(libs.car.automotive)
    coreLibraryDesugaring(libs.desugar)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
}
