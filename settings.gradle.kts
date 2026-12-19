pluginManagement {
    repositories {
        google()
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
rootProject.name = "AppForge"
// Stage-5 simplification (documented in docs/05-code.md): the app is one
// Android module whose packages mirror the stage-2 feature/core modules,
// plus the pure Kotlin/JVM spec-engine module shared with CI.
include(":app")
include(":spec-engine")
