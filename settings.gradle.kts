pluginManagement {
    includeBuild("build-logic")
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

rootProject.name = "V2er"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":app")

include(":core:model")
include(":core:network")
include(":core:data")
include(":core:ui")

include(":feature:feed")
include(":feature:topic")
include(":feature:node")
include(":feature:member")
include(":feature:auth")
include(":feature:search")
include(":feature:notification")
include(":feature:editor")
include(":feature:gallery")
include(":feature:settings")
