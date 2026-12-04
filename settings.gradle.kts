pluginManagement {
    repositories {
        google()
        // Google's official Maven Central mirror first: Central rate-limits bursts of parallel
        // downloads (HTTP 429), which broke clean builds in CI-like environments.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google's official Maven Central mirror first: Central rate-limits bursts of parallel
        // downloads (HTTP 429), which broke clean builds in CI-like environments.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "foundry-os"

include(":app")
include(":core:model")
include(":core:designsystem")
include(":core:database")
include(":core:audio")
include(":core:sync")
include(":core:device")
