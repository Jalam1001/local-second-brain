plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersion = "0.2.1"
val commitCount: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD"); workingDir = rootDir }.standardOutput.asText.get().trim().toInt()
}.getOrDefault(0)

android {
    namespace = "io.github.jalam1001.lsb.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.jalam1001.localsecondbrain"
        minSdk = 33
        targetSdk = 35
        // A higher number for every newer commit, so a newer build installs as an update over an older
        // one whichever workflow built it (the number of commits on main; CI checks out full history).
        versionCode = 110_000 + maxOf(commitCount, System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = appVersion
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release")
                cppFlags += listOf("-O3")
            }
        }
    }

    // llama.cpp, built from source at a pinned release (src/main/cpp/CMakeLists.txt).
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        // A stable key committed to the repository so every build installs over the
        // previous one. It is a public test key, not a secret (docs/installation.md).
        create("release") {
            storeFile = file("keystore/lsb-release.jks")
            storePassword = "lsb-public-key"
            keyAlias = "lsb"
            keyPassword = "lsb-public-key"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module")
        jniLibs.useLegacyPackaging = false
    }
    lint { abortOnError = false }
}

dependencies {
    implementation(project(":api")) {
        exclude(group = "org.json", module = "json") // Android ships org.json
    }
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
}
