if(REBLUE_D3D12)
    set(PLUME_D3D12_AGILITY_SDK_ENABLED ON CACHE BOOL "" FORCE)
endif()
# Linux picks X11 or Wayland at runtime, so plume builds its surface through the
# SDL3 window the SDK already owns. rexglue.cmake has imported SDL3 by now, so
# plume finds that target rather than a second copy on the system.
if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    set(PLUME_SDL_VULKAN_ENABLED ON CACHE BOOL "" FORCE)
endif()
add_subdirectory(plume EXCLUDE_FROM_ALL)

if(NOT REBLUE_STUB_SHADER_CACHE)
    if(CMAKE_CROSSCOMPILING)
        # XenosRecomp runs DURING the build -- it turns the game's Xenos GPU
        # shader microcode into HLSL and, via DXC (Microsoft::DirectXShaderCompiler,
        # itself found as a pre-built HOST tool below in shaders.cmake/REBLUE_DXC),
        # into the shader_cache.cpp shipped inside the app. It's a build-time code
        # GENERATOR, not part of the shipped binary, so it must run on THIS machine
        # (the one doing the build) regardless of what we're cross-compiling FOR.
        #
        # add_subdirectory(XenosRecomp) below builds it with whatever toolchain is
        # active for the CURRENT configure -- fine normally, since desktop presets
        # aren't cross-compiling. But an Android configure sets CMAKE_TOOLCHAIN_FILE
        # to the NDK toolchain, so that add_subdirectory() would silently produce an
        # ARM64/Bionic executable this host cannot run (not even via qemu-user +
        # binfmt_misc the way the linux-arm64 presets get away with: those glibc
        # aarch64 binaries can run transparently, but Android's are linked against
        # Bionic and expect /system/bin/linker64, so the same trick doesn't apply
        # here) -- exactly the "Failed to create..." style build failure
        # REBLUE_STUB_SHADER_CACHE=ON used to just paper over by skipping shaders
        # entirely.
        #
        # The fix: never let add_subdirectory() cross-compile XenosRecomp. Point at
        # an already-built HOST-native XenosRecomp instead -- the exact same binary
        # a normal (non-Android) desktop preset of this same source tree already
        # produces at out/build/<desktop-preset>/thirdparty/XenosRecomp/XenosRecomp/XenosRecomp.
        # This mirrors REBLUE_DXC/find_program(dxc) a few lines below in
        # shaders.cmake: a pre-built host tool, never compiled inline by whatever
        # configure happens to be cross-compiling right now.
        if(NOT REBLUE_XENOS_RECOMP_HOST_EXE)
            find_program(REBLUE_XENOS_RECOMP_HOST_EXE
                NAMES XenosRecomp XenosRecomp.exe
                HINTS
                    "${CMAKE_SOURCE_DIR}/out/build/linux-amd64-release/thirdparty/XenosRecomp/XenosRecomp"
                    "${CMAKE_SOURCE_DIR}/out/build/linux-amd64-relwithdebinfo/thirdparty/XenosRecomp/XenosRecomp"
                    "${CMAKE_SOURCE_DIR}/out/build/linux-amd64-debug/thirdparty/XenosRecomp/XenosRecomp"
                    "${CMAKE_SOURCE_DIR}/out/build/win-amd64-release/thirdparty/XenosRecomp/XenosRecomp"
                    "${CMAKE_SOURCE_DIR}/out/build/win-amd64-relwithdebinfo/thirdparty/XenosRecomp/XenosRecomp"
                    "${CMAKE_SOURCE_DIR}/out/build/win-amd64-debug/thirdparty/XenosRecomp/XenosRecomp"
                    "${CMAKE_SOURCE_DIR}/out/build/mac-arm64-release/thirdparty/XenosRecomp/XenosRecomp"
                    "${CMAKE_SOURCE_DIR}/out/build/mac-amd64-release/thirdparty/XenosRecomp/XenosRecomp"
                DOC "Path to a HOST-native XenosRecomp, built by a normal (non-Android) desktop configure+build of this same source tree")
        endif()

        if(NOT REBLUE_XENOS_RECOMP_HOST_EXE)
            message(FATAL_ERROR
                "Building for Android with real shaders (REBLUE_STUB_SHADER_CACHE=OFF, "
                "the default now) needs a HOST-native XenosRecomp -- an ARM64 one built "
                "by this same Android configure can't run on this machine.\n"
                "Build it once with any normal desktop preset first, e.g.:\n"
                "    cmake --preset linux-amd64-release\n"
                "    cmake --build --preset linux-amd64-release --target XenosRecomp\n"
                "then re-run this Android configure with:\n"
                "    -DREBLUE_XENOS_RECOMP_HOST_EXE=<path to the XenosRecomp executable that just built>\n"
                "(auto-detected under out/build/<preset>/thirdparty/XenosRecomp/XenosRecomp/ "
                "for the usual preset names, so this is usually only needed once.)\n"
                "If you'd rather skip real shaders for now, set REBLUE_STUB_SHADER_CACHE=ON.")
        endif()

        message(STATUS "reblue: using HOST-native XenosRecomp at ${REBLUE_XENOS_RECOMP_HOST_EXE}")
        add_executable(XenosRecomp IMPORTED GLOBAL)
        set_target_properties(XenosRecomp PROPERTIES IMPORTED_LOCATION "${REBLUE_XENOS_RECOMP_HOST_EXE}")
    else()
        add_subdirectory(XenosRecomp EXCLUDE_FROM_ALL)
        target_compile_definitions(XenosRecomp PRIVATE REBLUE_RECOMP)
        target_precompile_headers(XenosRecomp PRIVATE <fmt/format.h>)
    endif()
endif()

if(NOT TARGET xxHash::xxhash)
    set(XXHASH_BUILD_XXHSUM OFF CACHE BOOL "" FORCE)
    set(build_shared_prev ${BUILD_SHARED_LIBS})
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    add_subdirectory(XenosRecomp/thirdparty/xxHash/cmake_unofficial EXCLUDE_FROM_ALL)
    set(BUILD_SHARED_LIBS ${build_shared_prev} CACHE BOOL "" FORCE)
endif()

add_library(reblue_thirdparty OBJECT
    implot/implot.cpp
    implot/implot_items.cpp
    miniz/miniz.cpp
    stb/stb_image.cpp
    zstd/zstddeclib.c)

if(REBLUE_VULKAN_TARGETS)
    target_sources(reblue_thirdparty PRIVATE
        XenosRecomp/thirdparty/smol-v/source/smolv.cpp)
endif()

target_include_directories(reblue_thirdparty PUBLIC
    implot
    miniz
    picosha2
    stb
    zstd
    XenosRecomp/thirdparty/smol-v/source)
target_compile_options(reblue_thirdparty PRIVATE -w)
# Use the ImGui implementation owned by rexruntime; only inherit headers.
target_include_directories(reblue_thirdparty PRIVATE $<TARGET_PROPERTY:imgui,INTERFACE_INCLUDE_DIRECTORIES>)
target_link_libraries(reblue_thirdparty PRIVATE rex::runtime)

# GImGui is data in rexruntime.dll with no import thunk. Marking the whole API
# dllimport instead breaks ImRect, whose inline members are never exported.
set_source_files_properties(implot/implot.cpp implot/implot_items.cpp
    PROPERTIES COMPILE_DEFINITIONS "GImGui=ImGui::GetCurrentContext()")
