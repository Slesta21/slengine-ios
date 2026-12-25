pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Slengine"
include(":app")

// Helper app of the emulator test (emulator/test.py).
include(":screen")
project(":screen").projectDir = file("emulator/screen")
