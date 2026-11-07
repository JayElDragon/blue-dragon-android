/**
 * @file    installer/android_jni.cpp
 * @brief   JNI entry point called by MainActivity.onCreate(), handing off
 *          whatever SetupActivity.java picked (install folder + up to 3
 *          discs) into android_bridge's pending-sources slot.
 *
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#include <rex/platform.h>

#if REX_PLATFORM_ANDROID

#include <jni.h>

#include <filesystem>

#include "installer/android_bridge.h"
#include "vfs/dlc_catalog.h"
#include <exception>

namespace {
std::filesystem::path JStringToPath(JNIEnv *env, jstring s) {
  if (!s)
    return {};
  const char *chars = env->GetStringUTFChars(s, nullptr);
  if (!chars)
    return {};
  std::filesystem::path path(chars);
  env->ReleaseStringUTFChars(s, chars);
  return path;
}
}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_zolaware_reblue_MainActivity_nativeSetInstallSources(
    JNIEnv *env, jobject /* thiz */, jstring install_root, jstring disc1,
    jstring disc2, jstring disc3) {
  bd::installer::android::PendingInstallSources sources;
  sources.install_root = JStringToPath(env, install_root);
  sources.discs[0] = JStringToPath(env, disc1);
  sources.discs[1] = JStringToPath(env, disc2);
  sources.discs[2] = JStringToPath(env, disc3);
  bd::installer::android::SetPendingInstallSources(sources);
}

// Called only by the launcher's serial import worker, before the game starts.
extern "C" JNIEXPORT jstring JNICALL
Java_com_zolaware_reblue_DlcInstaller_nativeInstallPackage(
    JNIEnv *env, jclass, jstring install_root, jstring package_path) {
  std::string error;
  try {
    const auto root = JStringToPath(env, install_root);
    const auto package = JStringToPath(env, package_path);
    if (root.empty() || !root.is_absolute()) {
      error = "Invalid installation folder.";
    } else {
      auto validation = bd::vfs::DLCCatalog::Validate(package);
      if (!validation.ok) {
        error = validation.error;
      } else {
        bd::vfs::DLCCatalog catalog;
        catalog.Init(root / "dlc");
        catalog.Reload();
        if (!catalog.Install(package))
          error = "Already installed, or extraction failed. Existing content was kept.";
      }
    }
  } catch (const std::exception &e) { error = e.what(); }
  return env->NewStringUTF(error.c_str());
}

#endif  // REX_PLATFORM_ANDROID
