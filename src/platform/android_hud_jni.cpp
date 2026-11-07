/**
 * @file    platform/android_hud_jni.cpp
 * @brief   JNI getters backing the on-screen HUD drawn by
 *          VirtualControllerLayout.java (FPS + GPU name). RAM usage needs
 *          no native code -- it's read straight from ActivityManager on
 *          the Java side.
 *
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#include <rex/platform.h>

#if REX_PLATFORM_ANDROID

#include <jni.h>

#include "core/logging.h"
#include "engine/cheats.h"
#include "engine/cutscene.h"

extern "C" JNIEXPORT jboolean JNICALL
Java_com_zolaware_reblue_MainActivity_nativeToggleCutscenePause(JNIEnv *, jclass) {
  return bd::engine::RequestCutscenePause() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_zolaware_reblue_MainActivity_nativeCutscenePaused(JNIEnv *, jclass) {
  return bd::engine::CutscenePaused() ? JNI_TRUE : JNI_FALSE;
}
#include "gpu/frame_stats.h"
#include "platform/android_diag.h"
#include "platform/android_performance.h"

extern "C" JNIEXPORT void JNICALL
Java_com_zolaware_reblue_MainActivity_nativeSetDisplayRefresh(JNIEnv*,jclass,jfloat hz){bd::platform::SetAndroidDisplayRefresh(hz);}

extern "C" JNIEXPORT jint JNICALL
Java_com_zolaware_reblue_MainActivity_nativeGetCheats(JNIEnv*,jclass){return static_cast<jint>(bd::engine::Cheats::Mask());}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_zolaware_reblue_MainActivity_nativeSetCheat(JNIEnv*,jclass,jint flag,jboolean enabled){return bd::engine::Cheats::Set(static_cast<u32>(flag),enabled==JNI_TRUE)?JNI_TRUE:JNI_FALSE;}

extern "C" JNIEXPORT void JNICALL
Java_com_zolaware_reblue_MainActivity_nativeRequestSaveAnywhere(JNIEnv*,jclass,jboolean enabled){bd::platform::QueueAndroidSaveAnywhere(enabled==JNI_TRUE);}
extern "C" JNIEXPORT void JNICALL
Java_com_zolaware_reblue_MainActivity_nativeSetThermalLimit(JNIEnv*,jclass,jboolean enabled){bd::platform::SetAndroidThermalLimit(enabled==JNI_TRUE);BD_INFO("[android] thermal_cap={}",enabled==JNI_TRUE);}

// Graded thermal cap: 0 = none, 1 = at most 60 FPS, 2 = at most 30 FPS.
extern "C" JNIEXPORT void JNICALL
Java_com_zolaware_reblue_MainActivity_nativeSetThermalLevel(JNIEnv*,jclass,jint level){bd::platform::SetAndroidThermalLevel(level);BD_INFO("[android] thermal_level={}",static_cast<int>(level));}

// Both declared `public static native` in MainActivity.java, hence the
// `jclass` (not `jobject`) second parameter -- matches how a static native
// method's JNI signature is generated.

extern "C" JNIEXPORT jboolean JNICALL
Java_com_zolaware_reblue_MainActivity_nativeRequestFps(JNIEnv*, jclass, jint target) {
  return bd::platform::QueueAndroidFps(target) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_zolaware_reblue_MainActivity_nativeGetFps(JNIEnv * /* env */, jclass /* clazz */) {
  return static_cast<jfloat>(bd::gpu::GetFrameStats().fps);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_zolaware_reblue_MainActivity_nativeGetGpuName(JNIEnv *env, jclass /* clazz */) {
  return env->NewStringUTF(bd::gpu::GetGpuDeviceName().c_str());
}

// True once the guest runtime is launching (installer/setup UI is gone).
// Drives the visibility of the on-screen gamepad (VirtualControllerLayout).
extern "C" JNIEXPORT jboolean JNICALL
Java_com_zolaware_reblue_MainActivity_nativeIsGameRunning(JNIEnv * /* env */, jclass /* clazz */) {
  return bd::platform::IsGameRunning() ? JNI_TRUE : JNI_FALSE;
}

// Lets the Java side (lifecycle events, previous-process exit reason, Java
// exceptions) write into the same log file as the native code.
extern "C" JNIEXPORT void JNICALL
Java_com_zolaware_reblue_MainActivity_nativeDiagLog(JNIEnv *env, jclass /* clazz */,
                                                    jstring message) {
  if (!message)
    return;
  const char *utf = env->GetStringUTFChars(message, nullptr);
  if (!utf)
    return;
  BD_ERROR("[java] {}", utf);
  env->ReleaseStringUTFChars(message, utf);
}

#endif  // REX_PLATFORM_ANDROID
