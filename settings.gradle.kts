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

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    // Google's official mirror of Maven Central, scoped to Robolectric only.
    // Robolectric's instrumented Android runtime is one ~213 MB jar; on shared
    // CI IPs Maven Central rate-limits it (HTTP 429) often enough to fail
    // builds, and this jar is fetched at configuration time by
    // app/build.gradle.kts (see robolectricAndroidAllVersion). Everything else
    // keeps resolving from Google/Maven Central as before.
    maven("https://maven-central.storage-download.googleapis.com/maven2") {
      content { includeGroup("org.robolectric") }
    }
    google()
    mavenCentral()
  }
}

rootProject.name = "AI Social Media"

include(":app")
