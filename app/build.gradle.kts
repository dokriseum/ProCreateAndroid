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
        // Für Messungen (Spec 10 §4, :benchmark): wie release, aber mit Debug-Schlüssel, profilierbar und mit
        // Messleinwand (src/benchmark).
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
}

// APK-Größe als CI-Gate (Spec 10 §2: höchstens 60 MB Download): misst das Release-APK für alle ABIs, also mehr,
// als ein Gerät aus dem App-Bundle lädt.
val releaseApkDir = layout.buildDirectory.dir("outputs/apk/release")
tasks.register("apkSizeGate") {
    group = "verification"
    description = "Bricht ab, wenn das Release-APK größer als 60 MB ist."
    dependsOn("assembleRelease")
    val apkDir = releaseApkDir
    val limitBytes = 60L * 1024 * 1024
    doLast {
        val apks = apkDir.get().asFile.listFiles { f -> f.extension == "apk" }.orEmpty()
        check(apks.isNotEmpty()) { "Kein Release-APK unter ${apkDir.get().asFile}" }
        for (apk in apks) {
            val mb = apk.length() / (1024.0 * 1024.0)
            println("APK-Größe ${apk.name}: %.1f MB (Grenze 60 MB)".format(mb))
            check(apk.length() <= limitBytes) { "${apk.name} ist %.1f MB groß, erlaubt sind 60 MB".format(mb) }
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
    // Gesichtsmalerei (R01 §10): optional, nur wo „Google Play-Dienste für AR" installiert ist.
    implementation(libs.google.arcore)
    // Startbildschirm-Widget (Spec 01 Ergänzungen).
    implementation(libs.androidx.glance.appwidget)
}
