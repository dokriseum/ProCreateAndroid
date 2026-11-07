plugins {
    id("atelier.android.library")
    id("atelier.kotlin.serialization")
}

dependencies {
    // Pinselparameter (BrushStyle, BrushTool) kommen aus der Engine und sind Teil der API.
    api(project(":native:engine"))
    api(libs.kotlinx.serialization.json)
}
