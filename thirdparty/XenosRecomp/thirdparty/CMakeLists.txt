if (NOT TARGET fmt::fmt)
    add_subdirectory("${XENOS_RECOMP_THIRDPARTY_ROOT}/fmt")
endif()

if (NOT TARGET xxHash::xxhash)
    add_subdirectory("${XENOS_RECOMP_THIRDPARTY_ROOT}/xxHash/cmake_unofficial")
endif()

if (NOT TARGET libzstd)
    add_subdirectory("${XENOS_RECOMP_THIRDPARTY_ROOT}/zstd/build/cmake")
endif()

# dxc-bin sao binarios pre-compilados do DirectX Shader Compiler, usados so
# pelo backend D3D12 (Windows). Sem essa guarda, o CMake tenta puxar isso
# incondicionalmente em qualquer plataforma -- incluindo Android, onde nao
# faz sentido nenhum e o pacote nem tem CMakeLists.txt no lugar esperado.
if (WIN32 AND NOT TARGET Microsoft::DirectXShaderCompiler)
    add_subdirectory("${XENOS_RECOMP_THIRDPARTY_ROOT}/dxc-bin")
endif()
