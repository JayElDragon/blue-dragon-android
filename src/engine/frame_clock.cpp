/**
 * @file    engine/frame_clock.cpp
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#include "engine/frame_clock.h"

#include <algorithm>
#include <chrono>
#include <cmath>

#include "engine/cutscene.h"
#include "engine/settings.h"
#include "gpu/settings.h"
#if defined(__ANDROID__)
#include "platform/android_performance.h"
#endif

namespace bd::engine {
namespace {

constexpr double kTick = 1.0 / 30.0;
constexpr double kMaxDelta = 1.0 / 15.0;
constexpr int kMaxTicksPerIter = 4;
// Absorbs float error so 2 x (1/60) or 4 x (1/120) lands on the tick exactly.
constexpr double kTickEpsilon = 1e-6;

using Clock = std::chrono::steady_clock;

double g_lastTime = 0.0;
double g_accum = 0.0;
double g_logicElapsed = 0.0;
float g_alpha = 0.0f;
bool g_tickDue = true;
u64 g_tickCount = 0;
double g_tps = 30.0;

double NowSeconds() {
  static const Clock::time_point kEpoch = Clock::now();
  return std::chrono::duration<double>(Clock::now() - kEpoch).count();
}

// The interval frames actually reach the screen at: the panel refresh under
// vsync, or the cap when the software limiter paces below the panel. 0 when
// unknown (unlimited without vsync).
double PresentPeriod() {
  i32 fps = Settings::Get().FPSLimit();
  double hz = 0.0;
#if defined(__ANDROID__)
  if (const int thermal_cap = bd::platform::AndroidThermalFpsCap();
      thermal_cap > 0 && (fps == 0 || fps > thermal_cap))
    fps = thermal_cap;
  if (bd::gpu::Settings::Get().Vsync())
    hz = bd::platform::AndroidDisplayRefresh();
#endif
  double rate = fps > 0 ? double(fps) : hz;
  if (fps > 0 && hz > 0.0 && hz < rate)
    rate = hz;
  return rate > 0.0 ? 1.0 / rate : 0.0;
}

// Wall-clock dt is sampled at guest step start, which wanders a few ms against
// the vblank the frame is shown on. At 120 FPS that is ~30% of a frame, so the
// interpolated camera and characters wobble around their true positions even
// at a steady frame rate. Snapping dt to whole present intervals gives the
// display's exact cadence, and the residual carries the snapped-away time so
// the clock still tracks real time (a missed vblank becomes 2 intervals).
double g_snapResidual = 0.0;
double SnapDelta(double dt) {
  const double period = PresentPeriod();
  if (period <= 0.0) {
    g_snapResidual = 0.0;
    return dt;
  }
  const double total = dt + g_snapResidual;
  const double frames = std::max(1.0, std::round(total / period));
  const double snapped = frames * period;
  g_snapResidual = total - snapped;
  // A hitch or a refresh change: give up the correction instead of chasing it.
  if (std::abs(g_snapResidual) > period)
    g_snapResidual = 0.0;
  return snapped;
}

} // namespace

bool InterpolationActive() {
  const i32 fps = Settings::Get().FPSLimit();
  return (fps == 0 || fps > 30) && !SofdecMoviePlaying() &&
         !EventScenePlaying();
}

void Advance() {
#if defined(__ANDROID__)
  if (EventCutsceneFrozen()) {
    g_tickDue = false;
    g_alpha = 0.0f;
    g_lastTime = 0.0;
    g_accum = 0.0;
    g_logicElapsed = 0.0;
    g_snapResidual = 0.0;
    return;
  }
#endif
  if (!InterpolationActive()) {
    g_tickDue = true;
    g_alpha = 0.0f;
    g_lastTime = 0.0;
    g_accum = 0.0;
    g_logicElapsed = 0.0;
    g_tps = 30.0;
    g_snapResidual = 0.0;
    ++g_tickCount;
    return;
  }

  const double now = NowSeconds();
  double dt = (g_lastTime > 0.0) ? (now - g_lastTime) : kTick;
  g_lastTime = now;
  dt = std::clamp(SnapDelta(dt), 0.0, kMaxDelta);

  g_accum += dt;
  g_logicElapsed += dt;

  int ticks = 0;
  while (g_accum >= kTick - kTickEpsilon && ticks < kMaxTicksPerIter) {
    g_accum = std::max(0.0, g_accum - kTick);
    ++ticks;
  }
  if (ticks == kMaxTicksPerIter) {
    g_accum = 0.0;
  }

  g_tickDue = ticks > 0;
  if (g_tickDue) {
    // The guest executes one logic block, even if a hitch crossed two deadlines.
    ++g_tickCount;
    g_tps = g_tps * 0.95 + (1.0 / std::max(g_logicElapsed, 1e-6)) * 0.05;
    g_logicElapsed = 0.0;
  }
  g_alpha = static_cast<float>(std::clamp(g_accum / kTick, 0.0, 0.9999));
}

bool TickDue() { return g_tickDue; }
float Alpha() { return InterpolationActive() ? g_alpha : 0.0f; }
u64 TickCount() { return g_tickCount; }
double TicksPerSecond() { return g_tps; }

} // namespace bd::engine
