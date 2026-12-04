import java.security.MessageDigest
import java.util.zip.ZipFile

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

// Default to the frozen, checked-in engine. A missing bundle is an error,
// not an implicit rollback. Official 0.6.6 is an explicit build-time choice.
val motoValhallaOfficial = providers.gradleProperty("motoValhallaOfficial")
    .orNull?.toBooleanStrict() ?: false
val motoValhallaBundle = file("../../third_party/valhalla-next")
val motoValhallaVersion = "0.6.6-moto-abbd278e"
if (!motoValhallaOfficial) {
    val manifest = motoValhallaBundle.resolve("SHA256SUMS")
    check(manifest.isFile) {
        "Valhalla Next bundle missing. See docs/VALHALLA_NEXT.md; " +
            "use -PmotoValhallaOfficial=true only for explicit rollback."
    }
    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    val lines = manifest.readLines().filter { it.isNotBlank() }
    val entries = lines.associate {
        val fields = it.split("  ", limit = 2)
        check(fields.size == 2 && fields[0].matches(Regex("[0-9a-f]{64}"))) {
            "Invalid Valhalla Next manifest entry"
        }
        fields[1] to fields[0]
    }
    check(entries.size == lines.size) { "Duplicate Valhalla Next manifest entries" }
    val maven = "maven/io/github/rallista/valhalla-mobile/$motoValhallaVersion"
    val aar = "$maven/valhalla-mobile-$motoValhallaVersion.aar"
    val pom = "$maven/valhalla-mobile-$motoValhallaVersion.pom"
    check(aar in entries && pom in entries &&
        entries.keys.any { it.startsWith("assets/valhalla-next-licenses/") }) {
        "Incomplete Valhalla Next manifest"
    }
    // Hash the full immutable bundle before Gradle resolves any dependency.
    val actual = motoValhallaBundle.walkTopDown().filter { it.isFile && it != manifest }
        .map { it.relativeTo(motoValhallaBundle).invariantSeparatorsPath }.toSet()
    check(actual == entries.keys) { "Valhalla Next bundle file list differs from manifest" }
    for ((relative, hash) in entries) {
        val member = motoValhallaBundle.resolve(relative)
        check(member.isFile && sha256(member.readBytes()) == hash) {
            "Valhalla Next SHA256 mismatch: $relative"
        }
    }
    // The JNI hashes are independently pinned to the actual pilot builds.
    ZipFile(motoValhallaBundle.resolve(aar)).use { zip ->
        val pins = mapOf(
            "arm64-v8a" to "4dcb49f7c607919a19160925b6e5c0adb99764e9f7fbca02136f8e50ec07fb3c",
            "x86_64" to "1a6cc12183a09183fb34c6295d2196fb5c7fc544d39d7832e3c8563bb0a7ff0e"
        )
        for ((abi, hash) in pins) {
            val entry = zip.getEntry("jni/$abi/libvalhalla-wrapper.so")
                ?: error("Valhalla Next missing ABI $abi")
            check(zip.getInputStream(entry).use { sha256(it.readBytes()) } == hash) {
                "Valhalla Next native SHA256 mismatch: $abi"
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (!motoValhallaOfficial) {
            exclusiveContent {
                forRepository {
                    maven {
                        url = uri(motoValhallaBundle.resolve("maven"))
                        metadataSources { mavenPom() }
                    }
                }
                filter {
                    includeVersion("io.github.rallista", "valhalla-mobile", motoValhallaVersion)
                }
            }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "moto-gps-android"
include(":app")
