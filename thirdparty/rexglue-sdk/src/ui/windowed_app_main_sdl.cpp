/**
 * @file        ui/windowed_app_main_sdl.cpp
 * @brief       Entry point for windowed applications (SDL3 windowing)
 *
 * @copyright   Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *              All rights reserved.
 *
 * @license     BSD 3-Clause License
 *              See LICENSE file in the project root for full license text.
 */

#include <algorithm>
#include <cstdlib>
#include <filesystem>
#include <map>
#include <memory>
#include <string>
#include <vector>

#include <rex/platform.h>

// Must be included in the same file as main() so it can macro-rename it to
// SDL_main -- on Android there's no real "main" to run, so SDL's own glue
// (compiled into SDL3-static, part of this .so's link) picks it up and calls
// it from the app thread SDLActivity's nativeInit() starts. Scoped to
// Android only: Windows already gets a hand-written wWinMain below, and
// pulling in SDL's entry-point magic there too is untested territory this
// project doesn't need.
#if REX_PLATFORM_ANDROID
#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>
#endif

#include <rex/cvar.h>
#include <rex/logging.h>
#include <rex/platform.h>
#include <rex/ui/windowed_app.h>
#include <rex/ui/windowed_app_context_sdl.h>

#if REX_PLATFORM_WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <objbase.h>
#include <shellapi.h>
#endif

#if REX_PLATFORM_ANDROID
#include <csignal>
#include <exception>
#endif

namespace {

#if REX_PLATFORM_ANDROID
// Without this, a crash on Android is just a black screen forever (see
// ANDROID_PORT_NOTES.md) -- no dialog, no visible signal something died,
// and nothing in the log either, since the process is gone before any
// buffered log line reaches disk. This exists purely to get one line out
// before that happens.
void LogFatalSignalAndReraise(int sig) {
  // Logging from a signal handler isn't async-signal-safe (spdlog
  // allocates, locks) -- but a slim chance of a hang beats the certainty
  // of zero information about what just happened.
  REXLOG_CRITICAL("Fatal signal {} received, terminating", sig);
  rex::FlushLogging();
  std::signal(sig, SIG_DFL);
  std::raise(sig);  // Let Android's own crash handler still produce a tombstone.
}

void InstallCrashLogging() {
  for (int sig : {SIGSEGV, SIGABRT, SIGFPE, SIGILL, SIGBUS}) {
    std::signal(sig, LogFatalSignalAndReraise);
  }
  std::set_terminate([] {
    if (auto ex = std::current_exception()) {
      try {
        std::rethrow_exception(ex);
      } catch (const std::exception& e) {
        REXLOG_CRITICAL("Uncaught exception reached std::terminate: {}", e.what());
      } catch (...) {
        REXLOG_CRITICAL("Uncaught non-std::exception reached std::terminate");
      }
    } else {
      REXLOG_CRITICAL("std::terminate called with no active exception");
    }
    rex::FlushLogging();
    std::abort();
  });
}
#endif

int RunWindowedApp(int argc, char** argv) {
  auto remaining = rex::cvar::Init(argc, argv);
  rex::cvar::ApplyEnvironment();
  rex::InitLoggingEarly();
#if REX_PLATFORM_ANDROID
  InstallCrashLogging();
#endif

  int result;
  {
    rex::ui::SDLWindowedAppContext app_context;
    if (!app_context.Initialize()) {
      return EXIT_FAILURE;
    }

#if REX_PLATFORM_ANDROID
    // Without this, SetupEnvironment() (called from ReXApp::OnInitialize(),
    // which runs after this point) falls back to filesystem::GetUserFolder()
    // when user_data_root/cache_root aren't set. That function has no
    // Android branch: no XDG_DATA_HOME, no HOME env var on Android, so it
    // falls through to a getpwuid_r() lookup whose pw_dir Android's Bionic
    // libc synthesizes as bare "/data" for app UIDs -- not writable by an
    // unprivileged app. The write then fails, and since the assert()
    // guarding a null pw here compiles out in a release build, this was a
    // real crash risk, not just a wrong path. Confirmed against
    // WINDROID-EMU's Dante's Inferno Android port, which hits and documents
    // the exact same failure in the SDK it also builds on.
    if (const char *storage = SDL_GetAndroidExternalStoragePath()) {
      std::filesystem::path base(storage);
      auto user_data = base / "user_data";
      auto cache_data = base / "cache";
      std::error_code ec;
      std::filesystem::create_directories(user_data, ec);
      std::filesystem::create_directories(cache_data, ec);
      rex::cvar::SetFlagByName("user_data_root", user_data.string());
      rex::cvar::SetFlagByName("cache_root", cache_data.string());
    }
#endif

#if REX_PLATFORM_WIN32
    // Apartment-threaded COM for shell dialogs.
    if (FAILED(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED))) {
      return EXIT_FAILURE;
    }
#endif

#if XE_UI_WINDOWED_APPS_IN_LIBRARY
    // TODO(android): this still runs as a plain executable started however
    // the current build/test flow launches it -- there's no Activity, so no
    // window surface exists yet. Getting an app on screen for real needs
    // reblue built as a shared library with a JNI_OnLoad entry point,
    // loaded by an SDLActivity-based APK shell (see ANDROID_PORT_NOTES.md).
    // This only gets the same code compiling and linking end to end.
    rex::ui::WindowedApp::Creator creator = rex::ui::WindowedApp::GetSoleCreator();
    if (!creator) {
      return EXIT_FAILURE;
    }
    std::unique_ptr<rex::ui::WindowedApp> app = creator(app_context);
#else
    std::unique_ptr<rex::ui::WindowedApp> app = rex::ui::GetWindowedAppCreator()(app_context);
#endif

    // Match remaining positional args to the app's expected options.
    const auto& option_names = app->GetPositionalOptions();
    std::map<std::string, std::string> parsed;
    size_t count = std::min(remaining.size(), option_names.size());
    for (size_t i = 0; i < count; ++i) {
      parsed[option_names[i]] = remaining[i];
    }
    app->SetParsedArguments(std::move(parsed));

    result = app->OnInitialize() ? app_context.RunMainMessageLoop() : EXIT_FAILURE;

    app->InvokeOnDestroy();
  }

#if REX_PLATFORM_WIN32
  CoUninitialize();
#endif

  return result;
}

#if REX_PLATFORM_WIN32
// Convert wide argv from CommandLineToArgvW to UTF-8 for cvar::Init.
std::vector<std::string> WideArgsToUtf8(int argc, wchar_t** wargv) {
  std::vector<std::string> args;
  args.reserve(static_cast<size_t>(argc));
  for (int i = 0; i < argc; ++i) {
    std::wstring wide(wargv[i]);
    if (wide.empty()) {
      args.emplace_back();
      continue;
    }
    int size = WideCharToMultiByte(CP_UTF8, 0, wide.data(), static_cast<int>(wide.size()), nullptr,
                                   0, nullptr, nullptr);
    std::string utf8(static_cast<size_t>(size), '\0');
    WideCharToMultiByte(CP_UTF8, 0, wide.data(), static_cast<int>(wide.size()), utf8.data(), size,
                        nullptr, nullptr);
    args.push_back(std::move(utf8));
  }
  return args;
}
#endif

}  // namespace

#if REX_PLATFORM_WIN32

int WINAPI wWinMain(HINSTANCE hinstance, HINSTANCE hinstance_prev, LPWSTR command_line,
                    int show_cmd) {
  (void)hinstance;
  (void)hinstance_prev;
  (void)command_line;
  (void)show_cmd;

  int wargc = 0;
  wchar_t** wargv = CommandLineToArgvW(GetCommandLineW(), &wargc);
  auto utf8_args = WideArgsToUtf8(wargc, wargv);
  LocalFree(wargv);

  std::vector<char*> argv_ptrs;
  argv_ptrs.reserve(utf8_args.size());
  for (auto& s : utf8_args) {
    argv_ptrs.push_back(s.data());
  }
  return RunWindowedApp(static_cast<int>(argv_ptrs.size()), argv_ptrs.data());
}

#else

int main(int argc, char* argv[]) {
  return RunWindowedApp(argc, argv);
}

#endif
