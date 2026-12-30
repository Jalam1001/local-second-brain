import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersion = "0.4.1"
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
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DTINYASR_SRC=" + layout.buildDirectory.dir("tinyasr/src").get().asFile.absolutePath)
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
    // v0.4.0 search storage option: the SQLite build that can load the sqlite-vector extension (Apache-2.0).
    implementation("com.github.requery:sqlite-android:3.49.0")
}

// sqlite-vector (Apache-2.0, v0.4.0 search storage option). Its Android package names the library vector.so, which the
// installer does not unpack (only lib*.so files are), so the library is taken from the pinned package and shipped as
// libvector.so; the app loads it from its native library folder (SqliteVectorStorage).
val sqliteVectorVersion = "1.2.0"
val sqliteVectorSha256 = "9d91af972fa8cf03d395b0f9e37a173ef59f3383983c28703c0e442f1d77f3ad"
val sqliteVectorLibs = layout.buildDirectory.dir("sqlite-vector/jniLibs")
val fetchSqliteVector = tasks.register("fetchSqliteVector") {
    val out = sqliteVectorLibs
    outputs.dir(out)
    doLast {
        val dir = out.get().asFile
        val aar = File(dir.parentFile, "vector-$sqliteVectorVersion.aar")
        fun sha(x: File) = MessageDigest.getInstance("SHA-256").let { md ->
            x.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        if (!(aar.isFile && sha(aar) == sqliteVectorSha256)) {
            aar.parentFile.mkdirs()
            URI("https://repo1.maven.org/maven2/ai/sqlite/vector/$sqliteVectorVersion/vector-$sqliteVectorVersion.aar").toURL().openStream().use { i -> aar.outputStream().use { o -> i.copyTo(o) } }
            val got = sha(aar)
            if (got != sqliteVectorSha256) { aar.delete(); throw GradleException("sqlite-vector AAR checksum $got, expected $sqliteVectorSha256") }
        }
        ZipFile(aar).use { z ->
            for (abi in listOf("arm64-v8a", "x86_64")) {
                val e = z.getEntry("jni/$abi/vector.so") ?: throw GradleException("sqlite-vector has no $abi library")
                val dest = File(dir, "$abi/libvector.so"); dest.parentFile.mkdirs()
                z.getInputStream(e).use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
            }
        }
    }
}
android.sourceSets.getByName("main").jniLibs.srcDir(sqliteVectorLibs)

// TinyASR (Telegram's speech-to-text, Apache-2.0; v0.5.0, the tester's "additional option" of Dec 30): its Rust sources at
// a pinned commit, fetched file by file and checked against tinyasr/sources.txt (the repository also holds 1.3 GB of
// models, which the build does not need). CMake builds the library with cargo for each phone type (src/main/cpp).
val tinyasrCommit = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
val tinyasrSrc = layout.buildDirectory.dir("tinyasr/src")
val fetchTinyasr = tasks.register("fetchTinyasr") {
    val out = tinyasrSrc
    val list = file("tinyasr/sources.txt")
    inputs.file(list)
    outputs.dir(out)
    doLast {
        val dir = out.get().asFile
        fun sha(x: File) = MessageDigest.getInstance("SHA-256").let { md ->
            x.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        for (line in list.readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val (want, size, path) = line.trim().split(" ", limit = 3)
            val f = File(dir, path)
            if (f.isFile && f.length() == size.toLong() && sha(f) == want) continue
            f.parentFile.mkdirs()
            URI("https://raw.githubusercontent.com/dkaraush/tinyasr/$tinyasrCommit/$path").toURL().openStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            val got = sha(f)
            if (got != want) { f.delete(); throw GradleException("TinyASR $path checksum $got, expected $want") }
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchTinyasr) }
tasks.named("preBuild") { dependsOn(fetchSqliteVector) }
