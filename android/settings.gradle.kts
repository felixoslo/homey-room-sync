// The Google Home SDK is installed into a local Maven repo; its location is set
// with HOME_SDK_MAVEN_REPO in local.properties (default: ../../tools/maven/repository).
val homeSdkRepo: String = java.util.Properties().run {
    val f = file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
    getProperty("HOME_SDK_MAVEN_REPO") ?: "../../tools/maven/repository"
}

pluginManagement {
    repositories {
        maven { url = uri(homeSdkRepo) }
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Local maven (.m2) repository:
        maven { url = uri(homeSdkRepo) }
        // Remote repositories:
        google()
        mavenCentral()
    }
}

rootProject.name = "Homey Room Sync"
include(":app")
 