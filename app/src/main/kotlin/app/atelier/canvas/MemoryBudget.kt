package app.atelier.canvas

/**
 * Lernendes Speicherbudget für Ebenen (Spec 13 §1.1): Anteile am Arbeitsspeicher des Geräts, verkleinert um [factor].
 * Wurde die App im Vordergrund wegen Speichermangel beendet oder lehnte die GPU eine Textur ab, sinkt er; nach
 * [SESSIONS_TO_GROW] sauberen Sitzungen steigt er wieder.
 */
data class MemoryBudget(val factor: Float = 1f, val cleanSessions: Int = 0) {

    /** Ebenen auf der GPU; dazu kommen dort die Zwischenbilder und der Strich-Puffer. */
    fun gpuBytes(totalRam: Long): Long = share(totalRam, GPU_SHARE, MIN_GPU, MAX_GPU)

    /** Komprimierte Ebenen im Arbeitsspeicher; was darüber liegt, geht auf den Gerätespeicher. */
    fun storeBytes(totalRam: Long): Long = share(totalRam, STORE_SHARE, MIN_STORE, MAX_STORE)

    fun afterShortage() = MemoryBudget((factor * SHRINK).coerceAtLeast(MIN_FACTOR), 0)

    fun afterCleanSession(): MemoryBudget = when {
        factor >= 1f -> this
        cleanSessions + 1 < SESSIONS_TO_GROW -> copy(cleanSessions = cleanSessions + 1)
        else -> MemoryBudget((factor * GROW).coerceAtMost(1f), 0)
    }

    private fun share(totalRam: Long, share: Double, min: Long, max: Long): Long =
        ((totalRam * share).toLong().coerceIn(min, max) * factor.toDouble()).toLong()

    companion object {
        private const val MB = 1024L * 1024
        private const val GPU_SHARE = 0.12
        private const val MIN_GPU = 192 * MB
        private const val MAX_GPU = 1536 * MB
        private const val STORE_SHARE = 0.06
        private const val MIN_STORE = 96 * MB
        private const val MAX_STORE = 512 * MB
        private const val SHRINK = 0.7f
        private const val GROW = 1.15f
        const val MIN_FACTOR = 0.3f
        const val SESSIONS_TO_GROW = 5
    }
}
