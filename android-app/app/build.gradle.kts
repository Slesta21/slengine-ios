plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.slesdrafts.slengine"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.slesdrafts.slengine"
        minSdk = 26
        targetSdk = 35
        // Every CI run gets a higher version code, so a new APK installs over the old one.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    signingConfigs {
        // Fixed hobby key (not for the Play Store): keeps the signature identical across builds,
        // so updates install without uninstalling first.
        create("hobby") {
            storeFile = file("slengine-hobby.jks")
            storePassword = "slengine-hobby"
            keyAlias = "slengine"
            keyPassword = "slengine-hobby"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("hobby")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        // JVM unit tests (no device): android.* calls return defaults instead of throwing.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
