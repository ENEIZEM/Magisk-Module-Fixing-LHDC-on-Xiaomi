# Native LHDC analysis tools

These utilities are read-only. They do not patch libraries, attach to a running process, alter Bluetooth configuration, or force an encoder bitrate.

## inspect_bt_dump.py

Summarizes text output from adb shell dumpsys bluetooth_manager:

~~~bat
python tools/inspect_bt_dump.py lhdc_bluetooth_dump.txt
python tools/inspect_bt_dump.py lhdc_bluetooth_dump.txt --json > lhdc_summary.json
~~~

It extracts the active codec, active codecSpecific1, LHDC V5 quality/bitrate block, selected A2DP TxQueue counters, codec configuration history and the compression envelope/hash of an embedded BTSNOOP_LOG_SUMMARY. It deliberately does not emit raw event lines, Bluetooth addresses or device names. The BTSnoop summary's undocumented binary schema is not decoded.

## inspect_elf.py

Reads ELF64 little-endian section headers, symbol tables, printable strings and relocation symbol names. It reports both ELF virtual addresses (st_value/VA) and corresponding file offsets where resolvable:

~~~sh
python tools/inspect_elf.py liblhdcv5BT_enc.so --sections
python tools/inspect_elf.py liblhdcv5BT_enc.so --symbol-regex 'lhdcv5BT_' --json
python tools/inspect_elf.py libbluetooth_qti.so --string-regex 'A2DP_VendorAdjust|MaxTargetBitrate|QUALITY_' --json
~~~

Optional instruction disassembly delegates to an installed external tool:

~~~sh
python tools/inspect_elf.py libbluetooth_qti.so --disassemble 0x491D80:0x492100 --objdump llvm-objdump
~~~

Install LLVM's llvm-objdump or an AArch64-capable objdump. An ELF virtual address is not a file offset or a runtime process address. Runtime addresses require the process load bias/ASLR mapping. Never reuse offsets against a different library build; verify SHA-256 first.

## Reproducibility and safety

Both scripts use only Python's standard library. Test syntax with python -m py_compile tools/inspect_bt_dump.py tools/inspect_elf.py. Do not commit proprietary Qualcomm/Xiaomi/Savitech shared libraries or unredacted Bluetooth dumps. Keep raw captures locally and publish only sanitized derived facts.
