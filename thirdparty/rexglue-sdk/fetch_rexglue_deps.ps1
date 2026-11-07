# Este script encontra sozinho a pasta "thirdparty" do rexglue-sdk, nao
# importa de onde voce rodar ele (usa $PSScriptRoot).
#
# Lista CONFERIDA A DEDO contra o .gitmodules original do rexglue-sdk e
# contra cada add_subdirectory/add_library do thirdparty/CMakeLists.txt e
# do src/codegen/CMakeLists.txt -- os 19 abaixo sao todos os que entram de
# verdade numa build Android com Vulkan ligado, Tracy ligado, testes
# desligados. (vulkan-loader, moltenvk e catch2 ficam de fora de proposito:
# so entram em build macOS ou com testes ligados.)
#
# Uso (de qualquer lugar):
#   powershell -ExecutionPolicy Bypass -File thirdparty\rexglue-sdk\fetch_rexglue_deps.ps1

$ErrorActionPreference = "Stop"

$thirdpartyDir = Join-Path $PSScriptRoot "thirdparty"

function Clone-If-Empty($name, $url, $branch) {
    $dir = Join-Path $thirdpartyDir $name
    if (Test-Path (Join-Path $dir ".git")) {
        Write-Host "OK (ja e um checkout git): $name"
        return
    }
    Write-Host "Clonando $url -> $name ..."
    Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue
    if ($branch) {
        git clone --depth 1 -b $branch $url $dir
    } else {
        git clone --depth 1 $url $dir
    }
}

# O Git no Windows, sem "core.symlinks" habilitado (precisa de Modo
# Desenvolvedor ligado + permissao especial), baixa links simbolicos do
# Linux como um ARQUIVINHO DE TEXTO contendo so o caminho de destino, em
# vez do arquivo de verdade. libmspack usa varios links assim dentro de
# cabextract/mspack/ (apontam pra arquivos em mspack/). Essa funcao acha
# esses "arquivos fantasma" e troca pelo conteudo real.
function Fix-GitSymlinkStubs($dir) {
    if (-not (Test-Path $dir)) { return }
    $fixed = 0
    Get-ChildItem -Path $dir -Recurse -File -ErrorAction SilentlyContinue |
        Where-Object { $_.Length -gt 0 -and $_.Length -lt 300 } |
        ForEach-Object {
            $bytes = [System.IO.File]::ReadAllBytes($_.FullName)
            # symlink-texto e' puro ASCII, sem quebra de linha real, tipico
            # de um caminho relativo tipo "../../pasta/arquivo.c"
            $text = [System.Text.Encoding]::UTF8.GetString($bytes).TrimEnd("`r", "`n")
            if ($text -match '^\.\./' -and $text -notmatch "`n" -and $text.Length -lt 200) {
                $targetPath = [System.IO.Path]::GetFullPath((Join-Path $_.Directory.FullName $text))
                if ((Test-Path $targetPath -PathType Leaf) -and ($targetPath -ne $_.FullName)) {
                    Copy-Item -Path $targetPath -Destination $_.FullName -Force
                    Write-Host "  symlink corrigido: $($_.Name) -> $text"
                    $fixed++
                }
            }
        }
    if ($fixed -gt 0) {
        Write-Host "  ($fixed link(s) simbolico(s) corrigido(s) em $dir)"
    }
}

Clone-If-Empty "cli11"          "https://github.com/CLIUtils/CLI11" $null
Clone-If-Empty "libmspack"      "https://github.com/kyz/libmspack.git" $null
Fix-GitSymlinkStubs (Join-Path $thirdpartyDir "libmspack")
Clone-If-Empty "FFmpeg"         "https://github.com/wmarti/FFmpeg.git" "xenia-ffmpeg-canary-full"
Clone-If-Empty "tomlplusplus"   "https://github.com/marzer/tomlplusplus.git" $null
Clone-If-Empty "simde"          "https://github.com/simd-everywhere/simde.git" $null
Clone-If-Empty "xxHash"         "https://github.com/Cyan4973/xxHash.git" "v0.8.3"
Clone-If-Empty "spdlog"         "https://github.com/gabime/spdlog.git" $null
Clone-If-Empty "fmt"            "https://github.com/fmtlib/fmt.git" $null
Clone-If-Empty "utfcpp"         "https://github.com/nemtrif/utfcpp.git" $null
Clone-If-Empty "imgui"          "https://github.com/ocornut/imgui.git" $null
Clone-If-Empty "sdl3"           "https://github.com/libsdl-org/SDL" "release-3.4.x"
Clone-If-Empty "vulkan-headers" "https://github.com/KhronosGroup/Vulkan-Headers.git" $null
Clone-If-Empty "vulkan-memory-allocator" "https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator.git" $null
Clone-If-Empty "spirv-headers"  "https://github.com/KhronosGroup/SPIRV-Headers.git" $null
Clone-If-Empty "spirv-tools"    "https://github.com/KhronosGroup/SPIRV-Tools.git" $null
Clone-If-Empty "glslang"        "https://github.com/KhronosGroup/glslang.git" $null
Clone-If-Empty "tracy"          "https://github.com/wolfpld/tracy.git" $null
Clone-If-Empty "o1heap"         "https://github.com/pavel-kirienko/o1heap.git" $null
Clone-If-Empty "inja"           "https://github.com/pantor/inja.git" $null

Write-Host ""
Write-Host "Verificando links simbolicos quebrados em todas as dependencias..."
Fix-GitSymlinkStubs $thirdpartyDir

Write-Host ""
Write-Host "Pronto. Os 19 submodulos exigidos pra essa build foram verificados/baixados."
Write-Host "(vulkan-loader, moltenvk e catch2 ficam de fora de proposito -- so macOS/testes)"
