/**
 * @file    platform/android_diag.h
 * @brief   One-shot environment + guest-memory probe for the Android port.
 *          Everything is written through the normal logger, so it lands in
 *          Logcat AND in Documents/reblue_droid_<date>.txt.
 */
#pragma once
#include <rex/platform.h>

#if REX_PLATFORM_ANDROID
namespace bd::platform {

// Device/OS/RAM/rlimits/address-space facts plus a dry run of the exact
// allocation Runtime::Setup needs (a ~4.5 GiB shared-memory arena).
// Call once, right after the version banner. Never throws.
void LogAndroidEnvironment();

// Coarse "phase" flag read by the Java side (MainActivity.nativeIsGameRunning):
// false while the installer/setup UI is on screen, true once the guest runtime
// is launching. The on-screen gamepad only shows while this is true, so it no
// longer sits on top of the installer buttons.
void SetGameRunning(bool running);
bool IsGameRunning();

} // namespace bd::platform
#endif
