#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""Diagnostico v2 para o assets/ do BlueDroid/reblue: conta containers de
shader Xbox 360 (assinatura 0x102A11xx, a mesma logica exata do XenosRecomp
local) e mede a entropia de cada arquivo, para separar duas causas
possiveis do g_shaderCacheEntryCount = 0:

  (a) os arquivos foram extraidos/descompactados errado (dados no formato
      certo, mas com bytes fora do lugar)          -> entropia baixa/media
  (b) os arquivos ainda estao comprimidos/criptografados dentro do "pack"
      (a extracao do ISO so tirou o container de fora, sem descompactar
      o conteudo)                                   -> entropia MUITO alta (~8 bits/byte)

Uso:
    python scan_shader_magic2.py "F:\...\reblue-android-preset-v50\assets"

Este script SO LE arquivos, nunca escreve nada.
"""
import math
import struct
import sys
import time
from collections import Counter
from pathlib import Path

# Layout exato de thirdparty/XenosRecomp/XenosRecomp/shader.h (9 x uint32 big-endian)
HEADER = struct.Struct(">9I")
MAGIC_MASK = 0xFFFFFF00
MAGIC_VALUE = 0x102A1100


def find_containers(data: bytes):
    """Mesma logica do main.cpp do XenosRecomp local. Retorna a lista de
    offsets onde um container valido comeca."""
    hits = []
    i = 0
    limit = len(data) - HEADER.size - 1
    while i < limit:
        flags, vsize, psize, _c, _ctab, _dtab, _soff, f1c, f20 = HEADER.unpack_from(data, i)
        data_size = vsize + psize
        if ((flags & MAGIC_MASK) == MAGIC_VALUE and 0 < data_size <= (len(data) - i)
                and f1c == 0 and f20 == 0):
            hits.append(i)
            i += data_size
        else:
            i += 4
    return hits


def self_test():
    """Monta um container falso valido e confirma que find_containers acha ele.
    Se isso falhar, o script tem um bug -- ele avisa e para, em vez de te dar
    um '0' que na verdade e um erro meu."""
    fake = HEADER.pack(0x102A1101, 16, 0, 0, 0, 0, 0, 0, 0) + b"\x00" * 16
    padding = b"\xAA" * 100
    buf = padding + fake + padding
    hits = find_containers(buf)
    if hits != [len(padding)]:
        print("AUTO-TESTE FALHOU: o detector tem um bug. Resultado abaixo NAO E CONFIAVEL.")
        print(f"  esperado offset {len(padding)}, achou {hits}")
        sys.exit(2)


def shannon_entropy(data: bytes) -> float:
    if not data:
        return 0.0
    counts = Counter(data)
    n = len(data)
    return -sum((c / n) * math.log2(c / n) for c in counts.values())


def human(n: float) -> str:
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024:
            return f"{n:.1f}{unit}"
        n /= 1024
    return f"{n:.1f}TB"


def main():
    self_test()
    print("Auto-teste do detector: OK (achou o container falso corretamente)\n")

    if len(sys.argv) < 2:
        print("uso: python scan_shader_magic2.py <pasta assets>")
        sys.exit(1)
    root = Path(sys.argv[1])
    if not root.is_dir():
        print(f"Pasta nao encontrada: {root}")
        sys.exit(1)

    total_hits = 0
    files_with_hits = 0
    scanned = 0
    entropies = []  # (entropy, size, path) das maiores amostras

    def fmt_secs(s: float) -> str:
        s = max(0, int(s))
        h, s = divmod(s, 3600)
        m, s = divmod(s, 60)
        return f"{h:d}h{m:02d}m{s:02d}s" if h else f"{m:d}m{s:02d}s"

    print("Listando arquivos (pode demorar um pouco em pastas grandes)...")
    all_files = [f for f in root.rglob("*") if f.is_file()]
    all_files.sort()
    total_files = len(all_files)
    print(f"Achei {total_files} arquivo(s) para ler em {root}\n")

    start = time.monotonic()
    for idx, p in enumerate(all_files, 1):
        try:
            data = p.read_bytes()
        except Exception as e:
            print(f"  (nao consegui ler {p}: {e})")
            continue
        scanned += 1
        hits = find_containers(data)
        if hits:
            total_hits += len(hits)
            files_with_hits += 1
            print(f"  ACHOU {len(hits)} container(s) em: {p}")

        # amostra de entropia so nos arquivos de dado grandes (pack/movie/snd*),
        # pra nao gastar tempo em arquivos pequenos de configuracao
        if data and p.suffix.lower() not in (".xml", ".txt", ".ini", ".cfg"):
            sample = data[:1_000_000]  # primeiro MB basta pra medir entropia
            entropies.append((shannon_entropy(sample), len(data), str(p)))

        if idx % 500 == 0 or idx == total_files:
            elapsed = time.monotonic() - start
            rate = idx / elapsed if elapsed > 0 else 0
            remaining = (total_files - idx) / rate if rate > 0 else 0
            pct = 100 * idx / total_files if total_files else 100
            print(f"  [{idx}/{total_files}] {pct:5.1f}%  decorrido: {fmt_secs(elapsed)}  "
                  f"restante estimado: {fmt_secs(remaining)}  containers ate agora: {total_hits}")

    print(f"\nTempo total: {fmt_secs(time.monotonic() - start)}")
    print(f"Arquivos lidos: {scanned}")
    print(f"Containers de shader encontrados (assinatura 0x102A11xx): {total_hits} em {files_with_hits} arquivo(s)")

    if entropies:
        entropies.sort(key=lambda t: -t[1])  # pelos maiores arquivos primeiro
        print("\nEntropia dos maiores arquivos (0 = super repetitivo, 8 = indistinguivel de aleatorio/comprimido):")
        for ent, size, path in entropies[:8]:
            tag = "  <-- parece COMPRIMIDO/CRIPTOGRAFADO" if ent > 7.5 else ""
            print(f"  {ent:.2f} bits/byte  {human(size):>8}  {path}{tag}")

    print()
    if total_hits > 0:
        print("=> Achou shaders de verdade. O build deveria ter pego eles -- me manda esse resultado, tem algo diferente no build.")
    elif entropies and (sum(e for e, *_ in entropies) / len(entropies)) > 7.3:
        print("=> Entropia alta nos arquivos grandes: fortes indicios de que os dados ainda estao")
        print("   COMPRIMIDOS dentro dos pacotes. A extracao do ISO tirou os arquivos de dentro do disco,")
        print("   mas nao descompactou o conteudo interno -- por isso nenhuma assinatura de shader aparece.")
    else:
        print("=> Entropia baixa/media e nenhum shader achado: os dados parecem legiveis, mas sem shaders --")
        print("   Blue Dragon pode usar um formato de shader diferente do que este XenosRecomp reconhece.")


if __name__ == "__main__":
    main()
