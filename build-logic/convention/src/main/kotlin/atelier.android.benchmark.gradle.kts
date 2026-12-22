// Macrobenchmark-Modul (Spec 10 §4): misst die App von außen auf einem Gerät.
plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
}

android {
    compileSdk = catalog.version("compileSdk").toInt()

    defaultConfig {
        minSdk = catalog.version("minSdk").toInt()
        targetSdk = catalog.version("targetSdk").toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(catalog.version("jvmTarget").toInt())
}
