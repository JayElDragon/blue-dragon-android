#pragma once
#include <cstdint>
namespace bd::platform {
bool QueueAndroidFps(int target);
void SetAndroidDisplayRefresh(float hz);
float AndroidDisplayRefresh();
void ApplyPendingAndroidFps();
void QueueAndroidSaveAnywhere(bool value);
// Legacy on/off thermal cap (true = level 2, 30 FPS).
void SetAndroidThermalLimit(bool value);
bool AndroidThermalLimitActive();
// Graded thermal cap set by the Java HUD poller: 0 = none, 1 = at most 60 FPS,
// 2 = at most 30 FPS.
void SetAndroidThermalLevel(int level);
// FPS ceiling for the current thermal level, 0 when unrestricted.
int AndroidThermalFpsCap();

// Android 13+ ADPF performance hint for the render thread. Reports how long
// the frame's CPU work took against the frame budget so the scheduler can
// lower clocks when there is headroom (less heat) and boost before a frame
// would be missed (fewer spikes). No-op on older Android or when unavailable.
void ReportAndroidFrameWork(int64_t work_ns, int target_fps);

// Android 11+ ANativeWindow_setFrameRate: asks the display to run at the game's
// FPS target (e.g. 60 Hz instead of 120 Hz on a 120 Hz panel when the cap is
// 60), which gives even frame pacing and saves power. 0 = no preference.
// Only issues a call when the window or rate changed.
void SetAndroidSurfaceFrameRate(void *native_window, int fps);
}
