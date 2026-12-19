pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "AstraCode"
include(
    ":app",
    ":core-filesystem",
    ":feature-editor",
    ":feature-terminal",
    ":termux-core",
    ":core-connectors",
    ":core-buildengine",
)
