#!/usr/bin/env python3
"""Extract read-only uint32 lookup arrays from named symbols in ELF64 files."""
from __future__ import annotations
import argparse, hashlib, json, re, struct, sys
from pathlib import Path

class ELFError(ValueError):
    pass

def cstr(data: bytes, off: int) -> str:
    if off < 0 or off >= len(data): return ""
    end = data.find(b"\0", off)
    return data[off:end if end >= 0 else len(data)].decode("utf-8", errors="replace")

def extract(path: Path, pattern: re.Pattern[str]):
    data = path.read_bytes()
    if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise ELFError("expected ELF64 little-endian input")
    h = struct.unpack_from("<16sHHIQQQIHHHHHH", data, 0)
    shoff, shents, shnum, shstrndx = h[6], h[11], h[12], h[13]
    if shents < 64 or shnum == 0 or shstrndx >= shnum:
        raise ELFError("extended or invalid section table is not supported")
    sections = []
    for i in range(shnum):
        off = shoff + i * shents
        if off + 64 > len(data): raise ELFError("section table exceeds file")
        f = struct.unpack_from("<IIQQQQIIQQ", data, off)
        sections.append({"name_off":f[0],"type":f[1],"addr":f[3],"off":f[4],
                         "size":f[5],"link":f[6],"ents":f[9],"name":""})
    shstr = sections[shstrndx]
    names = data[shstr["off"]:shstr["off"]+shstr["size"]]
    for s in sections: s["name"] = cstr(names, s["name_off"])
    results, seen = [], set()
    for tab in sections:
        if tab["type"] not in (2,11) or tab["link"] >= len(sections): continue
        strings_sec = sections[tab["link"]]
        strings = data[strings_sec["off"]:strings_sec["off"]+strings_sec["size"]]
        raw = data[tab["off"]:tab["off"]+tab["size"]]
        ents = tab["ents"] or 24
        if ents < 24: continue
        for off in range(0, len(raw)-23, ents):
            name_off, info, other, shndx, value, size = struct.unpack_from("<IBBHQQ", raw, off)
            name = cstr(strings, name_off)
            if not name or not pattern.search(name) or (tab["name"], name, value) in seen: continue
            seen.add((tab["name"], name, value))
            if shndx == 0 or shndx >= len(sections):
                results.append({"name":name,"table":tab["name"],"error":"symbol has no ordinary section"})
                continue
            sec = sections[shndx]
            file_off = sec["off"] + (value - sec["addr"])
            end = file_off + size
            if sec["type"] == 8 or value < sec["addr"] or end > sec["off"] + sec["size"] or end > len(data):
                results.append({"name":name,"table":tab["name"],"error":"symbol is not wholly backed by file bytes"})
                continue
            raw_values = data[file_off:end]
            usable = len(raw_values) - (len(raw_values) % 4)
            values = list(struct.unpack("<" + "I"*(usable//4), raw_values[:usable])) if usable else []
            results.append({
                "name":name,"table":tab["name"],"section":sec["name"],
                "elf_value":f"0x{value:X}","file_offset":f"0x{file_off:X}",
                "size_bytes":size,"uint32_values":values,
                "trailing_bytes":len(raw_values)-usable
            })
    return {"file":path.name,"bytes":len(data),"sha256":hashlib.sha256(data).hexdigest(),"arrays":results}

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("elf",type=Path)
    p.add_argument("--symbol",action="append",default=[],help="exact symbol name; may be repeated")
    p.add_argument("--regex",default=r"^g_bitrate_table(?:_.*)?$",help="symbol-name regex")
    p.add_argument("--json",action="store_true")
    a=p.parse_args()
    try:
        if a.symbol:
            wanted=set(a.symbol)
            report=extract(a.elf,re.compile(r"^(?:"+"|".join(re.escape(x) for x in wanted)+r")$"))
        else:
            report=extract(a.elf,re.compile(a.regex))
    except (OSError,ELFError,re.error,struct.error) as exc:
        print("error:",exc,file=sys.stderr); return 2
    if a.json: print(json.dumps(report,indent=2))
    else:
        print(report["file"],"sha256="+report["sha256"])
        for x in report["arrays"]:
            if "error" in x: print(x["name"],x["error"]); continue
            print(x["name"],x["elf_value"],x["file_offset"],"bytes=",x["size_bytes"],"u32=",x["uint32_values"])
        if not report["arrays"]: print("No matching symbol arrays found.")
    return 0
if __name__=="__main__": raise SystemExit(main())
