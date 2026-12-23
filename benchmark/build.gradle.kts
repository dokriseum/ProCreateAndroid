import groovy.json.JsonSlurper

// Performance-Gate (Spec 10 §2, §4): Macrobenchmarks gegen den Build-Typ benchmark der App, Budgets in budgets.json.
//   ./gradlew :benchmark:perfGate                       (Gerät angeschlossen)
//   ./gradlew :benchmark:perfGate -Patelier.perf.emulator=true   (Emulator: nur zur Probe, Werte nicht maßgeblich)
plugins {
    id("atelier.android.benchmark")
}

val onEmulator = providers.gradleProperty("atelier.perf.emulator").map { it.toBoolean() }.getOrElse(false)

android {
    namespace = "app.atelier.benchmark"
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    defaultConfig {
        if (onEmulator) testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }

    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
}

androidComponents {
    beforeVariants(selector().all()) { it.enable = it.buildType == "benchmark" }
}

dependencies {
    implementation(libs.androidx.benchmark.macro)
    implementation(libs.androidx.test.junit)
    implementation(libs.androidx.test.uiautomator)
}

// Als Objekt, damit die Aufgabe nicht das Skript selbst festhält (Configuration Cache).
object StrokeReport {
    /** Strichmessung je Startpinsel als Tabelle nach [report]; liefert Überschreitungen der Grenzen. */
    fun write(source: File?, budget: Map<String, Any>, report: File): List<String> {
        if (source == null) return listOf("startpinsel: Messergebnis fehlt")
        @Suppress("UNCHECKED_CAST")
        val data = JsonSlurper().parse(source) as Map<String, Any>
        @Suppress("UNCHECKED_CAST")
        val strokes = data["strokes"] as List<Map<String, Any>>
        fun Map<String, Any>.ms(key: String) = (getValue(key) as Number).toDouble()
        fun bound(metric: String, kind: String) = ((budget.getValue(metric) as Map<*, *>)[kind] as Number).toDouble()
        val failures = mutableListOf<String>()
        val rows = strokes.map { s ->
            val label = "${s["name"]} ${s["diameter"]} px"
            val marks = listOf("slowestFrameMs" to "Bild", "settleMs" to "Absetzen").mapNotNull { (metric, name) ->
                val value = s.ms(metric)
                when {
                    value > bound(metric, "limit") -> "$name über der Grenze".also { failures += "$label: $metric %.1f > %.1f".format(value, bound(metric, "limit")) }
                    value > bound(metric, "target") -> "$name über dem Ziel"
                    else -> null
                }
            } + listOfNotNull("nicht fertig geworden".takeIf { s["timedOut"] == true }?.also { failures += "$label: $it" })
            "| ${s["name"]} | ${s["diameter"]} | ${s["frames"]} | %.1f | %.1f | ${marks.joinToString().ifEmpty { "ok" }} |".format(s.ms("slowestFrameMs"), s.ms("settleMs"))
        }
        for ((diameter, group) in strokes.groupBy { it["diameter"] }) {
            println("startpinsel %5s px  langsamstes Bild %8.1f ms  nach dem Absetzen %8.1f ms".format(diameter, group.maxOf { it.ms("slowestFrameMs") }, group.maxOf { it.ms("settleMs") }))
        }
        report.parentFile.mkdirs()
        report.writeText(
            "# Startpinsel bei 100, 500 und 1000 px\n\nGPU: ${data["gpu"]} (${data["backend"]})\n\n" +
                "| Pinsel | px | Bilder | langsamstes Bild (ms) | fertig nach dem Absetzen (ms) | Urteil |\n|---|---|---|---|---|---|\n" +
                rows.joinToString("\n", postfix = "\n"),
        )
        println("Bericht: $report")
        return failures
    }
}

val budgetFile = layout.projectDirectory.file("budgets.json")
val resultDir = layout.buildDirectory.dir("outputs/connected_android_test_additional_output")
tasks.register("perfGate") {
    group = "verification"
    description = "Führt die Macrobenchmarks aus und bricht ab, wenn ein Wert über der Grenze aus budgets.json liegt."
    dependsOn("connectedBenchmarkAndroidTest")
    val budgets = budgetFile
    val results = resultDir
    val reportOnly = onEmulator
    val strokeReport = layout.buildDirectory.file("reports/perf/startpinsel.md")
    doLast {
        @Suppress("UNCHECKED_CAST")
        val limits = JsonSlurper().parse(budgets.asFile) as Map<String, Map<String, Any>>
        val files = results.get().asFile.walkTopDown().filter { it.name.endsWith("benchmarkData.json") }.toList()
        check(files.isNotEmpty()) { "Keine Benchmark-Ergebnisse unter ${results.get().asFile}" }
        val failures = mutableListOf<String>()
        for (file in files) {
            @Suppress("UNCHECKED_CAST")
            val data = JsonSlurper().parse(file) as Map<String, Any>
            @Suppress("UNCHECKED_CAST")
            for (benchmark in data["benchmarks"] as List<Map<String, Any>>) {
                val name = benchmark["name"] as String
                val budget = limits[name] ?: continue
                @Suppress("UNCHECKED_CAST")
                val metrics = (benchmark["metrics"] as Map<String, Map<String, Any>>)
                val metric = budget["metric"] as String
                val stat = budget["stat"] as String
                val value = (metrics[metric]?.get(stat) as? Number)?.toDouble()
                if (value == null) {
                    failures += "$name: Messwert $metric/$stat fehlt (vorhanden: ${metrics.keys})"
                    continue
                }
                val limit = (budget["limit"] as Number).toDouble()
                val target = (budget["target"] as Number).toDouble()
                val verdict = when {
                    value > limit -> "ÜBER DER GRENZE"
                    value > target -> "über dem Ziel"
                    else -> "ok"
                }
                println("%-28s %-26s %8.1f  (Ziel %.1f, Grenze %.1f)  %s".format(name, "$metric $stat", value, target, limit, verdict))
                if (value > limit) failures += "$name: %.1f > %.1f ($metric $stat)".format(value, limit)
            }
        }
        failures += StrokeReport.write(
            results.get().asFile.walkTopDown().filter { it.name == "startpinsel.json" }.maxByOrNull { it.lastModified() },
            limits.getValue("startpinsel"),
            strokeReport.get().asFile,
        )
        if (failures.isNotEmpty()) {
            val message = "Performance-Budget überschritten:\n" + failures.joinToString("\n")
            if (reportOnly) println("$message\n(Emulator: nur gemeldet, kein Abbruch)") else throw GradleException(message)
        }
    }
}
