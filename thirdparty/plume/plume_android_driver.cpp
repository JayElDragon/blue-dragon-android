// SPDX-License-Identifier: BSD-3-Clause
// Android-only, app-local Vulkan selection. Driver lifetime matches the process.
#include "plume_vulkan.h"
#include <adrenotools/driver.h>
#include <android/log.h>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <string>
#include <sys/stat.h>

namespace plume {
namespace {
// libadrenotools builds the driver path as customDriverDir + customDriverName
// (plain string concatenation, see driver.cpp/hook_impl.cpp), so the directory
// MUST end in '/'. DriverManager.java stored File.getAbsolutePath(), which never
// has one, so the stat() inside adrenotools_open_libvulkan always failed and
// Turnip could never load. Normalise here so any stored value works.
std::string WithTrailingSlash(const char *path) {
    std::string result(path);
    if (!result.empty() && result.back() != '/') result += '/';
    return result;
}
}

bool InitializeAndroidVulkanDriver() {
    const char* directory=std::getenv("BLUEDROID_DRIVER_DIR");
    if(!directory || !*directory) return volkInitialize()==VK_SUCCESS;
    const char* library=std::getenv("BLUEDROID_DRIVER_LIBRARY");
    const char* hooks=std::getenv("BLUEDROID_DRIVER_HOOK_DIR");
    const char* temporary=std::getenv("BLUEDROID_DRIVER_TEMP_DIR");
    if(!library||!*library||!hooks||!*hooks||std::strchr(library,'/')||std::strchr(library,'\\')){
        __android_log_print(ANDROID_LOG_ERROR,"BlueDroidDriver","Invalid custom driver configuration");return false;
    }
    const std::string driverDir=WithTrailingSlash(directory);
    const std::string tempDir=(temporary&&*temporary)?WithTrailingSlash(temporary):std::string();
    struct stat info{};
    if(stat((driverDir+library).c_str(),&info)!=0){
        __android_log_print(ANDROID_LOG_ERROR,"BlueDroidDriver","Custom driver file missing: %s%s",driverDir.c_str(),library);return false;
    }
    // The hook libraries (libmain_hook.so, libhook_impl.so, ...) must be in the
    // APK's extracted native library directory, or adrenotools cannot redirect
    // libvulkan.so to the custom driver.
    if(stat((WithTrailingSlash(hooks)+"libmain_hook.so").c_str(),&info)!=0||stat((WithTrailingSlash(hooks)+"libhook_impl.so").c_str(),&info)!=0){
        __android_log_print(ANDROID_LOG_ERROR,"BlueDroidDriver","adrenotools hook libraries missing from %s (package libmain_hook.so/libhook_impl.so/libfile_redirect_hook.so/libgsl_alloc_hook.so)",hooks);return false;
    }
    // Keep this handle alive: Vulkan instances, devices and function pointers use it.
    static void* handle=nullptr;
    if(!handle)handle=adrenotools_open_libvulkan(RTLD_NOW|RTLD_LOCAL,ADRENOTOOLS_DRIVER_CUSTOM,
        tempDir.empty()?nullptr:tempDir.c_str(),hooks,driverDir.c_str(),library,nullptr,nullptr);
    if(!handle){__android_log_print(ANDROID_LOG_ERROR,"BlueDroidDriver","Custom Vulkan driver could not load (%s%s). Reopen the launcher to recover with System.",driverDir.c_str(),library);return false;}
    auto getProc=reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(handle,"vkGetInstanceProcAddr"));
    if(!getProc){__android_log_print(ANDROID_LOG_ERROR,"BlueDroidDriver","Custom driver has no vkGetInstanceProcAddr");return false;}
    volkInitializeCustom(getProc);
    if(!vkCreateInstance)return false;
    __android_log_print(ANDROID_LOG_INFO,"BlueDroidDriver","Selected app-local Vulkan driver: %s%s",driverDir.c_str(),library);
    return true;
}
}
