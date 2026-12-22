package app.atelier.display

import android.app.Activity
import android.app.Presentation
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import android.widget.ImageView

/**
 * Projekt-Leinwand (Spec 08 §9, Spec 02 §4): auf einem angeschlossenen Display (USB-C, HDMI, Samsung DeX, Miracast)
 * nur das Kunstwerk – eingepasst, schwarz drumherum, ohne Oberfläche und ohne Zoom. Gezeigt wird über die
 * `Presentation`-API auf dem ersten Präsentations-Display, das nicht das eigene ist; Anschließen und Trennen werden
 * verfolgt. Das Bild liefert die Aktivität über [show].
 */
class ProjectCanvas(
    private val activity: Activity,
    /** Ein Display ist hinzugekommen (true) oder weggefallen (false): ein neues Bild anfordern. */
    private val onActiveChange: (Boolean) -> Unit,
) : DisplayManager.DisplayListener {
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private var presentation: CanvasPresentation? = null
    private var started = false
    private var last: Bitmap? = null

    /** Einstellung „Projekt-Leinwand". */
    var enabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            update()
        }

    /** Läuft gerade eine Projekt-Leinwand? */
    val active: Boolean get() = presentation != null

    /** Gewünschte lange Kante des Bilds: die des Displays (0, wenn keins läuft). */
    val previewSide: Int
        get() = presentation?.display?.let { d -> d.mode.let { maxOf(it.physicalWidth, it.physicalHeight) } } ?: 0

    /** Id des Displays, auf dem gerade gezeigt wird (für Tests); -1 ohne. */
    val displayId: Int get() = presentation?.display?.displayId ?: -1

    fun start() {
        if (started) return
        started = true
        displays.registerDisplayListener(this, Handler(Looper.getMainLooper()))
        update()
    }

    fun stop() {
        if (!started) return
        started = false
        displays.unregisterDisplayListener(this)
        update()
    }

    /** Neues Bild der Leinwand (fertig zusammengesetzt). */
    fun show(bitmap: Bitmap) {
        last = bitmap
        presentation?.setImage(bitmap)
    }

    override fun onDisplayAdded(displayId: Int) = update()
    override fun onDisplayRemoved(displayId: Int) = update()
    override fun onDisplayChanged(displayId: Int) = update()

    private fun target(): Display? {
        val own = activity.windowManager.defaultDisplay.displayId
        return displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId != own && it.state != Display.STATE_OFF && it.isValid }
    }

    private fun update() {
        val wanted = if (started && enabled && !activity.isFinishing) target() else null
        val current = presentation
        if (current != null && current.display.displayId == wanted?.displayId) return
        val wasActive = current != null
        presentation = null
        current?.dismiss()
        if (wanted != null) {
            val p = CanvasPresentation(activity, wanted)
            p.setOnDismissListener { if (presentation === p) { presentation = null; onActiveChange(false) } }
            presentation = try {
                p.show()
                last?.let(p::setImage)
                p
            } catch (_: WindowManager.InvalidDisplayException) {
                null
            }
        }
        if (active || wasActive) onActiveChange(active)
    }

    private class CanvasPresentation(activity: Activity, display: Display) : Presentation(activity, display) {
        private lateinit var view: ImageView

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            view = ImageView(context).apply {
                setBackgroundColor(Color.BLACK)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = null
                importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            setContentView(view)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        fun setImage(bitmap: Bitmap) {
            if (::view.isInitialized) view.setImageBitmap(bitmap)
        }
    }
}
