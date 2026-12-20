plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val ortVersion = "1.20.0"

dependencies {
    // ONNX Runtime: the Android app supplies onnxruntime-android (same
    // ai.onnxruntime package); desktop tests use the JVM build.
    compileOnly("com.microsoft.onnxruntime:onnxruntime:$ortVersion")
    implementation("org.jsoup:jsoup:1.18.3")
    // org.json is part of Android; desktop tests add the same package.
    compileOnly("org.json:json:20240303")

    testImplementation("com.microsoft.onnxruntime:onnxruntime:$ortVersion")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.47.1.0")
    testImplementation("org.json:json:20240303")
}

tasks.test {
    // Model-dependent tests read LSB_MODELS_DIR / LSB_DATASET_DIR and are
    // skipped (not failed) when those are absent.
    environment("LSB_MODELS_DIR", System.getenv("LSB_MODELS_DIR") ?: "")
    environment("LSB_DATASET_DIR", System.getenv("LSB_DATASET_DIR") ?: "")
    environment("LSB_REPORT_DIR", System.getenv("LSB_REPORT_DIR") ?: "")
    environment("LSB_REFERENCE_DIR", System.getenv("LSB_REFERENCE_DIR") ?: "")
    maxHeapSize = "3g"
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
