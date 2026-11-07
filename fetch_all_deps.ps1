# Roda uma vez, da RAIZ do projeto reblue-main (onde fica o CMakeLists.txt
# principal), antes do primeiro "cmake --preset android-...".
#
# O mesmo problema de sempre, so que dessa vez eu ja mapeei TODOS os
# submodulos git vazios da arvore inteira -- inclusive os que ficam
# ANINHADOS dentro de outros submodulos (XenosRecomp tem os proprios, o
# plume tem os proprios) -- entao voce nao precisa descobrir um de cada
# vez a cada erro de CMake diferente.
#
# Uso:
#   powershell -ExecutionPolicy Bypass -File fetch_all_deps.ps1

$ErrorActionPreference = "Stop"

# Clona a branch padrao (mais recente) -- usado quando a estrutura de
# pastas do projeto nao muda entre versoes.
function Clone-If-Empty($dir, $url) {
    if ((Test-Path $dir) -and (Get-ChildItem $dir -Force -ErrorAction SilentlyContinue | Measure-Object).Count -gt 0) {
        Write-Host "OK (ja tem conteudo): $dir"
        return
    }
    Write-Host "Clonando $url -> $dir ..."
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue
    git clone --depth 1 $url $dir
}

# Clona uma TAG/versao especifica -- usado quando a branch "mais nova"
# (dev/main) pode ter reorganizado pastas que o projeto espera num lugar
# fixo (foi o caso do xxHash e do zstd: a branch dev deles mudou a
# estrutura da pasta de cmake, quebrando o XenosRecomp).
function Clone-If-Empty-Tag($dir, $url, $tag) {
    if ((Test-Path $dir) -and (Get-ChildItem $dir -Force -ErrorAction SilentlyContinue | Measure-Object).Count -gt 0) {
        Write-Host "OK (ja tem conteudo): $dir"
        return
    }
    Write-Host "Clonando $url (tag $tag) -> $dir ..."
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue
    git clone --depth 1 -b $tag $url $dir
}

Write-Host "=== submodulos diretos do reblue ==="
Clone-If-Empty "thirdparty\implot"   "https://github.com/epezent/implot.git"
Clone-If-Empty "thirdparty\picosha2" "https://github.com/okdshin/PicoSHA2.git"

Write-Host "`n=== submodulos aninhados dentro do XenosRecomp ==="
Clone-If-Empty     "thirdparty\XenosRecomp\thirdparty\smol-v" "https://github.com/aras-p/smol-v"
Clone-If-Empty-Tag "thirdparty\XenosRecomp\thirdparty\zstd"   "https://github.com/facebook/zstd.git"   "v1.5.6"
Clone-If-Empty-Tag "thirdparty\XenosRecomp\thirdparty\xxHash" "https://github.com/Cyan4973/xxHash.git" "v0.8.3"
Clone-If-Empty     "thirdparty\XenosRecomp\thirdparty\fmt"    "https://github.com/fmtlib/fmt.git"
# dxc-bin agora so e puxado em build Windows (ja corrigido no CMakeLists.txt
# do XenosRecomp) -- no Android essa linha nem chega a ser usada pelo
# CMake, mas deixo o clone aqui por consistencia, caso precise no futuro.
Clone-If-Empty "thirdparty\XenosRecomp\thirdparty\dxc-bin" "https://github.com/renderbag/dxc-bin.git"

Write-Host "`n=== submodulos aninhados dentro do plume ==="
Clone-If-Empty "thirdparty\plume\contrib\volk"                    "https://github.com/zeux/volk"
Clone-If-Empty "thirdparty\plume\contrib\Vulkan-Headers"          "https://github.com/KhronosGroup/Vulkan-Headers"
Clone-If-Empty "thirdparty\plume\contrib\VulkanMemoryAllocator"   "https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator"

Write-Host "`nPronto. Todos os submodulos conhecidos foram verificados/baixados."
Write-Host "(vulkan-loader e moltenvk ficaram de fora de proposito -- so entram em build macOS)"
