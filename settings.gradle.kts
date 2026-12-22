pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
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

rootProject.name = "Atelier"

include(":app")

include(":core:ui")
include(":core:document")
include(":core:input")
include(":core:io")
include(":core:media")
include(":core:brushes")

include(":feature:gallery")
include(":feature:canvas")
include(":feature:brushstudio")
include(":feature:color")
include(":feature:layers")
include(":feature:adjustments")
include(":feature:selection")
include(":feature:transform")
include(":feature:text")
include(":feature:animation")
include(":feature:settings")

include(":native:engine")
include(":benchmark")
