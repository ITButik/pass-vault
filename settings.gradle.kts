// Google's official mirror of Maven Central comes first, because Maven Central often limits cloud builds.
pluginManagement {
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral() }
}
rootProject.name = "pass-vault"
include(":core", ":storage", ":app", ":spy")
project(":spy").projectDir = file("tools/spy")
