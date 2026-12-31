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

include(":core:forum-api")
include(":core:content")
include(":core:model")
include(":core:network")
include(":core:data")
include(":core:ui")

include(":feature:gallery")
include(":feature:settings")
include(":feature:forum")

include(":engine:discourse")
include(":site:linuxdo")
include(":site:v2ex")
