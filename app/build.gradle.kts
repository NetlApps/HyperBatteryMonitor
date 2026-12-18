plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.batterymonitor.hyper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.batterymonitor.hyper"
        minSdk = 34
        targetSdk = 35
        versionCode = 5
        versionName = "1.0.4"

        // GitHub repository used for manual OTA update checks (Releases).
        buildConfigField("String", "UPDATE_REPO", "\"NetlApps/HyperBatteryMonitor\"")
    }

    signingConfigs {
        // Same key is used for local debug builds and for GitHub Actions release builds,
        // so an APK downloaded from GitHub Releases installs over the existing app.
        create("hbm") {
            storeFile = rootProject.file("keystore/hbm-release.jks")
            storePassword = System.getenv("HBM_STORE_PASSWORD") ?: "hbm-release-2026"
            keyAlias = System.getenv("HBM_KEY_ALIAS") ?: "hbm"
            keyPassword = System.getenv("HBM_KEY_PASSWORD") ?: "hbm-release-2026"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("hbm")
        }
        release {
            signingConfig = signingConfigs.getByName("hbm")
            isMinifyEnabled = false
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    // Real org.json implementation for JVM unit tests (android.jar only has stubs).
    testImplementation("org.json:json:20240303")
}
