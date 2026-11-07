/**
 * @file    engine/frame_interp.cpp
 * @brief   Render interpolation between the 30Hz logic ticks of the fps unlock.
 *
 * @copyright Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *            All rights reserved.
 * @license   BSD 3-Clause License
 *            See LICENSE file in the project root for full license text.
 */
#include "engine/frame_interp.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <unordered_map>
#include <unordered_set>

#include <rex/hook.h>
#include <rex/ppc.h>
#include <rex/runtime.h>
#include <rex/system/function_dispatcher.h>
#include <rex/types.h>

#include "core/memory_helpers.h"
#include "engine/d2anime/anime_mouse.h"
#include "engine/d2anime/d2anime_task.h"
#include "engine/frame_clock.h"
#include "engine/pose_history.h"
#include "engine/guest_prim.h"
#include "engine/glyph_set.h"
#include "engine/menus/camp_settings.h"
#include "engine/menus/local_map.h"
#include "engine/mouse_cursor.h"
#include "engine/virtual_buttons.h"
#include "gpu/gpu.h"

namespace {

// bdCameraRenderSetup receives the viewport, not its embedded camera.
// At 0x8213CAC8 it puts viewport+432 into render descriptor+8. The
// bdRenderViewSubmit path then loads that camera and passes camera+160
// as bdBuildViewMatrix's r4. Cache/lookup must use the same viewport root.
constexpr u32 kEmbeddedCameraOffset = 432;
constexpr u32 kCamViewOffset = kEmbeddedCameraOffset + 160;
constexpr u32 kCamEyeOffset = kEmbeddedCameraOffset + 288;
// Match re:Blue's soft/hard displacement thresholds in world units.
constexpr float kHardCutDistance = 128.0f;
constexpr float kSoftCutDistance = 20.0f;
constexpr float kCutRatio = 10.0f;
bool IsJump(float stepSq, float lastStepSq) {
  if (stepSq >= kHardCutDistance * kHardCutDistance)
    return true;
  return stepSq > kSoftCutDistance * kSoftCutDistance &&
         stepSq > kCutRatio * kCutRatio * lastStepSq;
}
// Rotation similarity floor: trace(prevR^T currR)/3 = (1+2cos(theta))/3.
// 0.90 ~= a 32-degree single-tick turn, beyond any authored pan, so cutscene
// shot cuts snap while pans still interpolate.
constexpr float kCutRotDot = 0.90f;

struct CamEntry {
  float prevView[16];
  float currView[16];
  float prevEye[3];
  float currEye[3];
  u64 lastTick = 0;
  u64 lastSeen = 0;
  bool valid = false;
  bool eyeCut = false; // decided once per tick, from this and the last move
};

std::unordered_map<u32, CamEntry> g_cams; // render-thread only
u64 g_camFrame = 0;
u32 g_viewScratch = 0; // guest scratch holding the interpolated view matrix
bool g_inCameraRender =
    false; // true only inside bdCameraRenderSetup (render thread)

void ReadFloats(be_f32 *p, float *out, int n) {
  for (int i = 0; i < n; ++i)
    out[i] = p[i];
}
void WriteFloats(be_f32 *p, const float *in, int n) {
  for (int i = 0; i < n; ++i)
    p[i] = in[i];
}
float EyeDistSq(const float a[3], const float b[3]) {
  const float dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
  return dx * dx + dy * dy + dz * dz;
}
void LerpMatrix(const float a[16], const float b[16], float t, float out[16]) {
  for (int i = 0; i < 16; ++i)
    out[i] = a[i] + (b[i] - a[i]) * t;
}

void PruneCams() {
  for (auto it = g_cams.begin(); it != g_cams.end();) {
    if (g_camFrame - it->second.lastSeen > 4)
      it = g_cams.erase(it);
    else
      ++it;
  }
}

// bdSceneNodeProcessRenderCmds uploads the current bone palette to VS reg 0x3C
// and, 0x600 bytes later in the same stack frame, the previous-frame palette to
// reg 0x9C (motion blur). Max 24 bones x 64B. Object world (reg 0x14) and its
// previous (reg 0x2C) are one 4x4 matrix each.
constexpr int kPaletteFloats = 24 * 16;
constexpr int kWorldFloats = 16;
u32 g_paletteScratch = 0; // guest scratch for the interpolated palette
u32 g_worldScratch = 0;   // guest scratch for the interpolated world
u32 g_drawPalette = 0; // actual palette submitted for this draw
u32 g_drawWorld = 0;   // actual model matrix submitted for this draw

// Cut/teleport snap thresholds: translation jump over kObjCutDist in one tick,
// or a rotation basis row turning past ~75 degrees. Bone translations are
// not compared to a rotation-sized threshold: moving legs can exceed it.
constexpr float kObjCutRotDot = 0.25f;

template<class Current,class Previous>
bool WorldMatrixDiscontinuous(const Current *cur, const Previous *prv,
                              float lastStepSq) {
  float d2 = 0.0f;
  for (int i = 12; i < 15; ++i) {
    const float d = static_cast<float>(cur[i]) - static_cast<float>(prv[i]);
    d2 += d * d;
  }
  if (IsJump(d2, lastStepSq))
    return true;
  for (int r = 0; r < 12; r += 4) {
    float dot = 0.0f, mc = 0.0f, mp = 0.0f;
    for (int i = r; i < r + 3; ++i) {
      const float c = cur[i], p = prv[i];
      dot += c * p;
      mc += c * c;
      mp += p * p;
    }
    const float denom = std::sqrt(mc * mp);
    if (denom > 1e-6f && dot / denom < kObjCutRotDot)
      return true;
  }
  return false;
}

// Histories are keyed by the pair of native model buffers, independent of
// which buffer is current this frame. A palette group also needs its stable
// render-command position: different meshes reuse the same guest stack.
using WorldHistory = bd::engine::PoseHistory<kWorldFloats>;
using BoneHistory = bd::engine::PoseHistory<kPaletteFloats>;
struct BoneKey {
  u64 owner;
  u32 command;
  bool operator==(const BoneKey &) const = default;
};
struct BoneKeyHash {
  std::size_t operator()(const BoneKey &key) const {
    return std::hash<u64>{}(key.owner) ^ (std::hash<u32>{}(key.command) << 1);
  }
};
std::unordered_map<u64,WorldHistory> g_worldHistory;
std::unordered_map<BoneKey,BoneHistory,BoneKeyHash> g_boneHistory;
u64 g_poseOwner=0;
bool g_poseSnap=true;
u64 g_lastPosePrune=0;

void ClearPoseHistory() {
  if(!g_worldHistory.empty())g_worldHistory.clear();
  if(!g_boneHistory.empty())g_boneHistory.clear();
  g_poseOwner=0;g_poseSnap=true;
}
void PrunePoseHistory(u64 tick) {
  if(tick>=g_lastPosePrune&&tick-g_lastPosePrune<120)return;
  g_lastPosePrune=tick;
  auto stale=[tick](const auto &item){return item.second.tick>tick||tick-item.second.tick>2;};
  std::erase_if(g_worldHistory,stale);
  std::erase_if(g_boneHistory,stale);
}
template<std::size_t N>
u32 WritePose(const bd::engine::PoseHistory<N> &pose,float alpha,u32 &scratch) {
  if(!scratch)scratch=bd::gpu::HostHeap::Get().AllocGuest(N*4,16);
  auto *dst=scratch?bd::mem::at<be_f32>(scratch):nullptr;
  if(!dst)return 0;
  for(std::size_t i=0;i<pose.count;++i)dst[i]=pose.At(i,alpha);
  return scratch;
}

} // namespace

// Skip the 30Hz logic block on non-tick frames. r28=0xDEAD0000 is the sentinel
// the skipped lis would load (the render block DEAD root checks read it
// unreloaded).
bool bdLogicTickGateHook(PPCRegister &r28) {
  if (bd::engine::TickDue())
    return false;
  r28.u64 = 0xDEAD0000;
  return true;
}

// The master animation clock ticks once per present, so freeze it on
// interpolated frames. No-op at <=30Hz, where TickDue() is always true.
bool bdFrameClockGateHook() { return !bd::engine::TickDue(); }

// Render-side accumulators step once per rendered frame with no delta time.
// Only the accumulation store is skipped, the uploads and draws after it
// re-read the unchanged values.
bool bdShaderAnimGateHook() { return !bd::engine::TickDue(); }

// The ambient recovery ramp steps a fixed 0.1 per call with no delta time, and
// runs outside the 30Hz block while the logic that rewrites the darkened
// ambient runs only on ticks. Ungated, several steps accumulate between ticks
// and the player ramps bright then snaps back.
bool bdPlayerAmbientRampGateHook() { return !bd::engine::TickDue(); }

// Event camera cuts retire the outgoing shot draw-once-then-hide: the cut tick
// arms a one-shot flag and the next Draw consumes it. The consume runs at tick
// start, ahead of that tick's logic, because a cut window re-arms the hide
// every tick and a later consume kills the fresh re-arm.
constexpr u32 kIssObjectVtableEA = 0x8208AFA4;
constexpr u32 kIssActorVtableEA = 0x8208B334;
constexpr u32 kIssActorHideFnEA = 0x82410A18; // clears issActor +0x14C

namespace {
struct IssObject_t {
  u8 _pad000[0x9E0];
  be_u32 hideConsume; // Draw writes 0 to cancel the armed hide
  be_u32 hideArm;     // cut tick arms the one-shot hide
};
static_assert(offsetof(IssObject_t, hideConsume) == 0x9E0);
static_assert(offsetof(IssObject_t, hideArm) == 0x9E4);
static_assert(sizeof(IssObject_t) == 0x9E8);

// issActor__ApplySpecialModelFlags (kIssActorHideFnEA) is the consume path.
// It clears +0x14C in the guest, which is not modeled here.
struct IssActor_t {
  u8 _pad000[0x150];
  be_u32 hideArm;
};
static_assert(offsetof(IssActor_t, hideArm) == 0x150);
static_assert(sizeof(IssActor_t) == 0x154);
} // namespace

namespace {
std::unordered_set<u32> g_evtHidePending;
} // namespace

bool bdEvtShotHideDeferHook(PPCRegister &r31) {
  if (!bd::engine::InterpolationActive()) {
    g_evtHidePending.clear();
    return false;
  }
  if (g_evtHidePending.size() > 256)
    g_evtHidePending.clear();
  g_evtHidePending.insert(r31.u32);
  return true;
}

namespace {
void FlushEvtHidePending() {
  if (g_evtHidePending.empty())
    return;
  auto *dispatcher = REX_KERNEL_STATE()->function_dispatcher();
  for (const u32 obj : g_evtHidePending) {
    const u32 vtable = bd::mem::load<u32>(obj);
    if (vtable == kIssObjectVtableEA) {
      if (auto *o = bd::mem::at<IssObject_t>(obj)) {
        if (o->hideArm != 0)
          o->hideConsume = 0;
      }
    } else if (vtable == kIssActorVtableEA) {
      if (auto *a = bd::mem::at<IssActor_t>(obj)) {
        if (a->hideArm != 0) {
          if (auto *fn = dispatcher->GetFunction(kIssActorHideFnEA))
            rex::ppc::GuestToHostFunction<void>(fn, obj);
        }
      }
    }
  }
  g_evtHidePending.clear();
}
} // namespace

// The blink arm flag is set once per logic tick and consumed by the armed
// draw, so interpolated frames find it already consumed. Track liveness here
// and force the armed path while a blink is active.
bool bdCompassBlinkHoldHook(PPCRegister &r11) {
  static bool blinkActive = false;
  if (r11.u32 != 0) {
    blinkActive = true;
    return false;
  }
  if (bd::engine::TickDue()) {
    blinkActive = false;
    return false;
  }
  return blinkActive;
}

// The prim pool is flip-recycled every rendered frame, so a quad pushed from
// the 30Hz logic side exists only on tick frames. Capture the args each tick
// and re-issue from an ungated per-frame hook in the same 2D submission
// window. A capture goes stale the moment a tick passes without vf02 re-issuing
// it, so replay stops with it.

namespace {
struct FrostPrimCapture {
  u64 tick = ~0ull;
  double x = 0.0, y = 0.0, w = 0.0, h = 0.0;
  u32 color = 0;
  u32 texObjEA = 0;
};
FrostPrimCapture g_frostPrim;
} // namespace

void bdFaceFrostCaptureHook(PPCRegister &f1, PPCRegister &f2, PPCRegister &f4,
                            PPCRegister &f5, PPCRegister &r8,
                            PPCRegister &r30) {
  g_frostPrim.tick = bd::engine::TickCount();
  g_frostPrim.x = f1.f64;
  g_frostPrim.y = f2.f64;
  g_frostPrim.w = f4.f64;
  g_frostPrim.h = f5.f64;
  g_frostPrim.color = r8.u32;
  g_frostPrim.texObjEA = r30.u32;
}

// Two text prims into the same flip-recycled pool, so the same
// capture-and-replay as the frost quad above.
//
// bdPushTextPrim takes five doubles and nine integers: r3-r10 then one slot the
// SDK marshaller places at r1+0x54, read back as the text style word. Only r8
// (string), r9 (color) and r10 carry meaning here.
//
// The replayed label sits at the tick's projected position, so it steps at 30Hz
// while the camera interpolates. Re-projecting would need the world position
// and the text width centering the guest applies after it.
REX_IMPORT(__imp__Visual__method_7E60, ItemDropPushText,
           void(f64, f64, f64, f64, f64, u32, u32, u32, u32, u32, u32, u32, u32,
                u32));

namespace {

constexpr u32 kItemDropTextChars = 96;
constexpr u32 kItemDropTextPrims = 2;

struct ItemDropTextPrim {
  f64 x = 0.0, y = 0.0, z = 0.0, w = 0.0, h = 0.0;
  u32 color = 0;
  u32 mode = 0;
};

struct ItemDropTextCapture {
  u64 tick = ~0ull;
  u32 count = 0;
  u32 textEA = 0;
  ItemDropTextPrim prims[kItemDropTextPrims];
};

ItemDropTextCapture g_itemDropText;

// The guest string lives in the vf13 stack frame, which is gone by replay time.
bool CopyGuestWideString(u32 srcVa, u32 dstVa) {
  auto *src = bd::mem::try_at<const be_u16>(srcVa);
  auto *dst = bd::mem::at<be_u16>(dstVa);
  if (!src || !dst)
    return false;
  for (u32 i = 0; i + 1 < kItemDropTextChars; ++i) {
    const u16 c = src[i];
    dst[i] = c;
    if (c == 0)
      return i > 0;
  }
  dst[kItemDropTextChars - 1] = 0;
  return true;
}

} // namespace

void bdItemDropTextCaptureHook(PPCRegister &f1, PPCRegister &f2,
                               PPCRegister &f3, PPCRegister &f4,
                               PPCRegister &f5, PPCRegister &r8,
                               PPCRegister &r9, PPCRegister &r10) {
  if (!bd::engine::InterpolationActive())
    return;
  auto &cap = g_itemDropText;
  const u64 tick = bd::engine::TickCount();
  if (cap.tick != tick) {
    cap.tick = tick;
    cap.count = 0;
  }
  if (cap.count >= kItemDropTextPrims)
    return;
  if (cap.textEA == 0) {
    cap.textEA = bd::gpu::HostHeap::Get().AllocGuest(
        static_cast<u32>(kItemDropTextChars * sizeof(be_u16)), 4);
    if (cap.textEA == 0)
      return;
  }
  if (cap.count == 0 && !CopyGuestWideString(r8.u32, cap.textEA)) {
    cap.tick = ~0ull;
    return;
  }
  auto &prim = cap.prims[cap.count++];
  prim.x = f1.f64;
  prim.y = f2.f64;
  prim.z = f3.f64;
  prim.w = f4.f64;
  prim.h = f5.f64;
  prim.color = r9.u32;
  prim.mode = r10.u32;
}

// Before bdPrimFlush, so the re-issued prims join this frame's 2D pass ahead
// of the slot flip. The frost quad's own replay site exists only while a
// dialogue portrait window does.
void bdItemDropTextReplayHook() {
  if (!bd::engine::InterpolationActive() || bd::engine::TickDue())
    return;
  if (g_itemDropText.tick != bd::engine::TickCount() ||
      !g_itemDropText.textEA || g_itemDropText.count == 0)
    return;
  for (u32 i = 0; i < g_itemDropText.count; ++i) {
    const auto &prim = g_itemDropText.prims[i];
    PrimSelectTexture(0, 0);
    ItemDropPushText(prim.x, prim.y, prim.z, prim.w, prim.h, 0, 0, 0, 0, 0,
                     g_itemDropText.textEA, prim.color, prim.mode, 0);
  }
}

REX_EXTERN(__imp__FreeDfsTask__vf03);
REX_HOOK_RAW(FreeDfsTask__vf03) {
  __imp__FreeDfsTask__vf03(ctx, base);
  if (!bd::engine::InterpolationActive() || bd::engine::TickDue())
    return;
  if (g_frostPrim.tick != bd::engine::TickCount() || !g_frostPrim.texObjEA)
    return;
  PrimSelectTexture(0, g_frostPrim.texObjEA);
  PrimDrawRect2D(g_frostPrim.x, g_frostPrim.y, 1.0, g_frostPrim.w,
                      g_frostPrim.h, 0, 0, 0, 0, 0, g_frostPrim.color);
}

// A changed light already in an object's active set is what forces the
// re-score that drops a light since disabled or moved out of range, and the
// changed list is empty on interpolated frames. Hold it across a tick and
// clear it here at tick start, before the guest repopulates it.
namespace {

constexpr u32 kLightEntriesEA = 0x82E18694;      // light manager + 8
constexpr u32 kLightChangedListEA = 0x82E1DFA8;  // entries + 0x5914
constexpr u32 kLightChangedCountEA = 0x82E1E458; // entries + 0x5DC4
constexpr u32 kLightChangedFlag = 0x40;          // entry flags bit 6
constexpr u32 kLightMaxEntries = 300;
constexpr u32 kLightEntryStride = 0x4C;

void SetChangedFlags(u32 count, bool set) {
  auto *list = bd::mem::at<be_u32>(kLightChangedListEA);
  if (!list)
    return;
  for (u32 i = 0; i < count; ++i) {
    const u32 entry = static_cast<u32>(list[i]);
    if (entry < kLightEntriesEA ||
        entry >= kLightEntriesEA + kLightMaxEntries * kLightEntryStride) {
      continue;
    }
    if (auto *flags = bd::mem::at<be_u32>(entry)) {
      const u32 v = *flags;
      *flags = set ? (v | kLightChangedFlag) : (v & ~kLightChangedFlag);
    }
  }
}

void ClearLightChangedList() {
  u32 count = bd::mem::load<u32>(kLightChangedCountEA);
  if (count > kLightMaxEntries)
    count = kLightMaxEntries;
  SetChangedFlags(count, false);
  bd::mem::store<u32>(kLightChangedCountEA, 0u);
}

} // namespace

REX_EXTERN(__imp__bdLightListUpdateSnapshot);
REX_HOOK_RAW(bdLightListUpdateSnapshot) {
  u32 held = bd::engine::InterpolationActive()
                 ? bd::mem::load<u32>(kLightChangedCountEA)
                 : 0;
  if (held > kLightMaxEntries)
    held = 0;

  __imp__bdLightListUpdateSnapshot(ctx, base);

  if (held == 0)
    return;
  SetChangedFlags(held, true);
  bd::mem::store<u32>(kLightChangedCountEA, held);
}

namespace bd::engine {

void OnGuestGameStep() {
  Advance();
  if (InterpolationActive() && TickDue()) {
    FlushEvtHidePending();
    ClearLightChangedList();
  }
}

} // namespace bd::engine

// Never write the live view matrix: the follow camera controller reads it in the
// concurrent logic phase and would feed back.
//
// Raw, on the inherited context: a typed REX_IMPORT re-roots the guest stack
// at ThreadState's r1 and overwrites the frames live underneath it.
REX_EXTERN(__imp__bdCameraRenderSetup);
REX_HOOK_RAW(bdCameraRenderSetup) {
  const u32 cam = ctx.r3.u32;
  if (!bd::engine::InterpolationActive()) {
    __imp__bdCameraRenderSetup(ctx, base);
    return;
  }

  ++g_camFrame;
  PruneCams();

  float liveView[16], liveEye[3];
  ReadFloats(bd::mem::at<be_f32>(cam + kCamViewOffset), liveView, 16);
  ReadFloats(bd::mem::at<be_f32>(cam + kCamEyeOffset), liveEye, 3);

  CamEntry &e = g_cams[cam];
  e.lastSeen = g_camFrame;

  const u64 tick = bd::engine::TickCount();
  if (tick != e.lastTick) {
    if(tick != e.lastTick + 1)e.valid=false;
    e.eyeCut = e.valid && IsJump(EyeDistSq(e.currEye, liveEye),
                                 EyeDistSq(e.prevEye, e.currEye));
    if (e.valid) {
      for (int i = 0; i < 16; ++i)
        e.prevView[i] = e.currView[i];
      for (int i = 0; i < 3; ++i)
        e.prevEye[i] = e.currEye[i];
    } else { // first observation: prev = curr (no lerp yet)
      for (int i = 0; i < 16; ++i)
        e.prevView[i] = liveView[i];
      for (int i = 0; i < 3; ++i)
        e.prevEye[i] = liveEye[i];
    }
    for (int i = 0; i < 16; ++i)
      e.currView[i] = liveView[i];
    for (int i = 0; i < 3; ++i)
      e.currEye[i] = liveEye[i];
    e.lastTick = tick;
    e.valid = true;
  }

  g_inCameraRender = true;
  ctx.r3.u32 = cam;
  __imp__bdCameraRenderSetup(ctx, base);
  g_inCameraRender = false;
}

// Redirects r4 to a scratch holding the interpolated view when it names a
// tracked camera. Raw rather than marshaled because the callee also reads stack
// params, which only the caller's own frame carries.
REX_EXTERN(__imp__bdBuildViewMatrix);
REX_HOOK_RAW(bdBuildViewMatrix) {
  if (g_inCameraRender) {
    const u32 viewVa = ctx.r4.u32;
    if (viewVa > kCamViewOffset) {
      auto it = g_cams.find(viewVa - kCamViewOffset);
      if (it != g_cams.end() && it->second.valid) {
        const CamEntry &e = it->second;
        float view[16];
        bool cut = e.eyeCut;
        if (!cut) {
          float rotDot = 0.0f;
          for (int i : {0, 1, 2, 4, 5, 6, 8, 9, 10})
            rotDot += e.prevView[i] * e.currView[i];
          cut = (rotDot / 3.0f) < kCutRotDot;
        }
        if (cut) {
          for (int i = 0; i < 16; ++i)
            view[i] = e.currView[i]; // hard cut: snap
        } else {
          LerpMatrix(e.prevView, e.currView, bd::engine::Alpha(), view);
        }
        if (g_viewScratch == 0) {
          g_viewScratch = bd::gpu::HostHeap::Get().AllocGuest(64, 16);
        }
        if (g_viewScratch != 0) {
          auto *dst = bd::mem::at<be_f32>(g_viewScratch);
          WriteFloats(dst, view, 16);
          ctx.r4.u32 = g_viewScratch;
        }
      }
    }
  }
  __imp__bdBuildViewMatrix(ctx, base);
}

// Poll input at 30Hz so edge-detect and auto-repeat stay in lockstep with the
// logic.
REX_EXTERN(__imp__bdInputSystemUpdate);
REX_HOOK_RAW(bdInputSystemUpdate) {
  if (!bd::engine::TickDue())
    return;
  // Ahead of the original, so the game's own screens see the cursor write
  // already applied when they poll input this tick. A second REX_HOOK_RAW on
  // the same symbol would collide at link time.
  bd::engine::SampleButtonEdges();
  bd::engine::MenuMouse::Get().BeginFrame();
  // After BeginFrame, which publishes whether a menu owns input this frame, so
  // a look starts and stops on the same tick the menu opens.
  bd::engine::UpdateMouseLook();
  bd::engine::MouseCursorTick();
  bd::engine::Glyphs::Get().Tick();
  bd::engine::D2AnimeTask::Tick();
  bd::engine::CampSettings::Get().Tick();
  // After BeginFrame too: the bind stands down while a menu owns input.
  bd::engine::AreaMapTick();
  __imp__bdInputSystemUpdate(ctx, base);
}

// PadVibrationCore::vf03 drains the accumulated amplitude with a store, not a
// max, so it has to run at the same 30Hz that fills it.
REX_EXTERN(__imp__PadVibrationCore__vf03);
REX_HOOK_RAW(PadVibrationCore__vf03) {
  if (!bd::engine::TickDue())
    return;
  __imp__PadVibrationCore__vf03(ctx, base);
}

// Capture skeletal poses once per logic tick, not from the renderer's rolling
// previous-frame palette. Four 120 Hz subframes share the same snapshot pair.
void bdObjectPaletteInterpHook(PPCRegister &r4, PPCRegister &r5, PPCRegister &r31) {
  g_drawPalette=r4.u32;
  if(!bd::engine::InterpolationActive()||!g_poseOwner)return;
  const u32 bones=r5.u32;
  if(!r4.u32||bones==0||bones>24)return;
  const BoneKey key{g_poseOwner,r31.u32};
  if(!g_boneHistory.contains(key)&&g_boneHistory.size()>=4096)return;
  auto *live=bd::mem::at<be_f32>(r4.u32);
  if(!live)return;
  auto &pose=g_boneHistory[key];
  if(!pose.Capture(bd::engine::TickCount(),bones*16,[live](std::size_t i){return float(live[i]);},g_poseSnap))return;
  if(const u32 result=WritePose(pose,bd::engine::Alpha(),g_paletteScratch))
    r4.u32=g_drawPalette=result;
}

void bdObjectWorldInterpHook(PPCRegister &r3, PPCRegister &r28) {
  g_drawWorld=r3.u32;g_poseOwner=0;g_poseSnap=true;
  if(!bd::engine::InterpolationActive()){ClearPoseHistory();return;}
  const u32 curr=r3.u32,prev=r28.u32;
  if(!curr||!prev)return;
  const u64 tick=bd::engine::TickCount();PrunePoseHistory(tick);
  const u64 owner=(u64(std::min(curr,prev))<<32)|std::max(curr,prev);
  if(!g_worldHistory.contains(owner)&&g_worldHistory.size()>=2048)return;
  auto *live=bd::mem::at<be_f32>(curr);
  if(!live)return;
  auto &pose=g_worldHistory[owner];
  float lastStepSq=0.0f;
  for(int i=12;i<15;++i){const float d=pose.current[i]-pose.previous[i];lastStepSq+=d*d;}
  const bool cut=pose.valid&&pose.tick!=tick&&WorldMatrixDiscontinuous(live,pose.current.data(),lastStepSq);
  if(!pose.Capture(tick,kWorldFloats,[live](std::size_t i){return float(live[i]);},cut))return;
  g_poseOwner=owner;g_poseSnap=pose.snapped;
  if(const u32 result=WritePose(pose,bd::engine::Alpha(),g_worldScratch))
    r3.u32=g_drawWorld=result;
}

// The shader also receives previous model/bone matrices for per-object
// motion vectors. Android clear-image mode uses the pose actually drawn in
// both slots, eliminating geometry trails without touching simulation history.
void bdObjectPreviousPaletteHook(PPCRegister &r4) {
#if defined(__ANDROID__)
  if (g_drawPalette) r4.u32 = g_drawPalette;
#endif
}
void bdObjectPreviousWorldHook(PPCRegister &r4) {
#if defined(__ANDROID__)
  if (g_drawWorld) r4.u32 = g_drawWorld;
#endif
}

// Guest timers, the self-paced CRI movie threads included, need a stable
// real-time timebase rather than the scaled guest clock.
u32 rex_QueryPerformanceCounter_hook(u32 lpPerformanceCount) {
  if (lpPerformanceCount) {
    auto *out = bd::mem::at<be_i64>(lpPerformanceCount);
    if (out)
      *out = std::chrono::steady_clock::now().time_since_epoch().count();
  }
  return 1;
}
REX_HOOK(rex_QueryPerformanceCounter, rex_QueryPerformanceCounter_hook);

u32 rex_QueryPerformanceFrequency_hook(u32 lpFrequency) {
  if (lpFrequency) {
    constexpr i64 kFreq = std::chrono::steady_clock::period::den /
                          std::chrono::steady_clock::period::num;
    auto *out = bd::mem::at<be_i64>(lpFrequency);
    if (out)
      *out = kFreq;
  }
  return 1;
}
REX_HOOK(rex_QueryPerformanceFrequency, rex_QueryPerformanceFrequency_hook);

// The original full-screen motion blur uses 30 Hz camera displacement.
// Applying it to interpolated views smears the extra subframes. Skip this
// optional post-effect while interpolation is active: crisper motion and
// one less full-screen pass. Android also disables it at 30 FPS.
REX_EXTERN(__imp__bdCameraRenderMotionBlur);
REX_HOOK_RAW(bdCameraRenderMotionBlur) {
#if defined(__ANDROID__)
  // The Android port uses a clear image at every target, including temporary
  // 30 FPS thermal caps. Do not reintroduce camera smearing on a cap change.
  return;
#else
  if (bd::engine::InterpolationActive())
    return;
  __imp__bdCameraRenderMotionBlur(ctx, base);
#endif
}
