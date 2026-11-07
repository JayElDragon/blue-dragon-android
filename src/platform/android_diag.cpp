/**
 * @file    platform/android_diag.cpp
 * @brief   See android_diag.h.
 */
#include "platform/android_diag.h"

#if REX_PLATFORM_ANDROID

#include <android/api-level.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/system_properties.h>
#include <sys/utsname.h>
#include <unistd.h>

#include <atomic>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <string>

#include "core/logging.h"

namespace bd::platform {
namespace {

std::string Prop(const char *key) {
  char value[PROP_VALUE_MAX] = {0};
  __system_property_get(key, value);
  return value[0] ? std::string(value) : std::string("?");
}

std::string Limit(int resource) {
  rlimit rl{};
  if (getrlimit(resource, &rl) != 0)
    return "?";
  auto fmt_one = [](rlim_t v) {
    return v == RLIM_INFINITY ? std::string("unlimited") : std::to_string(v);
  };
  return fmt_one(rl.rlim_cur) + " / " + fmt_one(rl.rlim_max);
}

void LogMeminfo() {
  std::ifstream in("/proc/meminfo");
  std::string line;
  while (std::getline(in, line)) {
    if (line.rfind("MemTotal", 0) == 0 || line.rfind("MemAvailable", 0) == 0 ||
        line.rfind("SwapTotal", 0) == 0 || line.rfind("SwapFree", 0) == 0 ||
        line.rfind("CommitLimit", 0) == 0 || line.rfind("Committed_AS", 0) == 0)
      BD_INFO("[env] meminfo: {}", line);
  }
}

// Highest power-of-two hint address the kernel will actually hand back, i.e.
// how many virtual-address bits this process really has.
void ProbeAddressBits() {
  int highest = 0;
  for (int n = 30; n <= 47; ++n) {
    void *hint = reinterpret_cast<void *>(1ull << n);
    void *p = mmap(hint, 4096, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
    if (p != MAP_FAILED) {
      if (p == hint)
        highest = n;
      munmap(p, 4096);
    }
  }
  BD_INFO("[env] address space: hint 1<<{} is the highest that mapped exactly "
          "(the SDK tries bases 1<<32 upward for its guest arena)",
          highest);
}

// Replays what Memory::Initialize() needs: a ~4.5 GiB shared-memory object
// that can then be mapped. Logs exactly which step fails and with what errno.
void ProbeGuestArena() {
  const size_t size = static_cast<size_t>(0x120000000ull) + 4096;
  void *lib = dlopen("libandroid.so", RTLD_NOW);
  using CreateFn = int (*)(const char *, size_t);
  CreateFn create =
      lib ? reinterpret_cast<CreateFn>(dlsym(lib, "ASharedMemory_create")) : nullptr;
  BD_INFO("[env] libandroid.so={} ASharedMemory_create={}", lib ? "loaded" : "NOT loaded",
          create ? "found" : "MISSING");

  if (create) {
    errno = 0;
    int fd = create("bd_probe", size);
    int e = errno;
    BD_INFO("[env] ASharedMemory_create({} bytes) -> fd={} errno={} ({})", size, fd, e,
            fd < 0 ? std::strerror(e) : "ok");
    if (fd >= 0) {
      errno = 0;
      void *p = mmap(nullptr, size, PROT_NONE, MAP_SHARED, fd, 0);
      e = errno;
      BD_INFO("[env] mmap(shared arena, PROT_NONE) -> {} errno={} ({})",
              p == MAP_FAILED ? "FAILED" : "ok", e, p == MAP_FAILED ? std::strerror(e) : "ok");
      if (p != MAP_FAILED)
        munmap(p, size);
      close(fd);
    }
  }

  errno = 0;
  int ashmem = open("/dev/ashmem", O_RDWR);
  int e = errno;
  BD_INFO("[env] open(/dev/ashmem) -> {} errno={} ({}) (only the pre-API-26 fallback uses this)",
          ashmem, e, ashmem < 0 ? std::strerror(e) : "ok");
  if (ashmem >= 0)
    close(ashmem);
  if (lib)
    dlclose(lib);
}

std::atomic<bool> g_game_running{false};

} // namespace

void SetGameRunning(bool running) {
  g_game_running.store(running, std::memory_order_relaxed);
}

bool IsGameRunning() {
  return g_game_running.load(std::memory_order_relaxed);
}

void LogAndroidEnvironment() {
  try {
    BD_INFO("[env] device: {} {} ({}) soc={} hardware={}", Prop("ro.product.manufacturer"),
            Prop("ro.product.model"), Prop("ro.product.device"), Prop("ro.soc.model"),
            Prop("ro.hardware"));
    BD_INFO("[env] android {} (api {}, device api {}) abi={} build={}",
            Prop("ro.build.version.release"), Prop("ro.build.version.sdk"),
            android_get_device_api_level(), Prop("ro.product.cpu.abi"),
            Prop("ro.build.display.id"));
    utsname u{};
    if (uname(&u) == 0)
      BD_INFO("[env] kernel: {} {} {}", u.sysname, u.release, u.machine);
    BD_INFO("[env] page size: {} bytes (16 KiB = 16384)", getpagesize());
    BD_INFO("[env] rlimit AS: {}  DATA: {}  NOFILE: {}  FSIZE: {}", Limit(RLIMIT_AS),
            Limit(RLIMIT_DATA), Limit(RLIMIT_NOFILE), Limit(RLIMIT_FSIZE));
    LogMeminfo();
    ProbeAddressBits();
    ProbeGuestArena();
  } catch (...) {
    BD_ERROR("[env] LogAndroidEnvironment threw an exception");
  }
}

} // namespace bd::platform

#endif // REX_PLATFORM_ANDROID
