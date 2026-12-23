#!/usr/bin/env python3
"""Read-only ELF64 little-endian inspector for LHDC/QTI native-library research.

Uses Python's standard library. Optional disassembly delegates to an installed
llvm-objdump or AArch64-capable objdump. The input binary is never modified,
loaded into the process, or executed.
"""
from __future__ import annotations
import argparse, hashlib, json, re, shutil, struct, subprocess, sys
from pathlib import Path
SHT_SYMTAB,SHT_RELA,SHT_REL,SHT_DYNSYM,SHT_NOBITS=2,4,9,11,8
MACHINES={3:"EM_386",40:"EM_ARM",62:"EM_X86_64",183:"EM_AARCH64",243:"EM_RISCV"}
class ELFError(ValueError): pass
class ELF64:
 def __init__(self,path):
  self.path=path; self.data=path.read_bytes()
  if len(self.data)<64 or self.data[:4]!=b"\x7fELF": raise ELFError("not an ELF file")
  if self.data[4]!=2 or self.data[5]!=1: raise ELFError("only ELF64 little-endian files are supported")
  h=struct.unpack_from("<16sHHIQQQIHHHHHH",self.data,0)
  self.elf_type,self.machine,self.entry=h[1],h[2],h[4]
  self.shoff,self.shentsize,self.shnum,self.shstrndx=h[6],h[11],h[12],h[13]
  if self.shentsize<64 or self.shnum==0 or self.shstrndx>=self.shnum: raise ELFError("extended/invalid section table is not supported")
  self.sections=[]
  for i in range(self.shnum):
   off=self.shoff+i*self.shentsize
   if off+64>len(self.data): raise ELFError("section table extends past file")
   f=struct.unpack_from("<IIQQQQIIQQ",self.data,off)
   self.sections.append({"index":i,"name_offset":f[0],"type":f[1],"flags":f[2],"address":f[3],"offset":f[4],"size":f[5],"link":f[6],"entry_size":f[9],"name":""})
  names=self.section_data(self.sections[self.shstrndx])
  for s in self.sections: s["name"]=self.cstr(names,s["name_offset"])
 @staticmethod
 def cstr(data,off):
  if off<0 or off>=len(data): return ""
  end=data.find(b"\0",off); end=len(data) if end<0 else end
  return data[off:end].decode("utf-8",errors="replace")
 def section_data(self,s):
  if s["type"]==SHT_NOBITS: return b""
  a,b=s["offset"],s["offset"]+s["size"]
  if a<0 or b>len(self.data): raise ELFError("section extends past file: "+s["name"])
  return self.data[a:b]
 def va_to_offset(self,va):
  for s in self.sections:
   if s["type"]!=SHT_NOBITS and s["address"]<=va<s["address"]+s["size"]: return s["offset"]+va-s["address"]
  return None
 def symbols(self,pat):
  out=[]
  for tab in self.sections:
   if tab["type"] not in (SHT_SYMTAB,SHT_DYNSYM) or tab["link"]>=len(self.sections): continue
   strings=self.section_data(self.sections[tab["link"]]); data=self.section_data(tab); size=tab["entry_size"] or 24
   if size<24: continue
   for off in range(0,len(data)-23,size):
    no,info,other,shndx,value,ss=struct.unpack_from("<IBBHQQ",data,off); name=self.cstr(strings,no)
    if name and (pat is None or pat.search(name)):
     out.append({"table":tab["name"],"name":name,"binding":info>>4,"type":info&15,"section_index":shndx,"elf_value":f"0x{value:X}","size":ss,"file_offset":self.va_to_offset(value)})
  return out
 def strings(self,pat,minimum):
  out=[]
  for s in self.sections:
   if s["type"]!=1 or s["type"]==SHT_NOBITS or s["name"] in {".text",".eh_frame",".eh_frame_hdr"}: continue
   raw=self.section_data(s)
   for m in re.finditer(rb"[\x20-\x7e]{%d,}"%minimum,raw):
    val=m.group().decode("ascii",errors="replace")
    if pat is None or pat.search(val): out.append({"section":s["name"],"elf_value":f"0x{s['address']+m.start():X}","file_offset":f"0x{s['offset']+m.start():X}","string":val[:300]})
  return out
 def relocations(self,pat):
  out=[]
  for s in self.sections:
   if s["type"] not in (SHT_RELA,SHT_REL) or s["link"]>=len(self.sections): continue
   tab=self.sections[s["link"]]
   if tab["type"] not in (SHT_SYMTAB,SHT_DYNSYM) or tab["link"]>=len(self.sections): continue
   strings=self.section_data(self.sections[tab["link"]]); sd=self.section_data(tab); es=tab["entry_size"] or 24
   names=[self.cstr(strings,struct.unpack_from("<I",sd,o)[0]) for o in range(0,len(sd)-23,es)]
   raw=self.section_data(s); rs=s["entry_size"] or (24 if s["type"]==SHT_RELA else 16)
   for off in range(0,len(raw)-rs+1,rs):
    ro,ri=struct.unpack_from("<QQ",raw,off); idx=ri>>32; name=names[idx] if idx<len(names) else ""
    if pat is None or pat.search(name): out.append({"section":s["name"],"offset":f"0x{ro:X}","type":ri&0xffffffff,"symbol":name})
  return out
def main():
 p=argparse.ArgumentParser(description=__doc__); p.add_argument("elf",type=Path)
 p.add_argument("--symbol-regex",default=r"lhdcv5BT_|A2DP_VendorAdjust|A2dpLhdcToHalConfig|bitrate")
 p.add_argument("--string-regex",default=r"lhdcv5BT_|A2DP_VendorAdjust|A2dpLhdcToHalConfig|MaxTargetBitrate|QUALITY_|LOW[0-9]?|HIGH|transmission bitrate")
 p.add_argument("--min-string-length",type=int,default=4); p.add_argument("--all-symbols",action="store_true"); p.add_argument("--all-strings",action="store_true")
 p.add_argument("--sections",action="store_true"); p.add_argument("--disassemble",metavar="START:END"); p.add_argument("--objdump")
 p.add_argument("--json",action="store_true"); a=p.parse_args()
 try:
  e=ELF64(a.elf); sr=None if a.all_symbols else re.compile(a.symbol_regex,re.I); tr=None if a.all_strings else re.compile(a.string_regex,re.I)
  report={"file":a.elf.name,"bytes":len(e.data),"sha256":hashlib.sha256(e.data).hexdigest(),"elf_class":64,"endianness":"little","type":e.elf_type,"machine":MACHINES.get(e.machine,f"EM_{e.machine}"),"entry":f"0x{e.entry:X}","symbols":e.symbols(sr),"strings":e.strings(tr,max(1,a.min_string_length)),"matching_relocations":e.relocations(sr)}
  if a.sections: report["sections"]=[{"name":s["name"],"type":s["type"],"address":f"0x{s['address']:X}","file_offset":f"0x{s['offset']:X}","size":s["size"]} for s in e.sections]
 except (OSError,ELFError,re.error,struct.error) as exc: print("error:",exc,file=sys.stderr); return 2
 if a.json: print(json.dumps(report,ensure_ascii=False,indent=2))
 else:
  print(report["file"],report["machine"],"sha256="+report["sha256"])
  for x in report["symbols"]: print(x["table"],x["name"],x["elf_value"],"file_offset=",x["file_offset"])
  for x in report["strings"]: print(x["section"],x["elf_value"],x["file_offset"],x["string"])
  for x in report["matching_relocations"]: print(x["section"],x["offset"],x["symbol"])
  if a.sections:
   for x in report["sections"]: print(x["name"],x["address"],x["file_offset"],x["size"])
 if a.disassemble:
  try:
   start,end=(int(v,0) for v in a.disassemble.split(":",1))
   if start<0 or end<=start: raise ValueError()
  except ValueError: print("invalid range; expected START:END",file=sys.stderr); return 2
  candidates=[a.objdump] if a.objdump else ["llvm-objdump","aarch64-linux-gnu-objdump","objdump"]
  exe=next((shutil.which(x) for x in candidates if x and shutil.which(x)),None)
  if not exe: print("install llvm-objdump or pass --objdump",file=sys.stderr); return 2
  cmd=[exe,"-d",f"--start-address=0x{start:X}",f"--stop-address=0x{end:X}",str(a.elf)]
  print("$"," ".join(cmd)); r=subprocess.run(cmd,check=False,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT); print(r.stdout,end=""); return r.returncode
 return 0
if __name__=="__main__": raise SystemExit(main())
