pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "OrihonYoru"
include(":core", ":app")
include(":yoru_first", ":yoru_second")
project(":yoru_first").projectDir = file("assetpacks/yoru_first")
project(":yoru_second").projectDir = file("assetpacks/yoru_second")

