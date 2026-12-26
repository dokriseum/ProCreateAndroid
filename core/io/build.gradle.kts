plugins {
    id("atelier.android.library")
    id("atelier.kotlin.serialization")
}

// Beschädigte Dateien für die Fuzz-Tests, auch für die Pinselformate.
android { sourceSets.getByName("test").kotlin.srcDir("src/testShared/kotlin") }

dependencies {
    api(project(":core:document"))
    implementation(libs.kotlinx.coroutines.android)
}
