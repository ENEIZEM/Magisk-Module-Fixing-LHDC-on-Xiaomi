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

All three tools use only Python's standard library. Test syntax with python -m py_compile tools/inspect_bt_dump.py tools/inspect_elf.py. Do not commit proprietary Qualcomm/Xiaomi/Savitech shared libraries or unredacted Bluetooth dumps. Keep raw captures locally and publish only sanitized derived facts.

## extract_elf_tables.py

Extracts uint32 arrays belonging to matching symbols without executing or modifying the ELF:

~~~sh
python tools/extract_elf_tables.py liblhdcv5.so --symbol g_bitrate_table_48k --json
~~~

By default it looks for symbols named g_bitrate_table and g_bitrate_table_* in .symtab/.dynsym. It reports the ELF VA, file offset, byte size, uint32 values and input SHA-256. A match is accepted only when the entire symbol range is backed by bytes in its defining file section.


## inspect_lhdc_logcat.py

Суммирует LHDC-сообщения logcat, не печатая исходные строки и идентификаторы устройств:

~~~bat
python tools/inspect_lhdc_logcat.py lhdc_900_logcat.txt
python tools/inspect_lhdc_logcat.py lhdc_900_logcat.txt --json > lhdc_logcat_summary.json
~~~

Подсчитывает строки native bitrate setters/getter, quality enum labels, offload-path messages, encoder feeding/encode, успешные выходные пакеты и кортежи частичного заполнения буфера. Отсутствие setter-строк явно помечается как неопределённый результат: инструмент не доказывает, вызывались ли функции. Read-only, только стандартная библиотека Python.



## inspect_lhdc_logcat.py

Summarizes LHDC-related logcat diagnostics without printing raw lines or device identifiers:

~~~bat
python tools/inspect_lhdc_logcat.py lhdc_900_logcat.txt
python tools/inspect_lhdc_logcat.py lhdc_900_logcat.txt --json > lhdc_logcat_summary.json
~~~

It counts native bitrate setter/getter strings, quality enum labels, offload-path messages, encoder feeding/encode messages, successful encoded packet outputs, and partial queued-sample tuples. Missing setter strings are explicitly reported as inconclusive: the tool cannot prove whether native functions were called. It is read-only and uses only the Python standard library.


## Frida runtime trace (read-only)

Run against the already-running Bluetooth process:

~~~bat
frida -U -p <PID> -l tools/frida/lhdc_v5_trace.js > lhdc_native_trace.txt 2>&1
~~~

The script attaches directly to exported LHDC V5 bitrate setter/getter and ABR adjustment functions in liblhdcv5BT_enc.so. This avoids depending on a QTI PLT entry when QTI obtains function pointers through dlopen/dlsym. It records the handle, bitrate indices, return status, getter output and caller stack (module + offset). It never changes arguments or return values.

A compatible Frida client/server pair is required. Attach before selecting the mode being tested. Start LHDC playback, attach, select the 900-kbit/s row once, wait a few seconds, then detach. Save a separate dumpsys bluetooth_manager after the trace. Refresh PID after Bluetooth restarts.

This is instrumentation, not a persistent patch. No hook output is not proof that a function was not called if the module/export failed to resolve. Do not globally rewrite all calls from index 3 to index 7; first distinguish a wrong initial target from a later ABR adjustment. See the native investigation report for the decision tree.

