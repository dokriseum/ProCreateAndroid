// Reine Kotlin/JVM-Module ohne Android-Abhängigkeit (z. B. Dokumentmodell).
plugins {
    id("org.jetbrains.kotlin.jvm")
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
