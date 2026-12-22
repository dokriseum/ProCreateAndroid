package app.atelier.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.appwidget.provideContent
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.atelier.BuildConfigInfo
import app.atelier.MainActivity
import app.atelier.R
import app.atelier.core.io.CanvasInfo
import app.atelier.core.io.CanvasStore
import app.atelier.gallery.GalleryActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.withContext
import java.io.File

/** Zuletzt bearbeitetes Werk für das Widget: Leinwand, Anzeigename und Vorschaubild. */
class RecentArtwork(val info: CanvasInfo, val name: String, val thumbnail: Bitmap?) {
    companion object {
        /** Zuletzt geänderte Leinwand; bei gleicher Zeit die zuletzt angelegte. */
        fun pick(canvases: List<CanvasInfo>): CanvasInfo? =
            canvases.maxWithOrNull(compareBy<CanvasInfo>({ it.modified }, { it.created }))

        /** Verkleinerungsfaktor (Zweierpotenz) fürs Dekodieren, damit die lange Kante höchstens [max] ist. */
        fun sampleSize(width: Int, height: Int, max: Int): Int {
            var sample = 1
            while (maxOf(width, height) / (sample * 2) >= max) sample *= 2
            return sample
        }

        fun load(context: Context): RecentArtwork? {
            val store = CanvasStore(File(context.filesDir, MainActivity.CANVAS_DIR), BuildConfigInfo.versionName(context))
            val info = pick(runCatching { store.list() }.getOrDefault(emptyList())) ?: return null
            val bitmap = info.thumbnail?.let { file ->
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.path, bounds)
                    val options = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE)
                    }
                    BitmapFactory.decodeFile(file.path, options)
                }.getOrNull()
            }
            return RecentArtwork(info, info.name.ifBlank { context.getString(R.string.gallery_untitled) }, bitmap)
        }

        /** Bilder im Widget gehen durch den Systemprozess; klein halten. */
        const val MAX_SIDE = 512
    }
}

/**
 * Startbildschirm-Widget (Spec 01 Ergänzungen, R01 §8.4): zeigt das zuletzt bearbeitete Kunstwerk; Tippen öffnet es
 * direkt (über die Galerie, damit Zurück dorthin führt). Ohne Leinwand öffnet es die Galerie.
 */
class RecentArtworkWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val first = withContext(Dispatchers.IO) { RecentArtwork.load(context) }
        val empty = context.getString(R.string.widget_empty)
        provideContent {
            // Die Sitzung des Widgets läuft weiter; jedes [refresh] lädt hier neu (nicht nur beim ersten Aufbau).
            val version by versions.collectAsState()
            val recent by produceState(first, version) {
                if (version > 0) value = withContext(Dispatchers.IO) { RecentArtwork.load(context) }
            }
            val open = Intent(context, GalleryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .apply { recent?.let { putExtra(GalleryActivity.EXTRA_OPEN_CANVAS, it.info.id.value) } }
            Column(
                modifier = GlanceModifier.fillMaxSize().cornerRadius(16.dp).background(BACKGROUND)
                    .clickable(actionStartActivity(open)),
            ) {
                Box(
                    modifier = GlanceModifier.fillMaxWidth().defaultWeight().padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val shown = recent
                    val bitmap = shown?.thumbnail
                    if (bitmap != null) {
                        Image(
                            provider = ImageProvider(bitmap),
                            contentDescription = shown.name,
                            contentScale = ContentScale.Fit,
                            modifier = GlanceModifier.fillMaxSize(),
                        )
                    } else {
                        Text(shown?.name ?: empty, style = TextStyle(color = TEXT, fontSize = 13.sp))
                    }
                }
                val named = recent
                if (named != null) {
                    Text(
                        named.name,
                        maxLines = 1,
                        style = TextStyle(color = TEXT, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                        modifier = GlanceModifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }

    companion object {
        private val BACKGROUND = ColorProvider(Color(0xFF1C1C1E))
        private val TEXT = ColorProvider(Color(0xFFECECEC))
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val versions = MutableStateFlow(0)

        /** Widgets neu zeichnen (nach [after], z. B. dem letzten Speichern); nichts, wenn keins auf dem Startbildschirm ist. */
        fun refresh(context: Context, after: Job? = null) {
            val app = context.applicationContext
            scope.launch {
                after?.join()
                versions.value++
                runCatching {
                    if (GlanceAppWidgetManager(app).getGlanceIds(RecentArtworkWidget::class.java).isNotEmpty()) {
                        RecentArtworkWidget().updateAll(app)
                    }
                }
            }
        }
    }
}

/** Empfänger des Widgets für das System. */
class RecentArtworkReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RecentArtworkWidget()
}
