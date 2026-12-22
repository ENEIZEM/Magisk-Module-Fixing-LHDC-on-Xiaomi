#!/usr/bin/env python3
"""Build the installable Magisk ZIP from the repository's magisk-module/ source tree."""

from __future__ import annotations
import argparse
import stat
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODULE = ROOT / "magisk-module"
REQUIRED = [MODULE / "module.prop", MODULE / "customize.sh", MODULE / "META-INF/com/google/android/update-binary", MODULE / "META-INF/com/google/android/updater-script", MODULE / "LICENSE.txt"]

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "dist" / "LHDC_Xiaomi_Sweet.zip")
    args = parser.parse_args()
    missing = [str(p.relative_to(ROOT)) for p in REQUIRED if not p.is_file()]
    if missing:
        raise SystemExit("Missing module files: " + ", ".join(missing))
    subprocess.run(["sh", "-n", str(MODULE / "customize.sh")], check=True)
    subprocess.run(["sh", "-n", str(MODULE / "META-INF/com/google/android/update-binary")], check=True)
    files = sorted(p for p in MODULE.rglob("*") if p.is_file() and p.name != ".gitkeep")
    if any(p.suffix == ".so" for p in files):
        raise SystemExit("Do not package proprietary vendor .so files in the public build.")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for path in files:
            rel = path.relative_to(MODULE).as_posix()
            info = zipfile.ZipInfo(rel)
            info.compress_type = zipfile.ZIP_DEFLATED
            executable = path.name in {"customize.sh", "update-binary"}
            info.external_attr = (stat.S_IFREG | (0o755 if executable else 0o644)) << 16
            zf.writestr(info, path.read_bytes())
    with zipfile.ZipFile(args.output, "r") as zf:
        bad = zf.testzip()
        if bad:
            raise SystemExit(f"ZIP CRC validation failed for: {bad}")
        names = set(zf.namelist())
        if "module.prop" not in names or "customize.sh" not in names:
            raise SystemExit("ZIP root is not a valid Magisk module layout")
    print(f"Built and validated: {args.output}")
    print("Qualcomm libraries are patched on-device after exact SHA-256 checks.")

if __name__ == "__main__":
    main()
