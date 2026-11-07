// SPDX-License-Identifier: BSD-3-Clause
#include "platform/android_performance.h"
#include "engine/settings.h"
#include <atomic>

#if defined(__ANDROID__)
#include <android/api-level.h>
#include <dlfcn.h>
#include <unistd.h>
#include <mutex>
#include "core/logging.h"
#endif

namespace bd::platform {
namespace {
std::atomic<int> requested{-1};
std::atomic<float> displayRefresh{0.0f};
std::atomic<int> requestedSave{-1};
std::atomic<int> thermalLevel{0};
} // namespace

void SetAndroidDisplayRefresh(float hz){if(hz>=24.0f&&hz<=1000.0f)displayRefresh.store(hz,std::memory_order_relaxed);}
float AndroidDisplayRefresh(){return displayRefresh.load(std::memory_order_relaxed);}
bool QueueAndroidFps(int target){if(target!=30&&target!=60&&target!=120)return false;requested.store(target,std::memory_order_relaxed);return true;}
void QueueAndroidSaveAnywhere(bool value){requestedSave.store(value?1:0,std::memory_order_relaxed);}
void SetAndroidThermalLimit(bool value){thermalLevel.store(value?2:0,std::memory_order_relaxed);}
bool AndroidThermalLimitActive(){return thermalLevel.load(std::memory_order_relaxed)>=2;}
void SetAndroidThermalLevel(int level){thermalLevel.store(level<0?0:(level>2?2:level),std::memory_order_relaxed);}
int AndroidThermalFpsCap(){switch(thermalLevel.load(std::memory_order_relaxed)){case 1:return 60;case 2:return 30;default:return 0;}}
void ApplyPendingAndroidFps(){int save=requestedSave.exchange(-1,std::memory_order_relaxed);if(save>=0)bd::engine::Settings::Get().SetSaveAnywhere(save!=0);int target=requested.exchange(-1,std::memory_order_relaxed);if(target>0)bd::engine::Settings::Get().SetFPSLimit(target);}

#if defined(__ANDROID__)
namespace {
// NDK entry points resolved at runtime so minSdk can stay at 28.
struct APerformanceHintManager;
struct APerformanceHintSession;
using GetManagerFn = APerformanceHintManager *(*)();
using CreateSessionFn = APerformanceHintSession *(*)(APerformanceHintManager *, const int32_t *, size_t, int64_t);
using UpdateTargetFn = int (*)(APerformanceHintSession *, int64_t);
using ReportActualFn = int (*)(APerformanceHintSession *, int64_t);
using SetFrameRateFn = int32_t (*)(void *, float, int8_t);

void *LibAndroid() {
  static void *handle = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
  return handle;
}

struct HintState {
  bool tried = false;
  APerformanceHintSession *session = nullptr;
  UpdateTargetFn update = nullptr;
  ReportActualFn report = nullptr;
  int32_t tid = 0;
  int64_t target_ns = 0;
};
HintState g_hint; // render thread only
} // namespace

void ReportAndroidFrameWork(int64_t work_ns, int target_fps) {
  if (work_ns <= 0)
    return;
  const int64_t target_ns =
      target_fps > 0 ? 1000000000LL / target_fps : 1000000000LL / 60;
  const int32_t tid = static_cast<int32_t>(gettid());
  if (!g_hint.tried || (g_hint.session && g_hint.tid != tid)) {
    // A session is bound to the threads it was created with. If presents
    // move to another thread, stop reporting instead of steering the wrong
    // thread.
    if (g_hint.tried) {
      g_hint.session = nullptr;
      return;
    }
    g_hint.tried = true;
    if (android_get_device_api_level() < 33)
      return;
    void *lib = LibAndroid();
    if (!lib)
      return;
    auto get_manager = reinterpret_cast<GetManagerFn>(dlsym(lib, "APerformanceHint_getManager"));
    auto create = reinterpret_cast<CreateSessionFn>(dlsym(lib, "APerformanceHint_createSession"));
    g_hint.update = reinterpret_cast<UpdateTargetFn>(dlsym(lib, "APerformanceHint_updateTargetWorkDuration"));
    g_hint.report = reinterpret_cast<ReportActualFn>(dlsym(lib, "APerformanceHint_reportActualWorkDuration"));
    if (!get_manager || !create || !g_hint.update || !g_hint.report)
      return;
    APerformanceHintManager *manager = get_manager();
    if (!manager)
      return;
    g_hint.tid = tid;
    g_hint.session = create(manager, &g_hint.tid, 1, target_ns);
    g_hint.target_ns = target_ns;
    if (g_hint.session)
      BD_INFO("[android] ADPF performance hint session active (tid {}, target {} us)", tid, target_ns / 1000);
    else
      BD_INFO("[android] ADPF performance hint unavailable on this device");
  }
  if (!g_hint.session)
    return;
  if (target_ns != g_hint.target_ns) {
    g_hint.update(g_hint.session, target_ns);
    g_hint.target_ns = target_ns;
  }
  g_hint.report(g_hint.session, work_ns);
}

void SetAndroidSurfaceFrameRate(void *native_window, int fps) {
  static void *last_window = nullptr;
  static int last_fps = -1;
  static SetFrameRateFn set_frame_rate = [] {
    if (android_get_device_api_level() < 30 || !LibAndroid())
      return SetFrameRateFn(nullptr);
    return reinterpret_cast<SetFrameRateFn>(dlsym(LibAndroid(), "ANativeWindow_setFrameRate"));
  }();
  if (!set_frame_rate || !native_window)
    return;
  if (native_window == last_window && fps == last_fps)
    return;
  // ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_FIXED_SOURCE = 1: content runs at
  // exactly this rate, so prefer a display mode that is a multiple of it.
  const int32_t result = set_frame_rate(native_window, static_cast<float>(fps > 0 ? fps : 0), 1);
  last_window = native_window;
  last_fps = fps;
  BD_INFO("[android] surface frame rate request {} Hz -> {}", fps, result);
}
#else
void ReportAndroidFrameWork(int64_t, int) {}
void SetAndroidSurfaceFrameRate(void *, int) {}
#endif
} // namespace bd::platform
