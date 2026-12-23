// Only for the emulator test: shows a draft screenshot full screen, so Live has something real to read. Never released.
plugins { id("com.android.application") }

android {
    namespace = "com.slesdrafts.testscreen"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.slesdrafts.testscreen"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1"
    }
    sourceSets["main"].assets.srcDir("../../app/src/test/resources/screens")
}
