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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "porth"
include(":app")

// Keep task outputs separate from the image's prewarmed Gradle user home.
providers.environmentVariable("PORTH_BUILD_CACHE_DIR").orNull?.let { cacheDir ->
    buildCache {
        local {
            directory = file(cacheDir)
            removeUnusedEntriesAfterDays = 7
        }
    }
}
