#!/usr/bin/env python3
"""Read-only summary of LHDC-related Android logcat output.

Counts encoder and bitrate diagnostics without printing raw lines, Bluetooth
addresses, device names, or other identifiers.
"""
from __future__ import annotations

import argparse
import json
import re
from collections import Counter
from pathlib import Path
from typing import Any

TIMESTAMP_RE = re.compile(r"^(\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})\s")
SHORTAGE_RE = re.compile(
    r"lhdcv5_encoder_encode:\s*samples queued is not enough\s*\((\d+),\s*(\d+)\)",
    re.IGNORECASE,
)
ENCODED_RE = re.compile(
    r"Output frames\((\d+)\)\s*encoded pkt len\((\d+)\)", re.IGNORECASE
)
PATTERNS = {
    "set_bitrate": r"\blhdcv5BT_set_bitrate\b",
    "set_max_bitrate": r"\blhdcv5BT_set_max_bitrate\b",
    "set_min_bitrate": r"\blhdcv5BT_set_min_bitrate\b",
    "get_bitrate": r"\blhdcv5BT_get_bitrate\b",
    "LOW3": r"\bLOW3\b",
    "LOW4": r"\bLOW4\b",
    "LOW_256": r"\bLOW_256\b",
    "LOW_320": r"\bLOW_320\b",
    "offload_disabled_for_LHDC": r"LHDC not enabled in offload currently",
    "encoder_read_feeding": r"a2dp_lhdcv5_read_feeding",
    "encoder_encode_frames": r"a2dp_lhdcV5_encode_frames",
    "encoded_output_packets": r"Output frames\(",
    "encoder_input_shortage_messages": r"samples queued is not enough",
    "A2DP_GetCodecType": r"A2DP_GetCodecType",
}

def analyze(path: Path) -> dict[str, Any]:
    raw = path.read_bytes()
    lines = raw.decode("utf-8", errors="replace").splitlines()
    timestamps: list[str] = []
    counts = {name: 0 for name in PATTERNS}
    shortages: Counter[tuple[int, int]] = Counter()
    encoded: Counter[tuple[int, int]] = Counter()
    compiled = {
        name: re.compile(pattern, re.IGNORECASE)
        for name, pattern in PATTERNS.items()
    }

    for line in lines:
        stamp = TIMESTAMP_RE.match(line)
        if stamp:
            timestamps.append(stamp.group(1))
        for name, pattern in compiled.items():
            if pattern.search(line):
                counts[name] += 1
        for match in SHORTAGE_RE.finditer(line):
            shortages[(int(match.group(1)), int(match.group(2)))] += 1
        for match in ENCODED_RE.finditer(line):
            encoded[(int(match.group(1)), int(match.group(2)))] += 1

    setter_names = ("set_bitrate", "set_max_bitrate", "set_min_bitrate", "get_bitrate")
    return {
        "file": path.name,
        "size_bytes": len(raw),
        "line_count": len(lines),
        "first_timestamp": timestamps[0] if timestamps else None,
        "last_timestamp": timestamps[-1] if timestamps else None,
        "counts": counts,
        "encoder_input_shortage_tuples": [
            {"queued": q, "required": r, "count": n}
            for (q, r), n in sorted(shortages.items())
        ],
        "successful_encode_outputs": [
            {"frames": f, "packet_bytes": b, "count": n}
            for (f, b), n in sorted(encoded.items())
        ],
        "interpretation": {
            "native_setter_or_getter_log_messages_found":
                sum(counts[name] for name in setter_names) > 0,
            "absence_of_setter_messages_is_not_proof_of_no_call": True,
            "raw_log_lines_or_device_identifiers_emitted": False,
        },
    }

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logcat", type=Path, help="logcat -v threadtime text file")
    parser.add_argument("--json", action="store_true", help="print JSON summary")
    args = parser.parse_args()
    if not args.logcat.is_file():
        parser.error(f"file not found: {args.logcat}")
    result = analyze(args.logcat)
    if args.json:
        print(json.dumps(result, indent=2, ensure_ascii=False))
        return 0
    print(f"File: {result['file']}")
    print(f"Bytes / lines: {result['size_bytes']} / {result['line_count']}")
    print(f"Time window: {result['first_timestamp']} .. {result['last_timestamp']}")
    print("Selected diagnostic counts:")
    for name, count in result["counts"].items():
        print(f"  {name}: {count}")
    print("Input batching tuples:")
    for item in result["encoder_input_shortage_tuples"]:
        print(f"  ({item['queued']}, {item['required']}): {item['count']}")
    print("Successful encode outputs:")
    for item in result["successful_encode_outputs"]:
        print(
            f"  frames={item['frames']} packet_bytes={item['packet_bytes']}: "
            f"{item['count']}"
        )
    if not result["interpretation"]["native_setter_or_getter_log_messages_found"]:
        print(
            "No native bitrate setter/getter log strings were found. "
            "This does not prove those functions were not called."
        )
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
