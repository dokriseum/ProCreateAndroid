plugins {
    id("atelier.android.library")
}

dependencies {
    implementation(project(":core:document"))
    implementation(libs.kotlinx.coroutines.android)
}
