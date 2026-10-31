package app.atelier.engine

/**
 * Einstieg in den Native-Kern (libatelier_engine.so).
 * Die vollständige, typisierte Hülle (`EngineFacade`) folgt in Paket M0-SET-02.
 */
object NativeEngine {

    init {
        System.loadLibrary("atelier_engine")
    }

    fun version(): String = nativeVersion()

    private external fun nativeVersion(): String
}
