// Basis für alle :feature:*-Module: Android-Library mit Compose, Hilt und den Kernmodulen.
plugins {
    id("atelier.android.library")
    id("atelier.android.compose")
    id("atelier.android.hilt")
}

dependencies {
    "implementation"(project(":core:ui"))
    "implementation"(project(":core:document"))
    "implementation"(catalog.lib("androidx-lifecycle-runtime-ktx"))
    "implementation"(catalog.lib("kotlinx-coroutines-android"))
}
