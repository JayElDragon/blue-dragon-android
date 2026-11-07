/**
 * @file    installer/android_bridge.cpp
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#include "installer/android_bridge.h"

#if REX_PLATFORM_ANDROID

#include <condition_variable>
#include <mutex>

namespace bd::installer::android {

namespace {
std::mutex g_mutex;
std::condition_variable g_cv;
bool g_set = false;
PendingInstallSources g_sources;
}  // namespace

void SetPendingInstallSources(const PendingInstallSources &sources) {
  std::lock_guard lock(g_mutex);
  g_sources = sources;
  g_set = true;
  g_cv.notify_all();
}

PendingInstallSources ConsumePendingInstallSources() {
  std::unique_lock lock(g_mutex);
  // MainActivity's JNI call and this can race (both start around app
  // launch); a short wait covers that without turning into the kind of
  // long modal wait a live picker would need.
  g_cv.wait_for(lock, std::chrono::seconds(2), [] { return g_set; });
  return g_sources;
}

}  // namespace bd::installer::android

#endif  // REX_PLATFORM_ANDROID
