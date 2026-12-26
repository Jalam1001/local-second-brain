pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.1.0"
        id("org.jetbrains.kotlin.jvm") version "2.1.0"
        id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        // requery's SQLite for Android, which can load the sqlite-vector extension (v0.4.0); only that group comes from here.
        maven("https://jitpack.io") { content { includeGroup("com.github.requery") } }
    }
}

rootProject.name = "local-second-brain"

// Platform-independent engine (discovery, classification, extraction,
// inference, indexing, retrieval) and the REST API. Both are plain
// Kotlin/JVM so they can be unit-tested on a desktop.
include(":core")
include(":api")

// The Android application. Skipped when LSB_JVM_ONLY is set, so the
// engine can be built and tested on machines without the Android SDK.
if (System.getenv("LSB_JVM_ONLY") == null) {
    include(":app")
    project(":app").projectDir = file("app/android")
}
