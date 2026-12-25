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
        google {
            content {
                // Only AndroidX/Google artifacts live on Google Maven; querying
                // it for Maven Central artifacts fails hard behind the proxy.
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google\\..*")
                excludeGroup("com.google.zxing")
            }
        }
        mavenCentral()
    }
}
rootProject.name = "HaloAdmin"
include(":app")
