plugins {
    id("atelier.android.application")
    id("atelier.android.compose")
    id("atelier.android.hilt")
}

android {
    defaultConfig {
        applicationId = "app.atelier"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":core:document"))
    implementation(project(":core:input"))
    implementation(project(":core:io"))
    implementation(project(":core:media"))
    implementation(project(":core:brushes"))
    implementation(project(":native:engine"))

    implementation(project(":feature:gallery"))
    implementation(project(":feature:canvas"))
    implementation(project(":feature:brushstudio"))
    implementation(project(":feature:color"))
    implementation(project(":feature:layers"))
    implementation(project(":feature:adjustments"))
    implementation(project(":feature:selection"))
    implementation(project(":feature:transform"))
    implementation(project(":feature:text"))
    implementation(project(":feature:animation"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
}
