pluginManagement {
    repositories {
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

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "NexusRemote"

include(":app")
include(":core-ui")
include(":core-network")
include(":core-security")
include(":core-storage")
include(":device-discovery")
include(":remote-control")
include(":screen-mirroring")
include(":file-transfer")
include(":tv-mode")
include(":game-controller")
include(":tv-app")
