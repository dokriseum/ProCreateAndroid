import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension

// Nach atelier.android.library bzw. atelier.android.application anwenden.
plugins {
    id("org.jetbrains.kotlin.plugin.compose")
}

pluginManager.withPlugin("com.android.library") {
    extensions.configure<LibraryExtension> { buildFeatures { compose = true } }
}
pluginManager.withPlugin("com.android.application") {
    extensions.configure<ApplicationExtension> { buildFeatures { compose = true } }
}

dependencies {
    val bom = platform(catalog.lib("androidx-compose-bom"))
    "implementation"(bom)
    "androidTestImplementation"(bom)

    "implementation"(catalog.lib("androidx-compose-ui"))
    "implementation"(catalog.lib("androidx-compose-ui-graphics"))
    "implementation"(catalog.lib("androidx-compose-material3"))
    "implementation"(catalog.lib("androidx-compose-ui-tooling-preview"))
    "debugImplementation"(catalog.lib("androidx-compose-ui-tooling"))
}
