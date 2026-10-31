#include <jni.h>

#include "atelier/version.h"

extern "C" JNIEXPORT jstring JNICALL
Java_app_atelier_engine_NativeEngine_nativeVersion(JNIEnv* env, jobject /* this */) {
    return env->NewStringUTF(atelier::engineVersion());
}
