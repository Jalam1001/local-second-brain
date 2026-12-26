import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersion = "0.3.3"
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
        // Native libraries are stored compressed (v0.3.2): the voice library made the APK 147 MB uncompressed, over
        // GitHub's 100 MB file limit for the test download; Android unpacks them once at install.
        jniLibs.useLegacyPackaging = true
        // Only arm64-v8a and x86_64 are shipped; the 32-bit folders of the two ONNX Runtime users would clash.
        jniLibs.excludes += listOf("lib/x86/**", "lib/armeabi-v7a/**")
    }
    lint { abortOnError = false }
}

// sherpa-onnx (voice in and out, v0.3.2), the build of its Android library with ONNX Runtime linked in statically,
// so it does not clash with the onnxruntime-android library the search models use. Downloaded once per build from
// the project's release and checked against its pinned SHA-256 (tools/voice-probe/results/results.json).
val sherpaVersion = "2.0.4"
val sherpaSha256 = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
val sherpaAar = layout.buildDirectory.file("sherpa/sherpa-onnx-static-link-onnxruntime-$sherpaVersion.aar")
val fetchSherpa = tasks.register("fetchSherpa") {
    val out = sherpaAar
    outputs.file(out)
    doLast {
        val f = out.get().asFile
        fun sha(x: File) = MessageDigest.getInstance("SHA-256").let { md ->
            x.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        if (f.isFile && sha(f) == sherpaSha256) return@doLast
        f.parentFile.mkdirs()
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-static-link-onnxruntime-$sherpaVersion.aar"
        URI(url).toURL().openStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        val got = sha(f)
        if (got != sherpaSha256) { f.delete(); throw GradleException("sherpa-onnx AAR checksum $got, expected $sherpaSha256") }
    }
}
tasks.named("preBuild") { dependsOn(fetchSherpa) }

dependencies {
    implementation(files(sherpaAar).builtBy(fetchSherpa))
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
    // v0.4.0 search storage option: sqlite-vector (Apache-2.0) and the SQLite build that loads it (Apache-2.0).
    implementation("com.github.requery:sqlite-android:3.49.0")
    implementation("ai.sqlite:vector:1.2.0")
}
