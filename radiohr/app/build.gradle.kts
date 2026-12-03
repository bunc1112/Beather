plugins {
    id("com.android.application")
}

// CI run number = versionCode, so every GitHub build installs as an update of the previous one.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
// Permanent signing key (from GitHub secrets). Without it the debug key is used.
val keystoreFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "hr.auto.radio"
    compileSdk = 35

    defaultConfig {
        applicationId = "hr.auto.radio"
        // Android 4.1+: old car head units. Newer APIs are used only behind version checks.
        minSdk = 16
        targetSdk = 35
        versionCode = 100 + buildNumber
        versionName = "2.0.$buildNumber"
        buildConfigField("long", "BUILD_TIME", "${System.currentTimeMillis()}L")
        buildConfigField("String", "REPO", "\"bunc1112/Beather\"")
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "beather"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 keeps only the parts of ExoPlayer we use (APK stays small, no multidex on old Android)
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystoreFile != null) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // ExoPlayer for quick station start on Android 5+. 1.4.1 is the last line that still
    // builds with minSdk 16; it is only used behind an API 21 check (see Engine.java).
    implementation("androidx.media3:media3-exoplayer:1.4.1")
}
