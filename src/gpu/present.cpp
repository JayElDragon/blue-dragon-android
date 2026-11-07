/**
 * @file    gpu/present.cpp
 * @brief   End of frame: the deferred clear, the swapchain
 * acquire/blit/present, and the pre-Runtime overlay-only present the installer
 * uses.
 *
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#include "gpu/frame.h"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <thread>

#include <plume_render_interface.h>

#include "gpu/gpu_profiling.h"

#include "core/logging.h"
#include "engine/engine.h"
#include "gpu/backend.h"
#include "gpu/constant_buffers.h"
#include "gpu/frame_stats.h"
#include "gpu/gpu_timing.h"
#include "gpu/output.h"
#include "gpu/screenshot.h"
#include "platform/platform.h"
#include "platform/android_performance.h"
#include "gpu/settings.h"
#include "gpu/device.h"
#include "core/threading.h"
#if defined(__ANDROID__)
#include <ctime>
#endif

namespace bd::gpu {

namespace {

// setVsyncEnabled only assigns the bool the present path reads, so applying it
// every frame is free and stops a resize (which rebuilds the swapchain with
// vsync on) leaving a stale value.
void ApplyVsync(VideoState &s) {
  if (s.swap_chain) {
    s.swap_chain->setVsyncEnabled(Settings::Get().Vsync());
  }
}

#if defined(__ANDROID__)
// Thread CPU time of the calling thread, the "actual work" ADPF wants: it
// excludes every blocking wait (fence, acquire, vsync, the pacing sleep).
int64_t ThreadCpuNs() {
  timespec ts{};
  if (clock_gettime(CLOCK_THREAD_CPUTIME_ID, &ts) != 0)
    return 0;
  return int64_t(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

// Fire-and-forget pipeline cache flush. Android may kill a backgrounded game
// without any shutdown, so the cache is written while playing: at most every
// 10 s and only when new pipelines were compiled. Runs off the render thread.
void MaybeSavePipelineCacheAsync() {
  using Clock = std::chrono::steady_clock;
  static Clock::time_point next_save = Clock::now() + std::chrono::seconds(10);
  static std::atomic<bool> saving{false};
  const auto now = Clock::now();
  if (now < next_save)
    return;
  next_save = now + std::chrono::seconds(10);
  bool expected = false;
  if (!saving.compare_exchange_strong(expected, true))
    return;
  std::thread([] {
    DemoteThreadToBackground();
    Video::SavePipelineCache();
    saving.store(false);
  }).detach();
}
#endif

// Sleeps (no busy-wait) so consecutive presents sit at least 1000/bd_fps_limit
// ms apart, and 0 disables. Pacing the render thread back-pressures the guest
// main thread through the DrawEnd event. Runs even under vsync, which paces to
// the monitor instead, and a 120Hz panel ran the loop at 120 under a 60 cap.
void PaceFrame(VideoState &s) {
#if defined(__ANDROID__)
  bd::platform::ApplyPendingAndroidFps();
#endif
  using Clock = std::chrono::steady_clock;
  static Clock::time_point next{};
  i32 fps = bd::engine::Settings::Get().FPSLimit();
#if defined(__ANDROID__)
  // Keep the requested setting intact. Thermal recovery restores it
  // automatically. Level 1 steps 120 -> 60 before level 2 forces 30, so heat
  // is shed gradually instead of jumping straight to 30 FPS.
  if (const int thermal_cap = bd::platform::AndroidThermalFpsCap();
      thermal_cap > 0 && (fps == 0 || fps > thermal_cap))
    fps = thermal_cap;

  // Ask the display for the user's cap (not the temporary 30 used by movies,
  // which would only cause needless mode switches).
  if (s.swap_chain)
    bd::platform::SetAndroidSurfaceFrameRate(s.swap_chain->getWindow(), fps);

  // ADPF: CPU work of this thread since the previous frame.
  {
    static int64_t last_cpu_ns = 0;
    const int64_t cpu_ns = ThreadCpuNs();
    if (last_cpu_ns > 0 && cpu_ns > last_cpu_ns)
      bd::platform::ReportAndroidFrameWork(cpu_ns - last_cpu_ns, fps > 0 ? fps : 60);
    last_cpu_ns = cpu_ns;
  }
  MaybeSavePipelineCacheAsync();
#endif
  // The Sofdec movie clock advances from the per-frame delta inside BD's
  // 30Hz-gated logic, so it only runs at 1.0x when the engine ticks at 30Hz.
  if (bd::engine::SofdecMoviePlaying())
    fps = 30;
  // Event cutscenes are coupled the same way (see EventScenePlaying), but never
  // raise a user cap already at or below 30.
  if ((fps == 0 || fps > 30) && bd::engine::EventScenePlaying())
    fps = 30;
  static i32 last_target_fps=-1;
  if(fps!=last_target_fps){next={};last_target_fps=fps;}
  if (fps <= 0) {
    next = {};
    return;
  }
  Clock::duration wake_early{};
#if defined(__ANDROID__)
  // With vsync on and the panel already running at the target rate, FIFO
  // present paces every frame exactly. Sleeping on top of it beats against the
  // vsync clock and turns into periodic 2-frame stutters (a frame that wakes
  // a fraction of a ms late misses its vblank). Only the software limiter's
  // job remains when the panel is faster than the cap (e.g. stuck at 120 Hz).
  {
    static u32 refresh_hz = 0;
    static u32 frames_until_query = 0;
    static i32 refresh_target=-1;
    if(refresh_target!=fps){frames_until_query=0;refresh_target=fps;}
    if (s.swap_chain && Video::HostDevice() &&
        Video::HostDevice()->getCapabilities().displayTiming) {
      if (frames_until_query == 0) {
        refresh_hz = s.swap_chain->getRefreshRate();
        frames_until_query = 120;
      }
      --frames_until_query;
    } else {
      refresh_hz = 0;
    }
    // Vulkan display timing is optional on Android. Use the *actual* display
    // refresh reported by Android when the driver cannot provide it.
    // Android's display callback reflects a mode/frame-rate override as soon
    // as it changes. A cached Vulkan query can lag by 120 frames and must not
    // cause an extra software sleep on top of the new FIFO cadence.
    const float android_hz=bd::platform::AndroidDisplayRefresh();
    const float actual_hz=android_hz>0?android_hz:float(refresh_hz);
    if (Settings::Get().Vsync() && actual_hz > 0 &&
        actual_hz <= float(fps) + 2.0f) {
      next = {};
      return;
    }
    // The panel is faster than the cap (60 on 120 Hz, a 30 FPS cutscene on
    // 60 Hz). Waking exactly on the deadline lands on the vblank edge, so a
    // fraction of a ms late misses it and the frame shows for one extra
    // refresh (1-3-1-3 judder). Wake half a refresh early and let FIFO hold
    // the present to the intended vblank.
    if (Settings::Get().Vsync() && actual_hz > 0)
      wake_early = std::chrono::duration_cast<Clock::duration>(
          std::chrono::duration<double>(0.5 / actual_hz));
  }
#endif
  const auto period = std::chrono::duration_cast<Clock::duration>(
      std::chrono::duration<double, std::milli>(1000.0 / fps));
  const auto now = Clock::now();
  if (next.time_since_epoch().count() != 0 && now < next) {
    std::this_thread::sleep_until(next - wake_early);
    next += period;
  } else {
    next = now + period;
  }
}

// A recorded list must still keep the ring's per-slot fence discipline. A frame
// that opened none deliberately leaves the ring unrotated, so destroys stamped
// this frame carry to this slot's next reuse. Releases 'lock' when it drains.
void AbandonFrame(VideoState &s, std::unique_lock<std::mutex> &lock) {
  s.frame_present_committed = true;
  if (!s.command_list_open)
    return;
  SubmitOpenListLocked(s);
  AdvanceAndWaitReused(s);
  const u32 reclaimed = s.frame.load(std::memory_order_relaxed);
  lock.unlock();
  DrainSlot(s, reclaimed);
}

// Rebuild the swapchain and everything keyed to its back buffers.
void RebuildSwapChain(VideoState &s) {
  // Execute the open list, do not just end it: plume's CPU-side state tracker
  // updates on barriers() while the GPU transitions fire on execute, so
  // abandoning a list leaves the tracker claiming states the GPU never reached.
  SubmitOpenListLocked(s);
  // Every slot's back buffer / framebuffer reference must retire before
  // resize() destroys the old back buffer COMs, so wait every submitted slot's
  // fence.
  for (u32 i = 0; i < kNumFrames; ++i) {
    if (s.command_list_submitted[i]) {
      s.queue->waitForCommandFence(s.fences[i].get());
      s.command_list_submitted[i] = false;
    }
  }
  s.framebuffers.clear();
#if REX_PLATFORM_ANDROID
  // History (v44-v50): an in-place resize() on a stale surface produced
  // VK_ERROR_NATIVE_WINDOW_IN_USE_KHR after backgrounding, so the code used to
  // always tear the surface down every 250 ms. That never fixed the real
  // cause and could loop forever (v50 test). v51 below: in-place first when
  // the ANativeWindow is unchanged, full rebuild only when it changed or the
  // in-place attempt failed.
  bool rebuilt = false;

  // v51: ask SDL which ANativeWindow is current first. If it is the SAME
  // window the swapchain was built on, a plain in-place resize() is the
  // correct, cheap path (plume now drains the device and retires the old
  // swapchain properly on failure). Only a window that CHANGED underneath us
  // (backgrounding, surface recreation) needs the full surface teardown.
  plume::RenderWindow cur_window{};
  const bool have_window =
      s.window && bd::platform::GetNativeRenderWindow(s.window, cur_window);
  if (have_window && s.swap_chain && s.swap_chain->getWindow() == cur_window) {
    rebuilt = s.swap_chain->resize() && BuildFramebuffers(s) &&
              BuildPresentSemaphores(s);
    if (rebuilt)
      return;
    BD_ERROR("[diag v51] in-place swapchain resize failed (window {}, {}x{}); "
             "falling back to full surface rebuild",
             static_cast<const void *>(cur_window), s.swap_chain->getWidth(),
             s.swap_chain->getHeight());
    s.framebuffers.clear();
  }

  const auto now = std::chrono::steady_clock::now();
  const bool attempting =
      s.window &&
      now - s.last_surface_rebuild_attempt > std::chrono::milliseconds(250);
  if (attempting) {
    s.last_surface_rebuild_attempt = now;
    s.swap_chain.reset(); // plume drains the device before releasing the surface
    if (have_window) {
      plume::RenderSwapChainDesc desc(cur_window,
                                      plume::RenderFormat::R8G8B8A8_UNORM,
                                      kNumFrames + 1);
      s.swap_chain = s.queue->createSwapChain(desc);
      rebuilt = s.swap_chain && s.swap_chain->resize() && BuildFramebuffers(s) &&
                BuildPresentSemaphores(s);
    }
    // Only log on an actual attempt (throttled above) -- every frame spent
    // waiting out the cooldown would otherwise flood the log the same way
    // the untraced retry loop flooded Logcat before this existed.
    if (!rebuilt) {
      if (s.swap_chain && s.swap_chain->getWidth() && s.swap_chain->getHeight())
        BD_ERROR("Swap chain rebuild failed (window {})",
                 static_cast<const void *>(cur_window)); // 0x0 is benign
      else if (!have_window)
        BD_ERROR("Swap chain rebuild skipped: no ANativeWindow from SDL");
    }
  }
#else
  if (!s.swap_chain->resize() || !BuildFramebuffers(s) ||
      !BuildPresentSemaphores(s)) {
    if (s.swap_chain->getWidth() && s.swap_chain->getHeight())
      BD_ERROR("Swap chain resize failed"); // minimized 0x0 is benign
  }
#endif
  // Engine-facing dims are latched at boot, so a resize moves only the blit
  // dest.
}

// BD renders its whole frame with RT[0] implicit, so the finished image lives
// in the back_buffer_surface placeholder and the frontBuffer handed to Swap is
// an empty guest surface that must not outrank it. 'chosen' reports the pick
// before the deferred resolve redirect, which the late-clear guard needs.
GuestTexture *SelectPresentSource(VideoState &s, GuestTexture *frontBuffer,
                                  GuestTexture *&chosen) {
  GuestTexture *last_rt = s.last_drawn_rt[s.recording_slot()];
  GuestTexture *rt = (s.back_buffer_surface && last_rt == s.back_buffer_surface)
                         ? s.back_buffer_surface
                     : (frontBuffer && frontBuffer->texture) ? frontBuffer
                     : last_rt                               ? last_rt
                     : s.last_resolved_dst ? s.last_resolved_dst
                                           : s.back_buffer_surface;
  chosen = rt;
  // A deferred resolve dst still has its content in the source surface. Not for
  // an MSAA source: the gamma blit samples a Texture2D SRV while the descriptor
  // is a Texture2DMS view.
  if (rt && rt->sourceSurface && rt->sourceSurface != rt &&
      rt->sourceSurface->texture &&
      rt->sourceSurface->sampleCount == plume::RenderSampleCount::COUNT_1 &&
      rt->sourceSurface->descriptorIndex != kInvalidDescriptorIndex) {
    rt = rt->sourceSurface;
  }
  return rt;
}

// Per-frame order: RT[0] -> COLOR_WRITE (+ late clear if no draw bound it)
// -> SHADER_READ, then back buffer -> COLOR_WRITE, fullscreen tri sampling
// RT[0]
// -> PRESENT.
void RecordPresentPass(VideoState &s, GuestTexture *rt, GuestTexture *chosen,
                       plume::RenderTexture *back,
                       plume::RenderFramebuffer *back_fb) {
  BD_GPU_ZONE("RecordPresentPass");
  if (rt->layout != plume::RenderTextureLayout::COLOR_WRITE &&
      rt->layout != plume::RenderTextureLayout::SHADER_READ) {
    const bool needs_discard =
        (rt->layout == plume::RenderTextureLayout::UNKNOWN);
    s.command_list->barriers(
        plume::RenderBarrierStage::GRAPHICS,
        plume::RenderTextureBarrier(rt->texture,
                                    plume::RenderTextureLayout::COLOR_WRITE));
    rt->layout = plume::RenderTextureLayout::COLOR_WRITE;
    // discardTexture requires RT/DS state, which the barrier just set. Same as
    // BindDrawFramebuffer.
    if (needs_discard)
      s.command_list->discardTexture(rt->texture);
  }
  // Late clear only for the placeholder back buffer (no draws this frame).
  // Clearing last_resolved_dst/last_drawn_rt would erase what is being blitted.
  const bool clear_target_is_engine_content =
      (chosen == s.last_resolved_dst) ||
      (chosen == s.last_drawn_rt[s.recording_slot()]) || (rt != chosen);
  if (s.clear_pending && !clear_target_is_engine_content &&
      rt->layout == plume::RenderTextureLayout::COLOR_WRITE) {
    plume::RenderFramebuffer *rt_fb = GetFramebuffer(s, rt, nullptr);
    if (rt_fb) {
      s.command_list->setFramebuffer(rt_fb);
      s.command_list->clearColor(0, ArgbToRenderColor(s.clear_color_argb));
      s.command_list->setFramebuffer(nullptr);
    }
  }

  s.clear_pending = false;

  s.command_list->barriers(
      plume::RenderBarrierStage::GRAPHICS,
      plume::RenderTextureBarrier(rt->texture,
                                  plume::RenderTextureLayout::SHADER_READ));
  rt->layout = plume::RenderTextureLayout::SHADER_READ;

  const u32 swap_w = s.swap_chain->getWidth();
  const u32 swap_h = s.swap_chain->getHeight();
  const u32 gamma_src_desc = rt->descriptorIndex;

  s.command_list->barriers(plume::RenderBarrierStage::GRAPHICS,
                           plume::RenderTextureBarrier(
                               back, plume::RenderTextureLayout::COLOR_WRITE));
  s.command_list->setFramebuffer(back_fb);

  // Fits what BD actually rendered rather than what the cvar asks for, so a
  // live aspect change or a resize cannot stretch the image: neither moves the
  // latched render rect. A Sofdec movie is prerendered 16:9 and BD stretches it
  // across that rect, so fitting the present to the design ratio squeezes it
  // back out. Stretch mode asked for the distortion and keeps it.
#if REX_PLATFORM_ANDROID
  // Android always fills the actual surface, independently of the chosen
  // internal render resolution or the current display's dimensions.
  const double present_aspect = 0.0;
#else
  const double present_aspect =
      (bd::engine::SofdecMoviePlaying() && !Output::StretchToFill())
          ? kDesignCanvasAspect
          : Output::RenderAspect();
#endif
  u32 fit_w = swap_w, fit_h = swap_h;
  i32 off_x = 0, off_y = 0;
  Output::ComputeFit(swap_w, swap_h, present_aspect, fit_w, fit_h, off_x,
                          off_y);
  if (fit_w != swap_w || fit_h != swap_h) {
    // Clear the whole back buffer so the uncovered edges show as black bars.
    s.command_list->clearColor(0, plume::RenderColor(0.0f, 0.0f, 0.0f, 1.0f));
  }
  s.command_list->setViewports(plume::RenderViewport(
      static_cast<float>(off_x), static_cast<float>(off_y),
      static_cast<float>(fit_w), static_cast<float>(fit_h)));
  s.command_list->setScissors(
      plume::RenderRect(off_x, off_y, off_x + static_cast<i32>(fit_w),
                        off_y + static_cast<i32>(fit_h)));
  // pow(color, guest scanout ramp exponent * kPresentGamma), then the guest TV
  // display correction curve at kPresentDisplayCorrection strength. Pipeline
  // layout + bindless sets were bound once at BeginCommandList.
  constexpr float kPresentGamma = 1.0f;             // guest ramp unscaled
  constexpr float kPresentDisplayCorrection = 1.0f; // full X360 scanout curve
  s.command_list->setPipeline(s.gamma_correction_pipeline.get());
  struct PresentPushConstants {
    u32 descriptor_index;
    u32 descriptor_index_2;
    float gamma;
    float display_correction;
  } pc{gamma_src_desc, 0, s.guest_gamma * kPresentGamma,
       kPresentDisplayCorrection};
  s.command_list->setGraphicsPushConstants(kCopyPushConstantRangeIndex, &pc,
                                           kCopyPushConstantByteOffset,
                                           sizeof(pc));
  s.command_list->drawInstanced(3, 1, 0, 0);

  // One-shot screenshot of the post-gamma game frame, before the overlay.
  ServiceOnPresent(s, back, back_fb, swap_w, swap_h);

  // Overlays (the F3 menu) cover the whole window, not the letterboxed rect.
  s.command_list->setViewports(plume::RenderViewport(
      0.0f, 0.0f, static_cast<float>(swap_w), static_cast<float>(swap_h)));
  s.command_list->setScissors(plume::RenderRect(0, 0, static_cast<i32>(swap_w),
                                                static_cast<i32>(swap_h)));

  // Onto the back buffer while it is still bound + COLOR_WRITE. The hook
  // marshals to the UI thread (ImGui is not thread-safe) and records into this
  // list while this guest thread is parked, so it runs under the s.mutex we
  // already hold.
  if (g_overlay_draw_hook) {
    g_overlay_draw_hook(s.command_list, back_fb, swap_w, swap_h);
  }

  s.command_list->setFramebuffer(nullptr);
  s.command_list->barriers(
      plume::RenderBarrierStage::GRAPHICS,
      plume::RenderTextureBarrier(back, plume::RenderTextureLayout::PRESENT));
}

} // namespace

void Video::RequestClear(u32 flags, u32 color_argb, float depth, u32 stencil) {
  auto &s = state();
  std::lock_guard lock(s.mutex);
  s.clear_pending = true;
  s.clear_flags = flags;
  s.clear_color_argb = color_argb;
  s.clear_depth = depth;
  s.clear_stencil = stencil;
  // BD's frame model is Clear -> draws -> Swap, so the first Clear is the frame
  // boundary. Opening the list twice is safe, so the paired second Clear is a
  // no-op. Without it draws record into a closed list and vanish.
  s.frame_present_committed = false;
  BeginCommandList(s);

  // X360 Clear hits the bound RT immediately, while reblue defers so the next
  // draw folds it into a load op. A color clear whose RT then receives no draw
  // would float to an unrelated RT, so between passes with a real color target
  // clear now. The deferred path still covers depth, stencil and mid-pass.
  GuestTexture *rt = s.render_target;
  if (s.command_list_open && (flags & 0x1u) != 0 && rt && rt->texture &&
      !s.draw_framebuffer_bound) {
    // The clear wipes rt, so deferred resolves out of it must copy first. A
    // pending resolve into it is fully replaced, so that link just drops.
    MaterializeOutboundLocked(s, rt);
    DetachSourceSurfaceLocked(s, rt);
    const bool fresh = rt->layout == plume::RenderTextureLayout::UNKNOWN;
    if (rt->layout != plume::RenderTextureLayout::COLOR_WRITE) {
      plume::RenderTextureBarrier b(rt->texture,
                                    plume::RenderTextureLayout::COLOR_WRITE);
      s.command_list->barriers(plume::RenderBarrierStage::GRAPHICS, &b, 1);
      rt->layout = plume::RenderTextureLayout::COLOR_WRITE;
    }
    if (fresh)
      s.command_list->discardTexture(rt->texture);
    if (plume::RenderFramebuffer *fb = GetFramebuffer(s, rt, nullptr)) {
      s.command_list->setFramebuffer(fb);
      s.command_list->clearColor(0, ArgbToRenderColor(color_argb));
      s.command_list->setFramebuffer(nullptr);
      s.clear_flags &= ~0x1u;
      if ((s.clear_flags & 0x30u) == 0)
        s.clear_pending = false;
    }
  }
}

void Video::RequestResize() {
  state().resize_requested.store(true, std::memory_order_release);
}

void Video::Present(GuestTexture *frontBuffer) {
  auto &s = state();
  // Before the lock: shutdown runs on the UI thread, so a Present that reached
  // the overlay hook would marshal into a thread no longer pumping, holding
  // s.mutex while it waits.
  if (s.shutting_down.load(std::memory_order_acquire))
    return;
  std::unique_lock lock(s.mutex);
  if (!s.ready || s.shutting_down.load(std::memory_order_acquire)) {
    return;
  }
  // One back buffer present per engine frame, and RequestClear reopens the
  // gate.
  if (s.frame_present_committed) {
    return;
  }

  const bool resize_requested =
      s.resize_requested.exchange(false, std::memory_order_acq_rel);
  if (!s.swap_chain || s.swap_chain->needsResize() || resize_requested) {
    RebuildSwapChain(s);
  }

  // Empty after a failed or skipped resize (minimized), and indexing it is a
  // UAF.
  if (!s.swap_chain || s.framebuffers.empty()) {
    AbandonFrame(s, lock);
#if REX_PLATFORM_ANDROID
    // SDL releases the native window while Android backgrounds the activity.
    // RebuildSwapChain may therefore leave no swapchain until the surface
    // returns. Do not spin guest frames while waiting for it.
    if (lock.owns_lock())
      lock.unlock();
    std::this_thread::sleep_for(std::chrono::milliseconds(33));
#endif
    return;
  }

  using Clock = std::chrono::steady_clock;
  const auto ms_since = [](Clock::time_point t0) {
    return std::chrono::duration<double, std::milli>(Clock::now() - t0).count();
  };
  PresentBreakdown pb;

  u32 texture_index = 0;
  {
    BD_CPU_ZONE("AcquireTexture");
    const auto t0 = Clock::now();
    if (!s.swap_chain->acquireTexture(
            s.acquire_semaphores[s.frame.load(std::memory_order_relaxed)].get(),
            &texture_index)) {
      return;
    }
    pb.acquire_ms = ms_since(t0);
  }

  plume::RenderTexture *back = s.swap_chain->getTexture(texture_index);
  plume::RenderFramebuffer *back_fb = s.framebuffers[texture_index].get();

  GuestTexture *chosen = nullptr;
  GuestTexture *rt = SelectPresentSource(s, frontBuffer, chosen);

  // An MSAA rt must never reach the gamma blit: its descriptor is a Texture2DMS
  // view, the blit shader samples a Texture2D. A correct frame ends on a
  // resolved single-sample surface, so an MSAA one here is already wrong
  // upstream, so skip the blit rather than crash the present.
  const bool have_rt_blit =
      rt && rt->texture && rt->descriptorIndex != kInvalidDescriptorIndex &&
      rt->sampleCount == plume::RenderSampleCount::COUNT_1;
  if (!have_rt_blit) {
    static std::atomic<u32> s_log{0};
    const u32 n = s_log.fetch_add(1, std::memory_order_relaxed);
    if (n < 5) {
      BD_ERROR("Present #{} skipped: no drawable RT", n);
    }
    AbandonFrame(s, lock);
    return;
  }

  // Reopens a closed list, so end() below always has one.
  BeginCommandList(s);
  RecordPresentPass(s, rt, chosen, back, back_fb);

  const u32 cur = s.frame.load(std::memory_order_relaxed);
  FrameEnd(s.command_list);
  s.command_lists[cur]->end();
  s.command_list_open = false;

  const plume::RenderCommandList *lists[] = {s.command_lists[cur].get()};
  plume::RenderCommandSemaphore *waits[] = {s.acquire_semaphores[cur].get()};
  // Indexed by the acquired swapchain image, not the frame-in-flight slot:
  // see the render_semaphores declaration on VideoState.
  plume::RenderCommandSemaphore *signals[] = {
      s.render_semaphores[texture_index].get()};
  // NOT the frame just submitted: AdvanceAndWaitReused waits the slot about to
  // be reused, one frame old. That gap is the CPU/GPU overlap.
  {
    BD_CPU_ZONE("Submit");
    const auto t0 = Clock::now();
    s.queue->executeCommandLists(lists, 1, waits, 1, signals, 1,
                                 s.fences[cur].get());
    pb.submit_ms = ms_since(t0);
  }
  s.command_list_submitted[cur] = true;
  ApplyVsync(s);
  {
    BD_CPU_ZONE("PresentSwap");
    const auto t0 = Clock::now();
    // A removed device fails Present first, and the fence wait below still
    // returns (removal signals every fence), so without this the next D3D12
    // call is the one that reports the loss.
    if (!s.swap_chain->present(texture_index, signals, 1)) {
      CheckDeviceRemoved("swapchain present");
    }
    pb.present_ms = ms_since(t0);
  }
  const auto wait_t0 = Clock::now();
  {
    BD_CPU_ZONE("WaitFence");
    AdvanceAndWaitReused(s);
  }
  pb.fence_ms = ms_since(wait_t0);
  RecordGPUWait(pb.fence_ms);
  const u32 reclaimed = s.frame.load(std::memory_order_relaxed);
  s.frame_present_committed = true;
  BD_FRAME_MARK();
  UpdateFrameStats();
  // The reused slot's fence has signalled, so resources released kNumFrames ago
  // can no longer be referenced by in-flight work. Drop the lock first, since
  // DrainSlot re-acquires it per entry.
  lock.unlock();
  {
    BD_CPU_ZONE("DrainSlot");
    const auto t0 = Clock::now();
    DrainSlot(s, reclaimed);
    pb.drain_ms = ms_since(t0);
  }
  {
    BD_CPU_ZONE("PaceFrame");
    const auto t0 = Clock::now();
    PaceFrame(s);
    pb.pace_ms = ms_since(t0);
  }
  RecordFrameSample(pb);
}

void Video::PresentOverlayFrame() {
  auto &s = state();
  if (s.shutting_down.load(std::memory_order_acquire))
    return;
  std::unique_lock lock(s.mutex);
  if (!s.swap_chain || s.ready)
    return;

  const bool resize_requested =
      s.resize_requested.exchange(false, std::memory_order_acq_rel);
  if (s.swap_chain->needsResize() || resize_requested) {
    for (u32 i = 0; i < kNumFrames; ++i) {
      if (s.command_list_submitted[i]) {
        s.queue->waitForCommandFence(s.fences[i].get());
        s.command_list_submitted[i] = false;
      }
    }
    s.framebuffers.clear();
    if (!s.swap_chain->resize() || !BuildFramebuffers(s) ||
        !BuildPresentSemaphores(s)) {
      if (s.swap_chain->getWidth() && s.swap_chain->getHeight())
        BD_ERROR("Swap chain resize failed");
    }
  }
  if (s.framebuffers.empty())
    return;

  const u32 cur = s.frame.load(std::memory_order_relaxed);
  u32 texture_index = 0;
  if (!s.swap_chain->acquireTexture(s.acquire_semaphores[cur].get(),
                                    &texture_index)) {
    return;
  }
  plume::RenderTexture *back = s.swap_chain->getTexture(texture_index);
  plume::RenderFramebuffer *back_fb = s.framebuffers[texture_index].get();
  const u32 swap_w = s.swap_chain->getWidth();
  const u32 swap_h = s.swap_chain->getHeight();

  BeginCommandList(s);
  if (!s.command_list_open)
    return;

  s.command_list->barriers(plume::RenderBarrierStage::GRAPHICS,
                           plume::RenderTextureBarrier(
                               back, plume::RenderTextureLayout::COLOR_WRITE));
  s.command_list->setFramebuffer(back_fb);
  s.command_list->clearColor(0, plume::RenderColor(0.0f, 0.0f, 0.0f, 1.0f));
  s.command_list->setViewports(plume::RenderViewport(
      0.0f, 0.0f, static_cast<float>(swap_w), static_cast<float>(swap_h)));
  s.command_list->setScissors(plume::RenderRect(0, 0, static_cast<i32>(swap_w),
                                                static_cast<i32>(swap_h)));
  if (g_overlay_draw_hook) {
    g_overlay_draw_hook(s.command_list, back_fb, swap_w, swap_h);
  }
  s.command_list->setFramebuffer(nullptr);
  s.command_list->barriers(
      plume::RenderBarrierStage::GRAPHICS,
      plume::RenderTextureBarrier(back, plume::RenderTextureLayout::PRESENT));

  FrameEnd(s.command_list);
  s.command_lists[cur]->end();
  s.command_list_open = false;
  const plume::RenderCommandList *lists[] = {s.command_lists[cur].get()};
  plume::RenderCommandSemaphore *waits[] = {s.acquire_semaphores[cur].get()};
  // Indexed by the acquired swapchain image, not the frame-in-flight slot:
  // see the render_semaphores declaration on VideoState.
  plume::RenderCommandSemaphore *signals[] = {
      s.render_semaphores[texture_index].get()};
  s.queue->executeCommandLists(lists, 1, waits, 1, signals, 1,
                               s.fences[cur].get());
  s.command_list_submitted[cur] = true;
  ApplyVsync(s);
  if (!s.swap_chain->present(texture_index, signals, 1)) {
    CheckDeviceRemoved("swapchain present (overlay)");
  }
  AdvanceAndWaitReused(s);
  const u32 reclaimed = s.frame.load(std::memory_order_relaxed);
  lock.unlock();
  DrainSlot(s, reclaimed);
  RecordBlankFrameSample();
  // No PaceFrame: the installer tick scheduler paces, and sleeping here would
  // only delay SDL event handling on the UI thread.
}

} // namespace bd::gpu
