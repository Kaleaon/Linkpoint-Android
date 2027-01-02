pluginManagement {
    if (file("build-logic").isDirectory) {
        includeBuild("build-logic")
    }
    repositories {
        maven { url = java.net.URI("https://maven-central.storage-download.googleapis.com/maven2/") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = java.net.URI("https://maven-central.storage-download.googleapis.com/maven2/") }
        google()
        mavenCentral()
    }
}

rootProject.name = "linkpoint-android"

buildCache {
    local {
        isEnabled = true
        // Gradle 9.9.4 forbids setting caches.*.setRemoveUnusedEntriesAfterDays(...)
        // in settings.gradle.kts; CI applies retention via
        // tools/ci/gradle-cache-retention.init.gradle.kts.
        isPush = providers.gradleProperty("linkpoint.buildCachePush").orNull?.toBoolean() ?: true
    }
}

val hasLocalTestSuites =
    file("app/src/test").isDirectory ||
        file("viewer-contracts/src/test").isDirectory ||
        file("world/src/test").isDirectory ||
        file("viewer-data/src/test").isDirectory ||
        file("media-audio/src/test").isDirectory ||
        file("viewer-host/src/test").isDirectory ||
        file("viewer-theme/src/test").isDirectory ||
        file("viewer-ui-state/src/test").isDirectory ||
        file("viewer-ui-components/src/test").isDirectory ||
        file("viewer-host-ui/src/test").isDirectory ||
        file("feature-build-studio/src/test").isDirectory ||
        file("feature-settings/src/test").isDirectory ||
        file("feature-inventory/src/test").isDirectory ||
        file("feature-social/src/test").isDirectory ||
        file("feature-world-tools/src/test").isDirectory ||
        file("wear-contract/src/test").isDirectory ||
        file("core/src/test").isDirectory ||
        file("mockgrid").isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
include(":wear-contract")
if (!isImportBuild && file("test-support/build.gradle.kts").isFile) {
    include(":test-support")
}
include(":core")
if (!isImportBuild && file("mockgrid/build.gradle.kts").isFile) {
    include(":mockgrid")
}
if (providers.gradleProperty("linkpoint.jvmOnly").orNull?.toBoolean() != true) {
    include(":viewer-contracts")
    include(":world")
    include(":viewer-data")
    include(":media-audio")
    include(":viewer-host")
    include(":viewer-theme")
    include(":viewer-ui-state")
    include(":viewer-ui-components")
    include(":viewer-host-ui")
    include(":feature-build-studio")
    include(":feature-settings")
    include(":feature-inventory")
    include(":feature-social")
    include(":feature-world-tools")
    if (!isImportBuild && file("compose-test-support/build.gradle.kts").isFile) {
        include(":compose-test-support")
    }
    include(":app")
    if (!isImportBuild && file("wear/build.gradle.kts").isFile) {
        include(":wear")
    }
    if (!isImportBuild && file("macrobenchmark/build.gradle.kts").isFile) {
        include(":macrobenchmark")
    }
}
