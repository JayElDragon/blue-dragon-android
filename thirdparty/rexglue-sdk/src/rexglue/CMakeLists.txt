# ReXGlue

# Codegen has to run on the machine doing the build. When cross-compiling
# (e.g. building for Android on a Windows/x86_64 host), building rexglue
# normally here would produce a binary for the *target* platform (ARM64
# Android) that this machine can't execute -- so anything that references
# rex::rexglue / $<TARGET_FILE:rex::rexglue> (like the codegen custom command
# in generated/rexglue.cmake, which rexglue itself regenerates and we can't
# safely hand-patch) would try to run a binary the host can't run.
#
# REXGLUE_HOST_REXGLUE_EXECUTABLE points at a host-native rexglue (built by a
# non-cross-compiling preset, e.g. win-amd64-release) to use instead. Doing
# the substitution here -- by making the rex::rexglue target itself resolve
# to that binary -- means every consumer of $<TARGET_FILE:rex::rexglue>
# anywhere just works, with nothing else needing to know this happened.
set(REXGLUE_HOST_REXGLUE_EXECUTABLE "" CACHE FILEPATH
    "Path to a host-native rexglue executable to use instead of building \
one for the target platform. Required when CMAKE_CROSSCOMPILING is set and \
the target toolchain's binaries can't run on this machine (e.g. building \
for Android) -- build rexglue once with a native preset (e.g. \
'cmake --build --preset win-amd64-release --target rexglue') and point \
this at the resulting executable.")

if(CMAKE_CROSSCOMPILING AND REXGLUE_HOST_REXGLUE_EXECUTABLE)
    add_executable(rexglue IMPORTED GLOBAL)
    set_target_properties(rexglue PROPERTIES
        IMPORTED_LOCATION "${REXGLUE_HOST_REXGLUE_EXECUTABLE}")
    add_executable(rex::rexglue ALIAS rexglue)
    return()
elseif(CMAKE_CROSSCOMPILING)
    message(FATAL_ERROR
        "Cross-compiling (CMAKE_CROSSCOMPILING is set) but no host-native "
        "rexglue was given. Codegen has to run on this machine, and "
        "building rexglue here would target the cross-compiled platform "
        "instead.\n"
        "Build rexglue once with a native preset (e.g. "
        "'cmake --build --preset win-amd64-release --target rexglue'), then "
        "reconfigure this preset with -DREXGLUE_HOST_REXGLUE_EXECUTABLE="
        "<path to that rexglue.exe>.")
endif()

add_executable(rexglue
    main.cpp
    ui/ui.cpp
    ui/progress.cpp
    commands/codegen_command.cpp
    commands/init_command.cpp
    commands/test_recompiler.cpp
    commands/project_scan.cpp
)

rex_config_postfix(rexglue)

target_include_directories(rexglue
    PRIVATE
        ${REXGLUE_ROOT}/src
        ${REXGLUE_ROOT}/thirdparty/disasm
        ${REXGLUE_ROOT}/thirdparty/cli11/include
)

target_link_libraries(rexglue
    PRIVATE
        rexcodegen
)

rex_target_pch(rexglue <CLI/CLI.hpp>)

# Delay-load FidelityFX DLLs so rexglue can run in tool mode without them.
if(WIN32)
    if(TARGET amd_fidelityfx_vk)
        target_link_options(rexglue PRIVATE
            "LINKER:/DELAYLOAD:$<TARGET_FILE_NAME:amd_fidelityfx_vk>")
    endif()
    if(TARGET amd_fidelityfx_dx12)
        target_link_options(rexglue PRIVATE
            "LINKER:/DELAYLOAD:$<TARGET_FILE_NAME:amd_fidelityfx_dx12>")
    endif()
    if(TARGET amd_fidelityfx_vk OR TARGET amd_fidelityfx_dx12)
        target_link_libraries(rexglue PRIVATE delayimp)
    endif()
endif()

add_executable(rex::rexglue ALIAS rexglue)
