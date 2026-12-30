plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The same code makes a second app: SLES_EDITION=frost builds "Slengine Frost" by Articuno227 (see model/Edition.kt).
val frost = System.getenv("SLES_EDITION") == "frost"

android {
    namespace = "com.slesdrafts.slengine"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.slesdrafts.slengine" + if (frost) ".frost" else ""
        buildConfigField("boolean", "FROST", "$frost")
        minSdk = 26
        targetSdk = 35
        // Every CI run gets a higher version code, so a new APK installs cleanly over the old one.
        versionCode = (System.getenv("SLES_VERSION") ?: System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        // 32-bit Intel phones do not exist any more; x86_64 stays for Chromebooks and the emulator test.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        versionName = "1.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    signingConfigs {
        // Old hobby key, public in this repository. It stays only because installed versions know it: signing/sign.sh
        // adds the secret key (GitHub secret ANDROID_KEY) on top. Never publish an APK with this key alone.
        create("hobby") {
            storeFile = file("slengine-hobby.jks")
            storePassword = "slengine-hobby"
            keyAlias = "slengine"
            keyPassword = "slengine-hobby"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("hobby")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    if (frost) for (type in listOf("release", "debug")) sourceSets.getByName(type).res.srcDir("src/frost/res")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // JVM unit tests: android.jar stubs return defaults instead of throwing.
        unitTests.isReturnDefaultValues = true
        // Screenshot tests (Robolectric) need the real resources and fonts.
        unitTests.isIncludeAndroidResources = true
    }
    packaging {
        // Direct download instead of the Play Store: compressed libraries halve the APK.
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
