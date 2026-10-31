plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.atelier"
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

dependencies {
    "testImplementation"(platform(catalog.lib("junit-bom")))
    "testImplementation"(catalog.lib("junit-jupiter"))
    "testRuntimeOnly"(catalog.lib("junit-platform-launcher"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
