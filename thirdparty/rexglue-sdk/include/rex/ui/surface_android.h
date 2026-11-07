#pragma once
/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2021 Ben Vanik. All rights reserved.                             *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 *
 * @modified    2026 - Adapted for ReXGlue runtime (Android)
 */

#include <android/native_window.h>

#include <rex/ui/surface.h>

namespace rex {
namespace ui {

// Wraps the ANativeWindow* handed out by SDL3 for an Android window
// (SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER). SDL/the Android view system owns
// the window's lifetime -- it can be destroyed and replaced (e.g. when the
// app is backgrounded/foregrounded), so this class borrows the pointer
// rather than acquiring/releasing a reference on it.
class AndroidNativeWindowSurface final : public Surface {
 public:
  explicit AndroidNativeWindowSurface(ANativeWindow* window) : window_(window) {}
  TypeIndex GetType() const override { return kTypeIndex_AndroidNativeWindow; }
  ANativeWindow* window() const { return window_; }

 protected:
  bool GetSizeImpl(uint32_t& width_out, uint32_t& height_out) const override;

 private:
  ANativeWindow* window_;
};

}  // namespace ui
}  // namespace rex
