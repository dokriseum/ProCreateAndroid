// kotlinx.serialization für Module mit Dateiformaten (z. B. Pinselbibliothek).
plugins {
    id("org.jetbrains.kotlin.plugin.serialization")
}

dependencies {
    "implementation"(catalog.lib("kotlinx-serialization-json"))
}
