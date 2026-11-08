plugins {
    id("atelier.android.library")
    id("atelier.kotlin.serialization")
}

dependencies {
    api(project(":core:document"))
    implementation(libs.kotlinx.coroutines.android)
}
