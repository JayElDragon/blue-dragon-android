#!/usr/bin/env python3
"""Desempacota TODOS os .ipk sob uma pasta (ex.: assets\\pack) em uma pasta
de saida, preservando a estrutura (cada .ipk vira uma subpasta com seus
itens descomprimidos, para evitar colisao de nomes entre arquivos .ipk
diferentes).

Formato IPK1 confirmado em src/vfs/mounts.cpp do reblue v1.2.1 oficial:
  cabecalho 16 bytes (magic 'IPK1', align, count, total)
  registros de 96 bytes: nome[64], compressed(u32), zsize(u32), offset(u32),
  size(u32), timestamp(u32), + 12 bytes de padding
  dado comprimido = zlib padrao (miniz mz_uncompress)

Uso:
    python unpack_ipk_bulk.py "F:\...\assets\pack" "F:\...\assets_unpacked"
"""
import struct
import sys
import zlib
from pathlib import Path

HEADER = struct.Struct("<4sIII")
RECORD = struct.Struct("<64sIIIII")
RECORD_STRIDE = 0x60


def iter_entries(data: bytes):
    if len(data) < HEADER.size:
        return
    magic, _align, count, _total = HEADER.unpack_from(data, 0)
    if magic != b"IPK1":
        return
    for i in range(count):
        base = HEADER.size + i * RECORD_STRIDE
        if base + RECORD.size > len(data):
            break
        name_raw, compressed, zsize, offset, size, _ts = RECORD.unpack_from(data, base)
        name = name_raw.split(b"\x00", 1)[0].decode("ascii", "replace").strip()
        if not name or size == 0:
            continue
        yield name, bool(compressed & 1), zsize, offset, size


def main():
    if len(sys.argv) < 3:
        print("uso: python unpack_ipk_bulk.py <pasta com .ipk> <pasta de saida>")
        sys.exit(1)
    src_root = Path(sys.argv[1])
    out_root = Path(sys.argv[2])
    if not src_root.is_dir():
        print(f"Pasta nao encontrada: {src_root}")
        sys.exit(1)

    ipk_files = sorted(src_root.rglob("*.ipk"))
    print(f"Achei {len(ipk_files)} arquivo(s) .ipk em {src_root}\n")

    total_entries = 0
    total_ok = 0
    total_fail = 0
    bad_archives = []

    for idx, ipk_path in enumerate(ipk_files, 1):
        try:
            data = ipk_path.read_bytes()
        except Exception as e:
            print(f"[{idx}/{len(ipk_files)}] NAO CONSEGUI LER {ipk_path}: {e}")
            bad_archives.append(str(ipk_path))
            continue

        rel = ipk_path.relative_to(src_root).with_suffix("")  # sem o .ipk
        dest_dir = out_root / rel

        n = 0
        n_ok = 0
        n_fail = 0
        for name, compressed, zsize, offset, size in iter_entries(data):
            n += 1
            try:
                packed = data[offset:offset + zsize]
                payload = zlib.decompress(packed) if compressed else packed[:size]
                if len(payload) != size:
                    raise ValueError(f"tamanho descomprimido {len(payload)} != esperado {size}")
                dest = dest_dir / name
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(payload)
                n_ok += 1
            except Exception:
                n_fail += 1

        total_entries += n
        total_ok += n_ok
        total_fail += n_fail
        if n_fail:
            bad_archives.append(f"{ipk_path} ({n_fail} de {n} falharam)")

        if idx % 100 == 0 or idx == len(ipk_files):
            print(f"[{idx}/{len(ipk_files)}] processados... (itens ok ate agora: {total_ok}, falhas: {total_fail})")

    print(f"\n=== Resumo ===")
    print(f"Arquivos .ipk processados: {len(ipk_files)}")
    print(f"Itens extraidos com sucesso: {total_ok}")
    print(f"Itens que falharam: {total_fail}")
    if bad_archives:
        print(f"\nArquivos com problema (ate 20 primeiros):")
        for b in bad_archives[:20]:
            print(f"  - {b}")
    print(f"\nSaida em: {out_root}")


if __name__ == "__main__":
    main()
