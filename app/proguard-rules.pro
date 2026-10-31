# JNI-Einstiegspunkte des Native-Kerns dürfen nicht umbenannt werden.
-keepclasseswithmembernames class app.atelier.engine.** {
    native <methods>;
}
