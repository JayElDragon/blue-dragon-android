/**
 * @file        core/main_android.cpp
 * @brief       Minimal Android host glue used by the POSIX backends.
 *
 * @copyright   Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 * @license     BSD 3-Clause License
 */

#include <rex/main_android.h>

#include <android/api-level.h>

namespace rex {

int GetAndroidApiLevel() { return android_get_device_api_level(); }

}  // namespace rex
