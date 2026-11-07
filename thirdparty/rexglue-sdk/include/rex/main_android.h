/**
 * @file        rex/main_android.h
 * @brief       Minimal Android host glue used by the POSIX backends.
 *
 * The upstream Xenia tree ships a much larger xenia/base/main_android.h
 * (JNI env/activity plumbing for a full native-activity host). rexglue-sdk's
 * POSIX backends (threading_posix.cpp, memory_posix.cpp) only need the
 * device API level to decide whether libc/libandroid symbols introduced in
 * API 26 (pthread_getname_np, ASharedMemory_create) can be dlsym'd, so this
 * header only provides that -- not a full port of Xenia's Android glue.
 *
 * @copyright   Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 * @license     BSD 3-Clause License
 */

#pragma once

namespace rex {

// Returns the device's API level (android_get_device_api_level()), i.e. the
// same value as android.os.Build.VERSION.SDK_INT. Safe to call at any point
// after process start; does not require a JNI environment or activity
// context.
int GetAndroidApiLevel();

}  // namespace rex
