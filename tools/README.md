**Languages**: [English](README.md) | [Русский](README.ru.md)

# Native LHDC analysis tools

The tools are divided into static/read-only analysis, read-only Frida tracing, and one explicitly write-capable temporary runtime test. None of the tools distributes or replaces proprietary vendor binaries.

## Static and dump analysis

- inspect_bt_dump.py: parses dumpsys bluetooth_manager summaries; extracts active codec fields, LHDC quality/bitrate, selected A2DP queue counters and codec history. It omits Bluetooth addresses and device names.
- inspect_elf.py: reads ELF sections, symbols, printable strings and relocation symbol names; distinguishes ELF virtual addresses from file offsets.
- extract_elf_tables.py: extracts uint32 lookup arrays from known ELF symbols, including backend bitrate tables.
- inspect_lhdc_logcat.py: summarizes LHDC setter/getter, encoder and offload log messages without printing raw lines or device identifiers.

Run Python utilities with a local copy of the exact device capture or ELF. Verify SHA-256 before interpreting build-specific offsets. Proprietary binaries and raw captures are not committed.

## Frida scripts: read-only instrumentation

All offsets in the QTI tracing scripts refer to the verified ARM64 build of libbluetooth_qti.so with SHA-256 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14, unless a script specifically targets the exported encoder API. The scripts attach to runtime code and do not modify target arguments, return values, memory or files.

| Script | Purpose and result |
|---|---|
| [lhdc_settings_preference_trace.js](frida/lhdc_settings_preference_trace.js) | Read-only trace of the Xiaomi Developer-options LHDC dialog: enumerates ConfigStore/controller methods and fields, records preference selection/readback calls, and observes calls to the module's persistence provider. |
| [lhdc_v5_trace.js](frida/lhdc_v5_trace.js) | Hooks exported V5 encoder APIs directly: set target/max/min, get bitrate and ABR adjustment. This avoids relying on QTI PLT entries where function pointers are resolved through dlopen/dlsym. |
| [lhdc_qti_config_trace.js](frida/lhdc_qti_config_trace.js) | Traces the QTI parser callback, codec-info parser, P7/quality word reads and the selected QTI bitrate state. |
| [lhdc_qti_setter_trace.js](frida/lhdc_qti_setter_trace.js) | Lightweight trace of the QTI config-copy setter and parser callback; records the incoming config, object+0xc8, vtable and caller. |
| [lhdc_qti_lifecycle_trace.js](frida/lhdc_qti_lifecycle_trace.js) | Expands the object trace with constructor, config-copy setter, raw getter and vtable slots. Identifies active, user and secondary config object paths. |
| [lhdc_qti_source_trace.js](frida/lhdc_qti_source_trace.js) | Traces QTI config getters and the parser's P7/bitrate-word source, separating the stored configuration from the parsed peer-derived value. |
| [lhdc_qti_user_config_trace.js](frida/lhdc_qti_user_config_trace.js) | Follows the user-request path through QTI config objects, including the saved user value at object+0x1c8 and the encoder-config callback. |
| [lhdc_qti_mutation_trace.js](frida/lhdc_qti_mutation_trace.js) | Observes peer codec-info parsing and the points where user/active configuration copies are updated. |
| [lhdc_qti_normalize_trace.js](frida/lhdc_qti_normalize_trace.js) | Observes normalization entry, both max/min clamp branches, stores and copy-back. It exposed the mismatch between the internal quality index (+4) and the old lookup thresholds. |

## Frida script: temporary in-memory patch

[lhdc_qti_zero_limit_runtime_test.js](frida/lhdc_qti_zero_limit_runtime_test.js) is the only script in this directory that deliberately modifies target code.

- Requires an ARM64 Bluetooth process and the expected QTI module size.
- Checks all eight expected original instruction words before writing anything. A mixed old/new state or any unexpected byte sequence is rejected.
- Uses Memory.patchCode to change the loaded process image only, then verifies all eight replacements.
- Hooks lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate and lhdcv5BT_set_bitrate to record indices and return statuses.
- Does not write a library file or Android partition. Restarting com.android.bluetooth or rebooting restores the original mapped code.

In the validated test, the native setters received max=7, min=0 and target=7, each returning status 0. The separate dumpsys bluetooth_manager snapshot then reported active codecSpecific1=0x8007 and QTI HIGH_900 / 900000.

## Reproduction and safety

QTI trace offsets are build-specific. Before attaching, verify the device/ROM, process architecture, library mapping and expected SHA-256. Never reuse these offsets against an unrelated library. The runtime patch script checks the process architecture, module size and all eight instruction byte sequences, but it does not calculate a full SHA-256 of the live mapped image.

A Frida process-memory experiment is not a permanent patch and is not equivalent to integrating the fix into the LSPosed APK or Magisk module. The current LSPosed APK does not contain a native helper for this patch.
