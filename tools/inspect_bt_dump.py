#!/usr/bin/env python3
"""Read-only, privacy-conscious parser for dumpsys bluetooth_manager LHDC state."""
from __future__ import annotations
import argparse, base64, hashlib, json, re, sys, zlib
from pathlib import Path

def first(pattern: str, text: str, flags: int = 0):
    m = re.search(pattern, text, flags)
    return ((m.group(1) if m.lastindex else m.group(0)).strip() if m else None)

def block(text: str, start: str, end: str) -> str:
    a = text.find(start)
    if a < 0: return ""
    b = text.find(end, a + len(start))
    return text[a:b if b >= 0 else len(text)]

def parse_snoop(text: str):
    begin = re.search(r"--- BEGIN:BTSNOOP_LOG_SUMMARY(?: \((\d+) bytes in\))? ---", text)
    if not begin: return None
    end = text.find("--- END:BTSNOOP_LOG_SUMMARY", begin.end())
    if end < 0: return {"present": True, "error": "missing end marker"}
    encoded = re.sub(r"\s+", "", text[begin.end():end])
    try: raw = base64.b64decode(encoded, validate=True)
    except (ValueError, base64.binascii.Error) as exc: return {"present": True, "error": "base64 decode failed: " + str(exc)}
    for offset in range(min(32, len(raw))):
        try: decoded = zlib.decompress(raw[offset:])
        except zlib.error: continue
        return {"present": True, "declared_uncompressed_bytes": int(begin.group(1)) if begin.group(1) else None,
                "base64_decoded_bytes": len(raw), "zlib_offset": offset, "prefix_hex": raw[:offset].hex(),
                "decompressed_bytes": len(decoded), "decompressed_sha256": hashlib.sha256(decoded).hexdigest(),
                "schema_decoded": False}
    return {"present": True, "base64_decoded_bytes": len(raw), "zlib_stream_found": False, "schema_decoded": False}

def parse_history(lines):
    out=[]
    for line in lines:
        if "EVENT_TYPE_CODEC_CONFIG_CHANGED" not in line or "mCodecConfig:" not in line: continue
        value=first(r"mCodecSpecific1:(\d+)", line)
        if value is None: continue
        n=int(value)
        out.append({"time": first(r"time=([^ ]+ [^ ]+)", line), "codec_specific1_decimal": n,
                    "codec_specific1_hex": f"0x{n:04X}",
                    "codec_priority": int(first(r"mCodecPriority:(\d+)", line) or 0),
                    "sample_rate_hz": int(first(r"mSampleRate:0x[0-9a-fA-F]+\((\d+)\)", line) or 0) or None,
                    "bits_per_sample": int(first(r"mBitsPerSample:0x[0-9a-fA-F]+\((\d+)\)", line) or 0) or None})
    return out

def scalar_fields(text):
    pats={
      "priority":r"^\s*Priority:\s*(.+)$","encoder_interval_ms":r"^\s*Encoder interval \(ms\):\s*(\d+)",
      "config":r"^\s*Config:\s*(.+)$","selectable":r"^\s*Selectable:\s*(.+)$",
      "local_capability":r"^\s*Local capability:\s*(.+)$",
      "packet_counts_expected_dropped":r"Packet counts \(expected/dropped\)\s*:\s*([^\r\n]+)",
      "pcm_read_counts_expected_actual":r"PCM read counts \(expected/actual\)\s*:\s*([^\r\n]+)",
      "pcm_read_bytes_expected_actual":r"PCM read bytes \(expected/actual\)\s*:\s*([^\r\n]+)",
      "quality_mode":r"LHDC quality mode\s*:\s*([^\r\n]+)",
      "transmission_bitrate_kbps":r"LHDC transmission bitrate \(Kbps\)\s*:\s*(-?\d+)",
      "saved_transmit_queue_length":r"LHDC saved transmit queue length\s*:\s*(\d+)"}
    out={}
    for key,pat in pats.items():
        v=first(pat,text,re.MULTILINE)
        if v is not None: out[key]=int(v) if key in {"encoder_interval_ms","transmission_bitrate_kbps","saved_transmit_queue_length"} else v
    return out

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("dump",type=Path,help="text output from dumpsys bluetooth_manager")
    p.add_argument("--json",action="store_true",help="emit sanitized JSON")
    a=p.parse_args()
    try:
        raw=a.dump.read_bytes(); text=raw.decode("utf-8",errors="replace")
    except OSError as exc:
        print("error:",exc,file=sys.stderr); return 2
    v5=block(text,"A2DP LHDC V5 State:","A2DP LHDC_V1 State:")
    tx=block(text,"A2DP State:","A2DP Codecs State:")
    config=first(r"(mCodecConfig:\s*\{codecName:LHDC V5[^\r\n]*)",text)
    active=first(r"mCodecSpecific1:(\d+)",config or "")
    n=int(active) if active else None
    report={
      "input_file":a.dump.name,"input_bytes":len(raw),"input_sha256":hashlib.sha256(raw).hexdigest(),
      "current_codec":first(r"A2DP Codecs State:\s*\r?\n\s*Current Codec:\s*([^\r\n]+)",text),
      "active_codec_specific1_decimal":n,"active_codec_specific1_hex":f"0x{n:04X}" if n is not None else None,
      "bluetooth_playing":first(r"mIsPlaying:\s*(true|false)",text,re.IGNORECASE),
      "lhdc_v5_state":scalar_fields(v5),
      "a2dp_tx_queue":{
        "enqueue_dequeue_readbuf":first(r"Counts \(enqueue/dequeue/readbuf\)\s*:\s*([^\r\n]+)",tx),
        "flushed_dropped_dropouts":first(r"Counts \(flushed/dropped/dropouts\)\s*:\s*([^\r\n]+)",tx),
        "underflow_count":int(first(r"Counts \(underflow\)\s*:\s*(\d+)",tx) or 0),
        "underflow_bytes":int(first(r"Bytes \(underflow\)\s*:\s*(\d+)",tx) or 0)},
      "codec_config_history":parse_history(text.splitlines()),"btsnoop_log_summary_envelope":parse_snoop(text),
      "privacy":"Raw Bluetooth addresses, names and identifying event lines are not emitted."}
    if a.json: print(json.dumps(report,ensure_ascii=False,indent=2))
    else:
        print("Current codec:",report["current_codec"]); print("Active codecSpecific1:",report["active_codec_specific1_hex"])
        print("Playing:",report["bluetooth_playing"]); print("LHDC V5 state:",json.dumps(report["lhdc_v5_state"]))
        print("A2DP TxQueue:",json.dumps(report["a2dp_tx_queue"]))
        for e in report["codec_config_history"]: print(e["time"],e["codec_specific1_hex"],"priority=",e["codec_priority"])
        print("BTSNOOP summary envelope:",json.dumps(report["btsnoop_log_summary_envelope"]))
    return 0
if __name__=="__main__": raise SystemExit(main())
