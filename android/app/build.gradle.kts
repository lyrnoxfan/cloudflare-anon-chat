import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp") version "2.0.21-1.0.28"
}

val roomVersion = "2.6.1"
val media3Version = "1.5.1"
val workVersion = "2.10.0"
val composeBomVersion = "2024.12.01"

fun releaseValue(envName: String, propertyName: String): String? =
    providers.environmentVariable(envName)
        .orElse(providers.gradleProperty(propertyName))
        .orNull
        ?.takeIf { it.isNotBlank() }

fun normalizeFingerprint(value: String): String =
    value.replace(":", "").replace(" ", "").trim().uppercase()

val releaseStoreFile = releaseValue("QINGLIAO_RELEASE_STORE_FILE", "qingliao.release.storeFile")
val releaseStorePassword = releaseValue("QINGLIAO_RELEASE_STORE_PASSWORD", "qingliao.release.storePassword")
val releaseKeyAlias = releaseValue("QINGLIAO_RELEASE_KEY_ALIAS", "qingliao.release.keyAlias")
val releaseKeyPassword = releaseValue("QINGLIAO_RELEASE_KEY_PASSWORD", "qingliao.release.keyPassword")
val releaseCertSha256 = releaseValue("QINGLIAO_RELEASE_CERT_SHA256", "qingliao.release.certSha256")

val releaseSigningValues = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
)
val releaseSigningConfigured = releaseSigningValues.all { it != null }
val releaseSigningPartiallyConfigured = releaseSigningValues.any { it != null } && !releaseSigningConfigured

if (releaseSigningPartiallyConfigured) {
    throw GradleException(
        "Release signing is partially configured. Set QINGLIAO_RELEASE_STORE_FILE, " +
            "QINGLIAO_RELEASE_STORE_PASSWORD, QINGLIAO_RELEASE_KEY_ALIAS and " +
            "QINGLIAO_RELEASE_KEY_PASSWORD together, or leave all of them unset for debug-only builds."
    )
}
if (releaseSigningConfigured && releaseCertSha256 == null) {
    throw GradleException(
        "QINGLIAO_RELEASE_CERT_SHA256 is required when release signing is configured."
    )
}

android {
    namespace = "com.lyrnox.qingliao"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lyrnox.qingliao"
        minSdk = 26
        targetSdk = 35
        versionCode = 207
        versionName = "2.0.7"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all { test ->
                test.maxHeapSize = "2g"
                test.testLogging {
                    events("passed", "skipped", "failed")
                    exceptionFormat = TestExceptionFormat.FULL
                }
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = false
        checkDependencies = false
        htmlReport = true
        xmlReport = true
        sarifReport = true
    }

    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation(platform("androidx.compose:compose-bom:$composeBomVersion"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    implementation("androidx.media3:media3-common:$media3Version")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")

    implementation("androidx.work:work-runtime-ktx:$workVersion")
    implementation("io.github.webrtc-sdk:android:125.6422.07")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.arch.core:core-testing:2.2.0")
    testImplementation("androidx.room:room-testing:$roomVersion")
    testImplementation("androidx.work:work-testing:$workVersion")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("app.cash.turbine:turbine:1.2.0")
    testImplementation(platform("androidx.compose:compose-bom:$composeBomVersion"))
    testImplementation("androidx.compose.ui:ui-test-junit4")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.room:room-testing:$roomVersion")
    androidTestImplementation("androidx.work:work-testing:$workVersion")
    androidTestImplementation(platform("androidx.compose:compose-bom:$composeBomVersion"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

tasks.register("printVersionInfo") {
    group = "help"
    description = "Prints versionName and versionCode for CI workflows."
    doLast {
        println("VERSION_NAME=${android.defaultConfig.versionName}")
        println("VERSION_CODE=${android.defaultConfig.versionCode}")
    }
}

val verifyReleaseCertificate = tasks.register("verifyReleaseCertificate") {
    group = "verification"
    description = "Builds the signed release APK and verifies its signing certificate SHA-256."
    if (releaseSigningConfigured) {
        dependsOn("packageRelease")
    }
    doLast {
        if (!releaseSigningConfigured) {
            throw GradleException(
                "Release signing secrets are not configured; only debug builds are available. Run assembleDebug."
            )
        }
        val apk = layout.buildDirectory.file("outputs/apk/release/app-release.apk").get().asFile
        if (!apk.isFile) {
            throw GradleException("Release APK not found: ${apk.absolutePath}")
        }
        val sdkDir = System.getenv("ANDROID_HOME")
            ?: System.getenv("ANDROID_SDK_ROOT")
            ?: androidComponents.sdkComponents.sdkDirectory.get().asFile.absolutePath
        val buildToolsRoot = File(sdkDir, "build-tools")
        val buildToolsDir = buildToolsRoot
            .listFiles()
            ?.filter { it.isDirectory && File(it, "apksigner").isFile }
            ?.maxByOrNull { it.name }
            ?: throw GradleException("apksigner not found under ${buildToolsRoot.absolutePath}")
        val process = ProcessBuilder(
            File(buildToolsDir, "apksigner").absolutePath,
            "verify",
            "--print-certs",
            apk.absolutePath,
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw GradleException("apksigner verification failed:\n$output")
        }
        val actual = Regex("""(?:Signer #1|V2 Signer):? certificate SHA-256 digest:\s*([0-9a-fA-F:]+)""")
            .find(output)
            ?.groupValues
            ?.get(1)
            ?: throw GradleException("Signer certificate SHA-256 not found in apksigner output:\n$output")
        val expected = normalizeFingerprint(releaseCertSha256!!)
        if (normalizeFingerprint(actual) != expected) {
            throw GradleException(
                "Release certificate SHA-256 mismatch: expected $expected, got ${normalizeFingerprint(actual)}"
            )
        }
        logger.lifecycle("Verified release certificate SHA-256: ${normalizeFingerprint(actual)}")
    }
}

if (releaseSigningConfigured) {
    tasks.matching { it.name == "assembleRelease" }.configureEach {
        finalizedBy(verifyReleaseCertificate)
    }
} else {
    tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
        doFirst {
            throw GradleException(
                "Release signing secrets are not configured; only debug builds are available. Run assembleDebug."
            )
        }
    }
}
