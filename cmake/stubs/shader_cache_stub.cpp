// Stub gerado automaticamente porque REBLUE_STUB_SHADER_CACHE esta ligado.
//
// O shader_cache.cpp de verdade e produzido rodando o XenosRecomp (o
// recompilador de shaders da GPU) sobre os assets do jogo (pasta assets/,
// vazia ate voce extrair seu disco do Blue Dragon). O problema: ao
// compilar mirando Android, o XenosRecomp seria compilado como um
// binario ARM64/Android -- que o proprio processo de build (rodando no
// seu PC Windows) nao consegue executar pra gerar esse arquivo.
//
// Esse stub existe so pra validar que o RESTO do motor (codigo
// recompilado da CPU, plume, SDL, etc.) compila e linka certo no
// Android, sem shaders de verdade ainda. Sem stub, nem chega a esse
// ponto. Quando formos processar shaders de verdade, isso vira uma
// build de duas etapas: gerar o shader_cache.cpp numa build nativa
// (Windows/Linux) e reaproveitar o arquivo aqui.
#include "gpu/shaders/shader_cache.h"

ShaderCacheEntry g_shaderCacheEntries[] = {
    {0, 0, 0, 0, 0, 0, nullptr}
};
const size_t g_shaderCacheEntryCount = 0;

const uint8_t g_compressedDxilCache[] = {0};
const size_t g_dxilCacheCompressedSize = 0;
const size_t g_dxilCacheDecompressedSize = 0;

const uint8_t g_compressedSpirvCache[] = {0};
const size_t g_spirvCacheCompressedSize = 0;
const size_t g_spirvCacheDecompressedSize = 0;
