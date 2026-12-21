#!/usr/bin/env python3
"""Build the LHDC V5 Fix Magisk ZIP from exact original sweet firmware libraries."""

from __future__ import annotations
import argparse
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODULE_TEMPLATE = ROOT / "module"
PATCHER = ROOT / "tools" / "patch_whitelist.py"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--arm32", required=True, type=Path, help="original ARM32 libbluetooth_qti.so")
    parser.add_argument("--arm64", required=True, type=Path, help="original ARM64 libbluetooth_qti.so")
    parser.add_argument("--output", required=True, type=Path, help="output installable Magisk ZIP")
    args = parser.parse_args()

    if not MODULE_TEMPLATE.is_dir() or not PATCHER.is_file():
        raise SystemExit("Repository source tree is incomplete")

    with tempfile.TemporaryDirectory(prefix="lhdc-sweet-build-") as temp_name:
        temp = Path(temp_name)
        stage = temp / "module"
        shutil.copytree(MODULE_TEMPLATE, stage)
        patched = temp / "patched"
        subprocess.run(
            [sys.executable, str(PATCHER), "--arm32", str(args.arm32), "--arm64", str(args.arm64), "--out-dir", str(patched)],
            check=True,
        )
        (stage / "system" / "system_ext" / "lib").mkdir(parents=True, exist_ok=True)
        (stage / "system" / "system_ext" / "lib64").mkdir(parents=True, exist_ok=True)
        shutil.copy2(patched / "lib" / "libbluetooth_qti.so", stage / "system" / "system_ext" / "lib" / "libbluetooth_qti.so")
        shutil.copy2(patched / "lib64" / "libbluetooth_qti.so", stage / "system" / "system_ext" / "lib64" / "libbluetooth_qti.so")

        args.output.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(args.output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
            for path in sorted(stage.rglob("*")):
                if path.is_file() and path.name != ".gitkeep":
                    rel = path.relative_to(stage).as_posix()
                    info = zipfile.ZipInfo(rel)
                    info.compress_type = zipfile.ZIP_DEFLATED
                    executable = path.suffix == ".sh" or path.name == "update-binary"
                    info.external_attr = (0o100755 if executable else 0o100644) << 16
                    zf.writestr(info, path.read_bytes())
    print(f"Built: {args.output}")
    print("Install only on Redmi Note 12 Pro 4G (sweet), build V816.0.34.0.THGMIXM.")


if __name__ == "__main__":
    main()
