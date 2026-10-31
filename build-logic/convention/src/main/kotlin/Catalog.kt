import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

/** Zugriff auf gradle/libs.versions.toml aus den Convention-Plugins. */
val Project.catalog: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

fun VersionCatalog.version(alias: String): String =
    findVersion(alias).get().requiredVersion

fun VersionCatalog.lib(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).get()

/**
 * `:feature:gallery` → `app.atelier.feature.gallery`.
 * Pfadteile, die Java-Schlüsselwörter sind, entfallen: `:native:engine` → `app.atelier.engine`.
 */
fun Project.defaultNamespace(): String =
    (listOf("app", "atelier") + path.split(':').filter { it.isNotEmpty() && it !in JAVA_KEYWORDS })
        .joinToString(".")

private val JAVA_KEYWORDS = setOf("native")
