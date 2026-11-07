/**
 * @file    gpu/frame_stats.h
 * @brief   Per-present render thread frame statistics for the F3 debug menu.
 *
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#pragma once

#include <string>

#include <rex/types.h>

namespace bd::gpu {

struct FrameStats {
  f64 frame_time_ms = 0.0;
  f64 fps = 0.0;
  f64 logic_tps = 0.0;
  u64 frame_count = 0;
  f64 gpu_wait_ms = 0.0; // CPU time blocked on the GPU fence each frame
  u32 draws = 0;
};

// EMA of the per-frame CPU block on the GPU fence (AdvanceAndWaitReused). Large
// => GPU-bound, near-zero => CPU/record-bound.
void RecordGPUWait(f64 ms);

// Wall time Present() spent blocked in each phase. What is left over (guest sim
// and command recording) becomes PerfSample::other_ms.
struct PresentBreakdown {
  f64 acquire_ms = 0.0; // swapchain acquireTexture
  f64 submit_ms = 0.0;  // executeCommandLists
  f64 present_ms = 0.0; // swapchain present (blocks under FIFO/vsync)
  f64 fence_ms = 0.0;   // wait on the reused slot's fence (GPU depth)
  f64 drain_ms = 0.0;   // deferred destroys
  f64 pace_ms = 0.0;    // bd_fps_limit sleep
};

// Once per presented frame, after PaceFrame.
void RecordFrameSample(const PresentBreakdown &b);

// The pre-guest overlay path, so a capture also covers installer and boot
// frames instead of starting with a gap.
void RecordBlankFrameSample();

// Once per presented frame, before RecordFrameSample.
void UpdateFrameStats();

// Per draw call.
void NoteDraw();

// Per frame, like NoteDraw. On Vulkan every barriers() call ends the active
// render pass and every framebuffer bind starts one, so these measure
// render pass churn.
enum class BarrierSite : u8 { DrawFb, TexUpload, Resolve, Occlusion };
void NoteBarrierCall(u32 barrier_count, BarrierSite site);
void NoteFbBind();
void NotePSOSwitch();

enum class ResolveOp : u8 {
  EagerCopy,   // non-aliasable resolve, copied at Resolve time
  LazyLink,    // aliasable resolve, deferred as a sourceSurface link
  Materialize, // a deferred link forced to copy
  DeadElide,   // a deferred link superseded by a re-resolve, never paid for
  Seed,        // composite-chain tile seed copy
};
void NoteResolveOp(ResolveOp op);

// GPU-side time from timestamp queries (gpu_timing), one frame late: the total
// command list span, then the draw and resolve portions of it. The remainder is
// barriers and pass re-begins.
void RecordGPUTime(f64 total_ms, f64 draw_ms, f64 resolve_ms);

FrameStats GetFrameStats();

// GPU device name (e.g. "Xclipse 920", "Adreno 740"), published once by
// Video::CreateHostDevice() after the Plume device is created. Thread-safe:
// unlike GetFrameStats() this isn't touched every frame, so a plain
// mutex-guarded string is enough -- used by the Android HUD (JNI, running
// on the UI thread) to show the GPU without duplicating what the engine
// already resolved. Returns "unknown" before the device exists yet (e.g.
// during the SetupActivity/pre-boot window on Android).
void PublishGpuDeviceName(std::string name);
std::string GetGpuDeviceName();

} // namespace bd::gpu
