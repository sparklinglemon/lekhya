// Each dependency group resolves from exactly one repository: AndroidX and the Android tools only from Google's,
// everything else only from Maven Central (or the plugin portal, for plugins). A same-named artifact published
// to another repository can never be picked up. gradle/verification-metadata.xml then pins every file's sha256.
pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { google() }
            filter {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android(\\..*)?")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository { google() }
            filter {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android(\\..*)?")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "Lekhya"
include(":app")
