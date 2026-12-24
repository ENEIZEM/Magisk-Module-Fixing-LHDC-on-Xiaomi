**Languages**: [English](NATIVE_LIBRARY_MAP.md) | [Русский](NATIVE_LIBRARY_MAP.ru.md)

# Bluetooth library map and the native LHDC V5 path

## Research environment

- Device: Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`.
- SoC: Qualcomm SM7150; board platform `sm6150`.
- OS: Android 13 / SDK 33.
- ROM: HyperOS `V816.0.34.0.THGMIXM`.

Paths and offsets are specific to this build. Re-check files, SHA-256, ABI and code before using them on another ROM.

## Working request-processing model

~~~text
Developer options / Settings
  -> BluetoothA2dpConfigStore
  -> BluetoothA2dp.setCodecConfigPreference()
  -> Bluetooth service:
       A2dpService / A2dpCodecConfig / A2dpNativeInterface
  -> libbluetooth_qti_jni.so (JNI boundary)
  -> libbluetooth_qti.so (Qualcomm A2DP / LHDC codec integration)
  -> liblhdcv5BT_enc.so (LHDC V5 encoder API)
  -> liblhdcv5.so (LHDC V5 codec backend)
  -> encoded A2DP media packets
~~~

This is a working investigation map, not a claim that every transition has been disassembled to its exact native call site. Java/JNI delivery and the active codec configuration have been tested with runtime hooks; the native call graph still needs confirmation through import/relocation tables and function tracing.

Bluetooth Audio HIDL/AIDL interface libraries and the HCI HAL are separate: they provide audio-provider interfaces and controller transport, not LHDC V5 quality policy.

## Bluetooth HAL and interface libraries

All five files are ELF64 AArch64. Their roles were mapped to runtime paths and symbols in the system libraries.

| Repository file | Device path | Role | Effect on bitrate |
|---|---|---|---|
| `bluetooth_impl_qti.so` | `/vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so` | Qualcomm HCI HAL: HCI UART transport, firmware download, transport/power/QMI and controller connectivity. Runs in the separate `android.hardware.bluetooth@1.0-service-qti` process. | Does not select `LOW_256`, `HIGH` or a fixed LHDC bitrate. It can affect Bluetooth transport stability/throughput generally, but is not the target for fixing codec quality mapping. |
| `libbluetooth_qti_jni.so` | `/system/lib64/libbluetooth_qti_jni.so` | JNI bridge between Java Bluetooth service and native Qualcomm code. Strings/symbols include A2DP JNI operations, `setCodecConfigPreferenceNative`, `getCodecSpecific1/2/3/4`, `prepareCodecPreferences` and `A2dpNativeInterface` integration. | Passes the codec config request down. Runtime testing confirms `0x8007` reaches `A2dpNativeInterface.setCodecConfigPreference` and the JNI wrapper returns `true`. This proves the JNI call succeeded, not that 900 kbit/s was applied by the encoder or accepted by the peer. |
| `qti_audio_2_1.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so` | Generated HIDL proxy/stub for `vendor.qti.hardware.bluetooth_audio@2.1`, including Bluetooth Audio Provider interfaces. | Interface/transport layer. The examined ELF does not indicate that it calculates the target LHDC V5 bitrate. |
| `qti_audio_2_0.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.0.so` | Older generated HIDL proxy/stub for Bluetooth Audio Provider / Factory interfaces. | Interface-call compatibility and transport, not the primary LHDC V5 quality-selection algorithm. |
| `qualcomm_audio_1_0.so` | `/system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so` | Legacy HIDL interface wrappers for `com.qualcomm.qti.bluetooth_audio@1.0`. | Legacy interface/transport layer. There is no evidence that it assigns the active LHDC V5 encoder bitrate. |

### Responsibility boundary of the HAL and interface libraries

`bluetooth_impl_qti.so` sits at the HCI transport layer. The three HIDL libraries are interface proxy/stub implementations. `libbluetooth_qti_jni.so` receives and forwards the request, but runtime hooks already show that `0x8007` reaches the JNI path while the subsequent active event still reports `0x8003`.

These components provide HCI transport, Bluetooth Audio interfaces and the Java/native handoff. Runtime records show that `0x8007` reaches the JNI boundary while the active codec remains `0x8003`; the mechanism that selects the encoder target belongs below this interface layer.

## Main Qualcomm A2DP library: `libbluetooth_qti.so`

**ARM64:** `/system_ext/lib64/libbluetooth_qti.so`  
**ARM32:** `/system_ext/lib/libbluetooth_qti.so`

This library is different from the five interface/HAL files: it contains Qualcomm Bluetooth A2DP/codec integration. Strings/function names in the examined binary include:

- `A2DP_VendorAdjustCodecLhdcV5`;
- `A2dpLhdcToHalConfig`;
- `A2DP_ParseInfoLhdcV5`;
- `A2DP_VendorGetMaxBitRateLhdcV5` / `A2DP_VendorGetMinBitRateLhdcV5`;
- `lhdcv5BT_set_bitrate`, `lhdcv5BT_set_max_bitrate`, `lhdcv5BT_set_min_bitrate`, `lhdcv5BT_get_bitrate`, `lhdcv5BT_adjust_bitrate`;
- `QUALITY_LOW`, `QUALITY_MID`, `QUALITY_HIGH`, `QUALITY_ABR`, `HIGH_QUALITY`;
- limits such as `MaxTargetBitrate_400k`, `MaxTargetBitrate_500k`, `MaxTargetBitrate_900k` and additional V4/V5 compatibility caps.

Therefore, `libbluetooth_qti.so` is the central candidate for examining how Android codec config becomes vendor LHDC V5 quality mode and encoder parameters.

### Whitelist patch and runtime evidence

The active ARM64 path in the diagnostic snapshot is `/system_ext/lib64/libbluetooth_qti.so`. The diagnostic device metadata records SHA-256:

`6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`

This is the patched ARM64 library hash expected by the primary Magisk whitelist fix. The diagnostic snapshot therefore records the patched library.

However, The diagnostic logcat repeatedly reports around `22:04:16`:

`is_support_lhdc5: can not support lhdc 5.0`

The message alone does not establish that the exact predicate changed by the whitelist patch rejected the device. Its call site and relationship to capability parsing are not established. The message coexists with the patched library hash and later V5 configuration events.

## Actual LHDC encoder libraries found in `com.android.bluetooth`

The process-map capture contains two `/proc/<PID>/maps` snapshots for `com.android.bluetooth`:

- `22:04:09`, PID `25659`: `libbluetooth_qti.so`, JNI and Bluetooth Audio interface libraries are mapped; the four separate LHDC libraries are not yet visible.
- `22:04:11`, the same PID: all four files below are mapped.

This confirms dynamic loading of the LHDC libraries during the Bluetooth session/codec initialization. Their absence from an earlier process snapshot does not mean they are absent from the ROM.

| Library | Device path | Size | SHA-256 from `device.txt` | Role / dependency |
|---|---|---:|---|---|
| `liblhdcv5BT_enc.so` | `/system/lib64/liblhdcv5BT_enc.so` | 23,224 B | `e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab` | LHDC V5 BT encoder API; depends on `liblhdcv5.so`; exports bitrate-control and encoder-handle functions. |
| `liblhdcv5.so` | `/system/lib64/liblhdcv5.so` | 3,542,520 B | `63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606` | Main LHDC V5 codec/backend; contains codec processing/AR APIs. |
| `liblhdcBT_enc.so` | `/system/lib64/liblhdcBT_enc.so` | 23,264 B | `228e9f7393d528917dcdc2d49f7a4ec39571ad53ff486dcfdee78c3b33520692` | Bluetooth encoder API for earlier LHDC; depends on `liblhdc.so`. This is not the V5 API. |
| `liblhdc.so` | `/system/lib64/liblhdc.so` | 4,001,592 B | `3cdc73f296a56864e245dfca8385d2d4f9a21793d05336c754779802b984573a` | Main backend for earlier LHDC; dependency of legacy `liblhdcBT_enc.so`. This is distinct from the V5 backend `liblhdcv5.so`. |

All four encoder libraries were verified as ELF64 AArch64. Their SHA-256 values match the corresponding runtime-file hashes recorded in the diagnostic device metadata.

### Exported functions in `liblhdcv5BT_enc.so`

The binary's `.dynsym` exports the functions below. Values are ELF `st_value` (virtual addresses relative to the ELF image), **not** file offsets and **not** ready-to-use runtime process addresses.

| Symbol | ELF `st_value` | API purpose from the name |
|---|---:|---|
| `lhdcv5BT_get_handle` | `0x30a8` | Obtain encoder handle |
| `lhdcv5BT_free_handle` | `0x3020` | Release handle |
| `lhdcv5BT_get_bitrate` | `0x320c` | Read current bitrate |
| `lhdcv5BT_set_bitrate` | `0x32f4` | Set target bitrate/quality index |
| `lhdcv5BT_set_max_bitrate` | `0x349c` | Set maximum bitrate limit |
| `lhdcv5BT_set_min_bitrate` | `0x35f8` | Set minimum bitrate limit |
| `lhdcv5BT_adjust_bitrate` | `0x36dc` | Perform adaptive bitrate adjustment |
| `lhdcv5BT_init_encoder` | `0x3cf0` | Initialize encoder |
| `lhdcv5BT_encode` | `0x3f34` | Encode audio data |

This is the most concrete native-stage finding so far: the API is exported; target/max/min/adjust/get are separate operations; and the library is mapped in the Bluetooth process.

The setter requires a valid encoder handle. Its exact signature, parameter order, accepted enum and handle lifetime must be established from the matching implementation and runtime context.

### Legacy encoder API

`liblhdcBT_enc.so` separately exports `lhdcBT_set_bitrate`, `lhdcBT_set_max_bitrate`, `lhdcBT_adjust_bitrate`, `lhdcBT_get_bitrate`, `lhdcBT_init_encoder` and handle operations. This is the legacy LHDC API. For the current V5 task, trace `lhdcv5BT_*` first; consider legacy calls only if active use is demonstrated.

## What runtime logs show about the request chain

LSPosed diagnostic records show:

1. Selecting the 900-kbit/s row passes through the corrected Settings mapping: `0x8003` (the value supplied by OEM Settings for the fourth row) becomes `0x8007`.
2. `createCodecConfig()` and `BluetoothA2dp.setCodecConfigPreference()` receive `0x8007`.
3. In the Bluetooth process, `A2dpService`, `A2dpCodecConfig` and `A2dpNativeInterface` see the request with `codecSpecific1=0x8007`.
4. `A2dpNativeInterface.setCodecConfigPreference` returns `true`, and `A2dpCodecConfig` reports `isSelectable=true`.
5. The next `A2dpStateMachine.processCodecConfigEvent` still receives/retains active `codecSpecific1=0x8003`.

The Java mapping is fixed and the request reaches the native interface, but the active codec configuration does not transition to `0x8007`. A `true` return from the JNI/API wrapper is not proof that the encoder changed bitrate.

## Confirmed QTI zero-limit normalization behavior

Read-only Frida traces localized the clamp to the ARM64 `libbluetooth_qti.so` image:

- `lhdc_qti_config_trace.js` traced the parser callback, codec-info parsing and P7/quality-word reads.
- `lhdc_qti_source_trace.js` distinguished the stored configuration from the peer-derived P7 value.
- `lhdc_qti_user_config_trace.js`, `lhdc_qti_setter_trace.js` and `lhdc_qti_lifecycle_trace.js` traced user config, active objects, vtable slots and config-copy behavior.
- `lhdc_qti_mutation_trace.js` observed peer parsing and user/active config mutation.
- `lhdc_qti_normalize_trace.js` traced normalization entry, both clamp branches, stores and copy-back.

The active QTI config object uses `object+0xc8` for active codecSpecific1, `object+0x1c8` for the saved user value and `object+0x208` for a secondary config. At normalization entry the saved user value was `0x8007`, active was `0x8003`, and `x24=11` (quality index 7 plus the internal +4 offset). For a zero P7 maximum, the old lookup returned `x25=7`; comparing 11 against 7 caused QTI to write `0x8003` into the saved user config at VA `0x490944`. The normalized saved configuration was then copied to the active configuration.

Zero P7 fields mean that no min/max bound is specified. The corrected thresholds in the internal index+4 scale are:

| P7 max field | Threshold | Meaning |
|---:|---:|---|
| 0x00 | 12 | no upper cap / 1000 |
| 0x10 | 9 | max 400 |
| 0x20 | 10 | max 500 |
| 0x30 | 11 | max 900 |

| P7 min field | Threshold | Meaning on this firmware |
|---:|---:|---|
| 0x00 | 4 | no lower floor / 64 |
| 0x40 | 5 | min 128 |
| 0x80 | 7 | min 256 |
| 0xC0 | 9 | min 400 |

### Eight ARM64 instruction replacements

The following bytes are for the exact QTI ELF with SHA-256 `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`. In this ELF, the PT_LOAD segment covering the target range has matching p_offset and p_vaddr, so these VA values also equal file offsets. This is specific to this ELF and must not be generalized.

| ELF VA / file offset | Old bytes | New bytes | Purpose |
|---:|---|---|---|
| 0x4908f8 | `e9 a0 80 52` | `89 21 81 52` | max table low half |
| 0x4908fc | `c9 e0 a0 72` | `49 61 a1 72` | max table high half |
| 0x49090c | `19 09 00 12` | `19 0d 00 12` | max lookup mask: 7 → 15 |
| 0x490918 | `08 09 40 92` | `08 0d 40 92` | max clamp mask: 7 → 15 |
| 0x490954 | `09 20 80 52` | `89 a0 80 52` | min table low half |
| 0x490958 | `69 a0 a0 72` | `e9 20 a1 72` | min table high half |
| 0x490968 | `19 09 00 12` | `19 0d 00 12` | min lookup mask: 7 → 15 |
| 0x490974 | `08 09 40 92` | `08 0d 40 92` | min clamp mask: 7 → 15 |

### Stock versus whitelist-patched QTI binary

The private research repository contains stock ARM64 `libbluetooth_qti.so` and `qti64_patched.so` comparison copies. A bytewise comparison found that they have the same size (6,980,240 bytes) and differ in exactly four bytes at `0x48E228–0x48E22B`, the existing whitelist patch. All eight zero-limit instruction sites are byte-identical in the stock and whitelist-patched copies.

Therefore, the original bytes and known offsets for the zero-limit correction are present in both comparison ELF files. However, the runtime Frida test was run only on the already whitelist-patched library; stock-runtime behavior has not been tested.

Calculated offline output hashes after applying the eight replacements:

| Variant | SHA-256 after zero-limit patch | Status |
|---|---|---|
| stock + zero-limit patch | `152e6f8365e6d5d64a67e510a677f187385340a46af2ba988f67bf8143a2779b` | Calculated from stock sample; not installed or runtime-tested |
| whitelist patch + zero-limit patch | `6bdf15cd260af4485c036e043ac89e1347373fd7882b1ff0e91e2392bc5a5727` | Offline candidate; not installed or runtime-tested |

### Runtime evidence and limits

`lhdc_qti_zero_limit_runtime_test.js` checks the ARM64 process, expected QTI module size `0x7d4000`, and all eight original instruction words before writing. It refuses unexpected or mixed byte states, uses Frida `Memory.patchCode`, and verifies all eight replacements. It changes only the loaded process image; it does not write a library file or Android partition. Restarting `com.android.bluetooth` or rebooting restores the original mapped code.

After the patch, encoder hooks recorded `set_max_bitrate(index=7)`, `set_min_bitrate(index=0)` and `set_bitrate(index=7)`; all three returned status 0. A separate Bluetooth dump then reported active `codecSpecific1=0x8007`, `HIGH_900`, `900000` and playback active.

The active runtime test used the whitelist-patched ARM64 library. The stock+patch candidate has not been installed or tested. No ARM32 zero-limit patch has been developed or validated. The 48-kHz backend table in `liblhdcv5.so` was not modified; it already contains 900 and 1000.

## Interpretation limits and integration boundary

- The active configuration and QTI-reported state agree on HIGH_900 / 900000 after the Frida test. A separate post-patch HCI/RTP packet-throughput measurement has not yet been made.
- The 1-Mbit/s mode has not been tested.
- The current LSPosed APK contains Java mapping and diagnostic hooks; it does not contain a native/JNI helper and does not apply the eight-instruction patch.
- Integrating the correction in LSPosed would require a helper inside `com.android.bluetooth` that waits until the exact QTI library is loaded and applies the patch before the normalizer is first called. It must validate build identity/SHA, ABI and all instruction bytes, handle page protections and instruction-cache synchronization, verify the result, be idempotent and fail closed.
- The base Magisk package still provides three prerequisites: Xiaomi feature flag, Qualcomm LHDC V5 whitelist and QTI A2DP audio-policy routing. LSPosed does not replace these. Its future process-memory patch would modify eight code sites distinct from the Magisk whitelist change at `0x48E228`.
- `isSelectable=true` and JNI return `true` do not independently prove a bitrate.
- ELF VA, file offset and process runtime address are distinct concepts; runtime address depends on load bias/ASLR.
- Do not modify the backend `g_bitrate_table_48k`: it already includes 900 and 1000.

See the [native bitrate investigation](NATIVE_BITRATE_INVESTIGATION.md), [Frida tools README](../tools/README.md) and [log findings](LOG_FINDINGS.md).

## Interpretation limits

- `isSelectable=true` is an Android capability check, not confirmation that a specific encoder bitrate became active.
- A `true` JNI/API return confirms the wrapper call result, not a change to the active codec configuration or encoder rate.
- `codecSpecific1` is a codec-configuration field; it is not a standalone bitrate measurement.
- ELF `st_value` is a virtual address in the ELF image, not a file offset or process absolute address. Runtime resolution depends on load bias and ASLR.
- HCI/AudioFlinger dumps and quality labels do not replace encoder bitrate readback.
## Related material

- [Log findings](LOG_FINDINGS.md)
- [Settings/Smali/ARSC mapping report](RESEARCH.md)
- [LSPosed runtime diagnostics](LSPOSED_RUNTIME_DIAGNOSTICS.md)
- Main Magisk and LSPosed sources: [Magisk-Module-Fixing-LHDC-on-Xiaomi](https://github.com/ENEIZEM/Magisk-Module-Fixing-LHDC-on-Xiaomi)

## Additional static QTI ELF findings (build-specific and provisional)

The analyzed ARM64 QTI ELF with device SHA-256 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 contains V5 encoder API strings and dynamically resolves encoder functions through dlopen/dlsym. Therefore, the absence of an ordinary static PLT relocation for lhdcv5BT_* does not mean QTI never calls the encoder; PLT-only observation can miss these calls.

Preliminary manual ARM64 code annotation identified the following candidates in the QTI function-pointer table (offsets relative to that table's base, not file offsets):

| Offset | Candidate API |
|---:|---|
| +0x2D0 | lhdcv5BT_get_bitrate |
| +0x2D8 | lhdcv5BT_set_bitrate |
| +0x2E0 | lhdcv5BT_set_max_bitrate |
| +0x2E8 | lhdcv5BT_set_min_bitrate |
| +0x300 | lhdcv5BT_init_encoder |

The inspected encoder-configuration sequence appears to pass the target during initialization, then set max/min and set the target again. Candidate configuration-structure fields are +0x1C (target), +0x24 (max) and +0x28 (min). A separate global structure has provisional candidates +0x274 (target), +0x27C and +0x280 (other bitrate indices), +0x258 (encoder state). A getter call site lies around ELF VA 0x493620–0x493760 and is associated with the diagnostic format string “LHDC transmission bitrate (Kbps) : %d”.

**All offsets above are provisional results of manual static disassembly of one exact ELF, not confirmed ABI/source declarations or runtime hook results.** They depend on the exact QTI build, must not be used as patch offsets, and require re-validation against SHA-256, function boundaries, data flow and runtime call arguments. ELF VA, file offset and runtime address are distinct; runtime addresses also depend on load bias/ASLR.

Use [tools/inspect_elf.py](../tools/inspect_elf.py) to reproduce section/symbol/string/relocation inspection; use external llvm-objdump for AArch64 instructions. These tools do not modify binaries.

## Backend bitrate lookup table (48 kHz)

The exact backend ELF /system/lib64/liblhdcv5.so (device SHA-256 63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606) contains the statically extracted symbol g_bitrate_table_48k. Its uint32 values by zero-based index are:

| Index | Table value |
|---:|---:|
| 0 | 64 |
| 1 | 128 |
| 2 | 192 |
| 3 | 256 |
| 4 | 320 |
| 5 | 400 |
| 6 | 500 |
| 7 | 900 |
| 8 | 1000 |
| 9 | 2000 |

This is an internal 48-kHz backend lookup table, not a standalone stream measurement. The 256 and 320 values agree with separate runtime dumps reporting LOW_256 / LOW_320. The table does not prove that every quality enum in every encoder build uses identical indices.

The array can now be re-extracted with [tools/extract_elf_tables.py](../tools/extract_elf_tables.py). Verify the input ELF SHA-256; do not carry the table over to a different library version.
