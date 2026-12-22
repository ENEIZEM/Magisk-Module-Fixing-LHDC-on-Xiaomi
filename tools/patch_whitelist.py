#!/usr/bin/env python3
"""Reproduce the two exact libbluetooth_qti.so patches for sweet V816.0.34.0.THGMIXM."""

from __future__ import annotations
import argparse
import hashlib
from pathlib import Path

PATCHES = {
    "arm64": {
        "original_sha256": "4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734",
        "patched_sha256": "6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14",
        "offset": 0x48E228,
        "replacement": bytes.fromhex("20 00 80 52"),  # MOV W0, #1
        "description": "AArch64 CSET W0, EQ -> MOV W0, #1",
    },
    "arm32": {
        "original_sha256": "6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e",
        "patched_sha256": "a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff",
        "offset": 0x2EB9C2,
        "replacement": bytes.fromhex("01 20 00 BF 00 BF"),  # MOVS R0,#1; NOP; NOP (Thumb)
        "description": "ARM32 Thumb whitelist result sequence -> MOVS R0, #1; NOP; NOP",
    },
}


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def apply_one(source: Path, destination: Path, arch: str) -> None:
    spec = PATCHES[arch]
    data = source.read_bytes()
    current = sha256(data)
    if current != spec["original_sha256"]:
        raise SystemExit(
            f"Refusing {source}: SHA-256 mismatch for {arch}.\n"
            f"Expected original: {spec['original_sha256']}\n"
            f"Received:          {current}\n"
            "Use the untouched library extracted from the exact tested firmware build."
        )
    end = spec["offset"] + len(spec["replacement"])
    if end > len(data):
        raise SystemExit(f"Patch offset outside file: {source}")
    patched = bytearray(data)
    patched[spec["offset"]:end] = spec["replacement"]
    result = bytes(patched)
    result_hash = sha256(result)
    if result_hash != spec["patched_sha256"]:
        raise SystemExit(
            f"Post-patch SHA-256 mismatch for {source}: {result_hash}\n"
            f"Expected: {spec['patched_sha256']}"
        )
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(result)
    print(f"{arch}: {spec['description']}")
    print(f"  source:  {source}")
    print(f"  output:  {destination}")
    print(f"  offset:  0x{spec['offset']:X}")
    print(f"  sha256:  {result_hash}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--arm32", required=True, type=Path, help="untouched 32-bit libbluetooth_qti.so")
    parser.add_argument("--arm64", required=True, type=Path, help="untouched 64-bit libbluetooth_qti.so")
    parser.add_argument("--out-dir", required=True, type=Path, help="directory for patched libraries")
    args = parser.parse_args()
    apply_one(args.arm32, args.out_dir / "lib" / "libbluetooth_qti.so", "arm32")
    apply_one(args.arm64, args.out_dir / "lib64" / "libbluetooth_qti.so", "arm64")


if __name__ == "__main__":
    main()
