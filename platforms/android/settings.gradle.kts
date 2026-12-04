pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
// Explicit opt-in; the official Maven Central dependency remains the default.
val motoValhallaNextRepo = providers.gradleProperty("motoValhallaNextRepo").orNull
    ?.takeIf { it.isNotBlank() }

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (motoValhallaNextRepo != null) {
            exclusiveContent {
                forRepository {
                    maven {
                        url = uri(motoValhallaNextRepo)
                        metadataSources { mavenPom() }
                    }
                }
                filter {
                    includeVersion("io.github.rallista", "valhalla-mobile", "0.6.6-moto-abbd278e")
                }
            }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "moto-gps-android"
include(":app")
