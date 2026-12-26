package app.atelier.core.io.formats

import java.io.IOException

/**
 * Schutz der Leser vor beschädigten Dateien (Spec 13 §1.5): Größen werden geprüft, bevor Speicher reserviert wird, und
 * jeder Zugriff außerhalb der Daten wird zu einer IOException statt zu einem Absturz.
 */
object ReadGuard {
    /** Größter Anteil am Speicher der App, den eine Datei auf einmal belegen darf. */
    private const val SHARE = 0.9

    /**
     * [count] Puffer zu [width] × [height] × [bytesPerPixel]: passt einer nicht in ein Feld oder alle zusammen nicht in
     * den Speicher der App, wird die Datei abgelehnt.
     */
    fun buffers(width: Int, height: Int, bytesPerPixel: Int, count: Int = 1) {
        if (width < 0 || height < 0 || bytesPerPixel < 0 || count < 0) throw UnsupportedImageException("Ungültige Größe")
        val pixels = width.toLong() * height
        if (pixels > Int.MAX_VALUE) throw TooLargeException("Bild zu groß: ${width}x$height")
        val one = pixels * bytesPerPixel
        if (one > Int.MAX_VALUE - 16) throw TooLargeException("Bild zu groß: ${width}x$height")
        bytes(one * count)
    }

    /** Passen [total] Bytes überhaupt in den Speicher der App? */
    fun bytes(total: Long) {
        if (total < 0 || total > limit()) throw TooLargeException("Zu groß für dieses Gerät (${total shr 20} MB)")
    }

    fun limit(): Long = (Runtime.getRuntime().maxMemory() * SHARE).toLong()

    /** Führt [read] aus; Zugriffe außerhalb, unsinnige Werte und zu tiefe Verschachtelung heißen „[what] beschädigt". */
    inline fun <T> run(what: String, read: () -> T): T = try {
        read()
    } catch (e: IndexOutOfBoundsException) {
        throw broken(what, e)
    } catch (e: NegativeArraySizeException) {
        throw broken(what, e)
    } catch (e: IllegalArgumentException) {
        throw broken(what, e)
    } catch (e: ArithmeticException) {
        throw broken(what, e)
    } catch (e: NoSuchElementException) {
        throw broken(what, e)
    } catch (e: ClassCastException) {
        throw broken(what, e)
    } catch (e: java.nio.BufferUnderflowException) {
        throw broken(what, e)
    } catch (e: java.util.zip.DataFormatException) {
        throw broken(what, e)
    } catch (e: StackOverflowError) {
        throw broken(what, e)
    }

    @PublishedApi
    internal fun broken(what: String, cause: Throwable): IOException =
        UnsupportedImageException("$what beschädigt (${cause.javaClass.simpleName})").apply { initCause(cause) }
}
