package app.atelier

import android.content.Context

/** App-Version für Diagnosen und das Leinwand-Manifest. */
object BuildConfigInfo {
    fun versionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
}
