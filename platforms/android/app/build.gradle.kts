import java.util.zip.ZipFile
import org.gradle.api.tasks.PathSensitivity

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

// Frozen repository bundle by default; official engine only on explicit rollback.
val motoValhallaNext = !(providers.gradleProperty("motoValhallaOfficial")
    .orNull?.toBooleanStrict() ?: false)
val motoValhallaMobileVersion = if (motoValhallaNext) "0.6.6-moto-abbd278e" else "0.6.6"

// MN06 native rebuild is debug-only and opt-in so clean clones/CI build using
// the verified frozen Valhalla Next bundle without a private local wrapper tree.
// Pass -PmotoMn06Enabled=true when rebuilding libvalhalla-wrapper.so with MN06 JNI.
val motoMn06Enabled = motoValhallaNext &&
    (providers.gradleProperty("motoMn06Enabled").orNull?.toBooleanStrict() ?: false)
val mn06Repo = rootProject.file("../..")
val mn06NativeDir = mn06Repo.resolve("scripts/diagnostics/motomap_next/native")
val mn06Aar = layout.buildDirectory.file("mn06/valhalla-mobile-mn06.aar")
val mn06Manifest = layout.buildDirectory.file("mn06/valhalla-mobile-mn06.json")
val mn06FrozenDir = mn06Repo.resolve(
    "third_party/valhalla-next/maven/io/github/rallista/valhalla-mobile/0.6.6-moto-abbd278e")
val prepareMn06Wrapper = tasks.register<Exec>("prepareMn06Wrapper") {
    description = "Build the pinned ARM64 Valhalla wrapper with debug MN06 JNI"
    group = "build"
    onlyIf { motoMn06Enabled }
    // Use absolute source files, not paths relative to app/.
    inputs.files(fileTree(mn06NativeDir) { include("*.cpp", "*.h", "*.cmake", "*.py", "*.sh") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(mn06FrozenDir.resolve("valhalla-mobile-0.6.6-moto-abbd278e.aar"),
        mn06FrozenDir.resolve("valhalla-mobile-0.6.6-moto-abbd278e.pom"))
    inputs.property("wrapperRoot", providers.environmentVariable("MOTO_MN06_WRAPPER_ROOT").orElse(""))
    inputs.property("ndkOverride", providers.environmentVariable("MOTO_MN06_NDK").orElse(""))
    outputs.files(mn06Aar, mn06Manifest)
    workingDir(mn06Repo)
    val script = "scripts/diagnostics/motomap_next/native/prepare_mn06_wrapper.sh"
    val out = mn06Aar.get().asFile.relativeTo(mn06Repo).invariantSeparatorsPath
    if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        val forwarded = listOf("MOTO_MN06_WRAPPER_ROOT", "MOTO_MN06_NDK")
            .filter { !System.getenv(it).isNullOrBlank() }
        val wslEnv = (System.getenv("WSLENV") ?: "").split(':').filter { it.isNotBlank() }
        val additions = forwarded.filter { name -> wslEnv.none { it.substringBefore('/') == name } }
        if (additions.isNotEmpty()) environment("WSLENV", (wslEnv + additions.map { "$it/u" }).joinToString(":"))
        commandLine("wsl.exe", "--cd", mn06Repo.absolutePath, "bash", script, out)
    } else {
        commandLine("bash", script, out)
    }
}
val mn06DebugDependency = files(mn06Aar).builtBy(prepareMn06Wrapper)

// The frozen AAR's native hashes remain checked in settings.gradle.kts.
// When MN06 rebuild is explicitly enabled, check that the generated wrapper is
// what the debug APK actually ships; x86_64 must stay the frozen fallback.
if (motoMn06Enabled) {
    tasks.matching { it.name == "preDebugBuild" || it.name == "preDebugUnitTestBuild" }
        .configureEach { dependsOn(prepareMn06Wrapper) }
    tasks.matching { it.name == "assembleDebug" }.configureEach {
        doLast {
            val archive = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk").get().asFile
            ZipFile(mn06Aar.get().asFile).use { aar ->
                ZipFile(archive).use { apk ->
                    for (abi in listOf("arm64-v8a", "x86_64")) {
                        val input = aar.getEntry("jni/$abi/libvalhalla-wrapper.so")
                            ?: error("MN06 AAR missing $abi")
                        val output = apk.getEntry("lib/$abi/libvalhalla-wrapper.so")
                            ?: error("MN06 APK missing $abi")
                        check(aar.getInputStream(input).use { it.readBytes() }.contentEquals(
                            apk.getInputStream(output).use { it.readBytes() })) {
                            "MN06 APK wrapper differs from the checked AAR: $abi"
                        }
                    }
                    check(apk.entries().asSequence().none {
                        it.name.endsWith("/libmotomap-mn06.so")
                    }) { "Old standalone MN06 library must not be packaged" }
                }
            }
        }
    }
}


// The CI run number is monotonically increasing across builds in this repo.
// Keep the applicationId unchanged so Android sees a regular app update.
val motoVersionCode = System.getenv("MOTO_GPS_VERSION_CODE")
    ?.toIntOrNull()?.takeIf { it > 0 } ?: 2

// For updateable APKs, configure a persistent signing key in GitHub Secrets.
// No private keys or passwords are stored in source control.
val signingStorePath = System.getenv("MOTO_GPS_KEYSTORE_PATH")
val signingStorePassword = System.getenv("MOTO_GPS_KEYSTORE_PASSWORD")
val signingKeyAlias = System.getenv("MOTO_GPS_KEY_ALIAS")
val signingKeyPassword = System.getenv("MOTO_GPS_KEY_PASSWORD")
val persistentSigning = listOf(
    signingStorePath, signingStorePassword, signingKeyAlias, signingKeyPassword
).all { !it.isNullOrBlank() }
if (!signingStorePath.isNullOrBlank() && !persistentSigning) {
    error("Firma Android incompleta: configurare tutte le credenziali del keystore")
}


android {
    namespace = "com.motogps.android"
    // zstd-jni >=1.5.7-13 requires Android API 37 for AAR metadata.
    compileSdk = 37
    // NDK r28+ links 16 KiB-compatible ELF LOAD segments by default.
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.motogps.android"
        minSdk = 26
        targetSdk = 35
        versionCode = motoVersionCode
        versionName = "1.0.$motoVersionCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "VALHALLA_STREET_HINT", motoValhallaNext.toString())

        if (motoValhallaNext) {
            // Both native replacements are verified; do not mix engines across ABIs.
            ndk { abiFilters.addAll(listOf("arm64-v8a", "x86_64")) }
        }

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
            }
        }
    }

    if (motoValhallaNext) {
        sourceSets.getByName("main").assets.directories.add(rootProject.file("../../third_party/valhalla-next/assets").absolutePath)
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs {
        if (persistentSigning) {
            create("motoGpsPersistent") {
                storeFile = file(requireNotNull(signingStorePath))
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // MN06 JNI is built only for ARM64 and opt-in via -PmotoMn06Enabled=true.
            buildConfigField("boolean", "MN06_ENABLED", motoMn06Enabled.toString())
            versionNameSuffix = if (motoMn06Enabled) "-MN13-C7b6.5-RC5" else "-C7b6.5-RC5"
            // Keep using the familiar debug artifact, but sign it with the
            // same private key on every CI run once the secrets are configured.
            if (persistentSigning) {
                signingConfig = signingConfigs.getByName("motoGpsPersistent")
            }
        }
        release {
            versionNameSuffix = "-RC5"
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (persistentSigning) {
                signingConfig = signingConfigs.getByName("motoGpsPersistent")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// AGP 9 built-in Kotlin inherits Java 17 from android.compileOptions.

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.8.2")
    // Aligned with valhalla-mobile-0.6.6-moto-abbd278e.pom across debug and release.
    implementation("androidx.core:core-ktx:1.13.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.11.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.2.1")
    implementation("org.json:json:20231013")
    implementation("org.osmdroid:osmdroid-android:6.1.18")
    // Newer upstream prebuilt wrapper (NDK 29 build); must pass APK ELF audit.
    if (motoMn06Enabled) {
        releaseImplementation("io.github.rallista:valhalla-mobile:$motoValhallaMobileVersion")
        debugImplementation(mn06DebugDependency)
        // Transitive runtime dependencies absent from the local rebuilt file AAR.
        debugRuntimeOnly("com.squareup.moshi:moshi-kotlin:1.15.1")
        debugRuntimeOnly("com.squareup.moshi:moshi-adapters:1.15.1")
    } else {
        implementation("io.github.rallista:valhalla-mobile:$motoValhallaMobileVersion")
    }
    implementation("io.github.rallista:valhalla-models:0.6.0")
    implementation("io.github.rallista:valhalla-models-config:0.6.0")
    implementation("com.stadiamaps:osrm-openapi:0.0.10")
    // 1.5.7-13 upgrades the Android AAR build to NDK 29. Older -12 emits
    // Android 16 KiB page-size compatibility warnings on ARM64.
    // Keep Android and JVM test versions in sync.
    implementation("com.github.luben:zstd-jni:1.5.7-13@aar")
    testImplementation("com.github.luben:zstd-jni:1.5.7-13")

    // BERTino is the sole NLU runtime; frozen model assets belong to src/main/assets/motonlu.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
