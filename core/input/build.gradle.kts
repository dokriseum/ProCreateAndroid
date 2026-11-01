plugins {
    id("atelier.android.library")
}

dependencies {
    implementation(project(":core:document"))

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
