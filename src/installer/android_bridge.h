/**
 * @file    installer/android_bridge.h
 * @brief   Hand-off point between SetupActivity.java (plain Android UI, picks
 *          the install folder and the 3 discs via the system document picker)
 *          and the installer wizard, which never has to background this
 *          app's Vulkan-rendering Activity to ask for a file itself.
 *
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#pragma once
#include <rex/platform.h>

#if REX_PLATFORM_ANDROID

#include <array>
#include <chrono>
#include <filesystem>

#include "installer/install_registry.h"  // kDiscCount

namespace bd::installer::android {

struct PendingInstallSources {
  std::filesystem::path install_root;
  std::array<std::filesystem::path, kDiscCount> discs;
};

// Called from JNI (see src/installer/android_jni.cpp) once, as soon as
// MainActivity starts -- SetupActivity has already run and handed off its
// picks via Intent extras by that point. Safe to call with any subset
// empty (e.g. the user skipped a disc to add later).
void SetPendingInstallSources(const PendingInstallSources &sources);

// Called once, early in ReblueApp's Android boot path, before the installer
// wizard is constructed. Waits briefly for SetPendingInstallSources() in
// case of a JNI/thread race (MainActivity's JNI call and this can run
// concurrently), then returns whatever was set -- empty paths if nothing
// was ever provided (e.g. this isn't the first run, or SetupActivity was
// skipped some other way). Never blocks more than a second or two: unlike
// a modal ISO picker, this has nothing worth a long wait for.
PendingInstallSources ConsumePendingInstallSources();

}  // namespace bd::installer::android

#endif  // REX_PLATFORM_ANDROID
