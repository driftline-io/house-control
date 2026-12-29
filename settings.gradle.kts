pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "house-app"
include(":core-ha")
include(":core-transport")
include(":feature-lights")
include(":feature-energy")
include(":feature-climate")
include(":app")
include(":launcher")
include(":wear")
include(":tv")
