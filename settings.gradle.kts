pluginManagement {
    repositories {
        // Mirrors first (faster in mainland China), official repositories as fallback.
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    resolutionStrategy {
        eachPlugin {
            // Resolve the KSP plugin directly from Maven Central (no plugin-portal marker needed).
            if (requested.id.id == "com.google.devtools.ksp") useModule("com.google.devtools.ksp:symbol-processing-gradle-plugin:${requested.version}")
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content { includeGroup("com.github.omicronapps") }
        }
    }
}

rootProject.name = "Paper"

include(":app")
include(":core:common")
include(":core:design")
include(":core:database")
include(":core:storage")
include(":core:navigation")
include(":core:file-engine")
include(":feature:home")
include(":feature:files")
include(":feature:document")
include(":feature:spreadsheet")
include(":feature:presentation")
include(":feature:pdf")
include(":feature:archive")
include(":feature:settings")

// Test-only helper app for the intent device tests (never part of the release).
include(":testsender")
project(":testsender").projectDir = file("testdata/sender")
