package app.atelier.canvas

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import app.atelier.engine.EngineFacade

/** Speicherbudget der App: einmal je Prozess aus dem Gerät und den letzten Sitzungen bestimmt, für jede Engine gleich. */
class EngineMemory private constructor(private val context: Context) {

    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val totalRam = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo).totalMem

    private var budget = MemoryBudget(prefs.getFloat(FACTOR, 1f), prefs.getInt(CLEAN, 0))

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && killedForMemory()) update(budget.afterShortage())
    }

    @Synchronized
    fun applyTo(engine: EngineFacade) =
        engine.setMemoryBudget(budget.gpuBytes(totalRam), budget.storeBytes(totalRam), context.cacheDir)

    /** Die GPU hat der Leinwand keinen Speicher mehr gegeben. */
    @Synchronized
    fun onShortage() = update(budget.afterShortage())

    /** Eine Leinwand wurde ohne Zwischenfall geschlossen. */
    @Synchronized
    fun onCleanSession() = update(budget.afterCleanSession())

    private fun update(next: MemoryBudget) {
        if (next == budget) return
        budget = next
        prefs.edit {
            putFloat(FACTOR, next.factor)
            putInt(CLEAN, next.cleanSessions)
        }
    }

    /** Hat das System die App seit dem letzten Nachsehen im Vordergrund wegen Speichermangel beendet? */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun killedForMemory(): Boolean {
        val seen = prefs.getLong(SEEN, 0L)
        val exits = runCatching { activityManager.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS) }
            .getOrDefault(emptyList())
            .filter { it.timestamp > seen }
        val latest = exits.maxOfOrNull { it.timestamp } ?: return false
        prefs.edit { putLong(SEEN, latest) }
        return exits.any { exit ->
            exit.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE && when (exit.reason) {
                ApplicationExitInfo.REASON_LOW_MEMORY -> true
                // Manche Geräte melden den Speichermangel nur als SIGKILL.
                ApplicationExitInfo.REASON_SIGNALED ->
                    exit.status == OsConstants.SIGKILL && !ActivityManager.isLowMemoryKillReportSupported()
                else -> false
            }
        }
    }

    companion object {
        private const val FILE = "engine_memory"
        private const val FACTOR = "factor"
        private const val CLEAN = "clean"
        private const val SEEN = "seen"
        private const val MAX_EXITS = 8

        @Volatile
        private var instance: EngineMemory? = null

        fun get(context: Context): EngineMemory = instance ?: synchronized(this) {
            instance ?: EngineMemory(context.applicationContext).also { instance = it }
        }
    }
}
