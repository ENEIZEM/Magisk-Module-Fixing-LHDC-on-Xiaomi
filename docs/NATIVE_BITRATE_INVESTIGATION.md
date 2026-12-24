**Languages**: [English summary](NATIVE_BITRATE_INVESTIGATION.md) | [Русский detailed report](NATIVE_BITRATE_INVESTIGATION.ru.md)

# Native LHDC V5 bitrate investigation

## 1. Scope and verified platform

- Device: Xiaomi Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`.
- SoC / board: Qualcomm SM7150 / sm6150.
- OS: Android 13 / SDK 33; HyperOS `V816.0.34.0.THGMIXM`.
- Bluetooth path: A2DP, LHDC V5 software encoder.
- Peer: headphones supporting LHDC V5 and up to 1 Mbps on this codec.

All binary offsets and runtime observations in this report are specific to this build. Do not transfer them to another ROM without re-identifying the exact ELF, ABI, SHA-256, load bias and code bytes.

## 2. Current result and evidence boundary

The Settings-to-codec forward mapping is runtime-verified. A separate Frida in-memory test corrected the QTI zero-limit normalization on the already whitelist-patched ARM64 library. After selecting 900 kbit/s:

- encoder setters received max index 7, min index 0 and target index 7; each returned status 0;
- active Android A2DP configuration became `codecSpecific1=0x8007`;
- QTI reported `HIGH_900` and `900000` Kbps-field units.

This confirms that the corrected native normalization no longer clamps the 900 request back to index 3. It does **not** yet provide an independent measurement of the post-patch HCI/RTP media-stream throughput. The V5 encoder getter was not hooked in the same Frida session, and 1-Mbit/s mode has not been tested.

The Frida modification changed only the loaded process memory. It did not modify the library file or Android partitions. Restarting `com.android.bluetooth` or rebooting restores the original code. The current LSPosed APK does not contain this native patch.

## 3. OEM Settings mapping

The system APK `/system_ext/priv-app/Settings/Settings.apk` has SHA-256:

`74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1`.

In MT Manager, `classes2.dex` was examined with DEX Editor+; relevant classes were:

- `BluetoothLHDCAudioQualityPreferenceController`;
- `BluetoothA2dpConfigStore`.

The preference controller calls `findIndexOfValue()`, which returns the selected row position (0–4), then ORs the position with `0x8000`. It does not use the numeric `entryValues` value as the LHDC quality index. `BluetoothA2dpConfigStore` stores and forwards the value unchanged.

The correct forward mapping for this ROM is:

| Menu row | LHDC quality index | `codecSpecific1` |
|---|---:|---:|
| 256 kbit/s | 3 | `0x8003` |
| 400 kbit/s | 5 | `0x8005` |
| 500/560 kbit/s | 6 | `0x8006` |
| 900 kbit/s | 7 | `0x8007` |
| Auto | 9 | `0x8009` |

The visible second row is created programmatically with resource argument `0x190` (400). The resource array `bluetooth_a2dp_codec_lhdc_playback_quality_titles` contains 320 for that position, but it does not supply the controller's actual visible label. `resources.arsc` was inspected with MT Manager's standard ARSC Editor, not ARSC Editor+.

The reverse reader `getCurrentA2dpSettingIndex()` appears to clamp indexes above 4 to the final row. An LSPosed hook for the reader was attempted, but was not found in the target Settings controller hierarchy. Therefore the forward mapping is confirmed; reverse visual readback is not runtime-verified. The two directions are one conceptual Settings-mapping feature, not two independently confirmed features.

Settings.apk was not edited, resigned or installed.

## 4. Native components and library roles

The working request path is:

```text
Settings preference
  -> BluetoothA2dpConfigStore
  -> BluetoothA2dp.setCodecConfigPreference()
  -> A2dpService / A2dpCodecConfig / A2dpNativeInterface
  -> libbluetooth_qti_jni.so
  -> libbluetooth_qti.so
  -> liblhdcv5BT_enc.so
  -> liblhdcv5.so
  -> encoded A2DP media packets
```

This is an investigation map, not a fully disassembled call graph for every transition.

Important runtime paths:

| Library | Runtime path | Role |
|---|---|---|
| QTI A2DP stack | `/system_ext/lib64/libbluetooth_qti.so` | Peer capability parsing, codec config normalization and calls into the V5 encoder API |
| QTI JNI bridge | `/system/lib64/libbluetooth_qti_jni.so` | Java/native codec preference handoff |
| V5 encoder API | `/system/lib64/liblhdcv5BT_enc.so` | Handle, target/max/min setters, bitrate readback and ABR adjustment |
| V5 backend | `/system/lib64/liblhdcv5.so` | LHDC V5 codec implementation and bitrate lookup tables |
| Legacy encoder pair | `/system/lib64/liblhdcBT_enc.so`, `/system/lib64/liblhdc.so` | Older LHDC API/backend; not the active V5 path |
| QTI HCI HAL | `/vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so` | Controller transport and firmware; not the LHDC bitrate policy |

The exact device SHA-256 values for the encoder libraries are recorded in [the native library map](NATIVE_LIBRARY_MAP.md). The two V5 files have SHA-256:

- `liblhdcv5BT_enc.so`: `e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab`;
- `liblhdcv5.so`: `63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606`.

All four analyzed encoder ELF hashes match the corresponding device hashes in the diagnostic metadata. ELF virtual addresses (`st_value`), file offsets and runtime addresses are different address spaces; runtime addresses depend on load bias and ASLR.

## 5. V5 encoder API exports

The analyzed `liblhdcv5BT_enc.so` exports these symbols. Values are ELF virtual addresses (`st_value`), not file offsets or absolute runtime addresses.

| Export | ELF VA | Purpose |
|---|---:|---|
| `lhdcv5BT_get_handle` | `0x30a8` | Obtain encoder handle |
| `lhdcv5BT_free_handle` | `0x3020` | Release handle |
| `lhdcv5BT_get_bitrate` | `0x320c` | Read current bitrate |
| `lhdcv5BT_set_bitrate` | `0x32f4` | Set current target index |
| `lhdcv5BT_set_max_bitrate` | `0x349c` | Set maximum bitrate limit |
| `lhdcv5BT_set_min_bitrate` | `0x35f8` | Set minimum bitrate limit |
| `lhdcv5BT_adjust_bitrate` | `0x36dc` | Adaptive bitrate adjustment |
| `lhdcv5BT_init_encoder` | `0x3cf0` | Initialize encoder |
| `lhdcv5BT_encode` | `0x3f34` | Encode PCM |

The QTI library resolves some V5 APIs dynamically through `dlopen/dlsym`. Absence of ordinary PLT relocations does not prove that the APIs are unused; direct entry-point hooks on the encoder exports observe those calls.

The 48-kHz backend lookup table `g_bitrate_table_48k` contains:

| Index | Nominal table value (kbit/s) |
|---:|---:|
| 0–8 | 64, 128, 192, 256, 320, 400, 500, 900, 1000 |
| 9 | 2000 |

This table already contains 900 and 1000; it was not modified.

## 6. Peer P7 fields and the normalization defect

The captured LHDC V5 peer capability response contains P7 `0x06`, with no explicit upper or lower bitrate bound. On this firmware:

| P7 max bits | Meaning |
|---:|---|
| `0x00` | no upper cap (up to index 8 / 1000 kbit/s) |
| `0x10` | max 400 kbit/s |
| `0x20` | max 500 kbit/s |
| `0x30` | max 900 kbit/s |

| P7 min bits | Meaning |
|---:|---|
| `0x00` | no lower floor (index 0 / 64 kbit/s) |
| `0x40` | min 128 kbit/s on this firmware |
| `0x80` | min 256 kbit/s |
| `0xC0` | min 400 kbit/s |

Do not substitute newer AOSP mapping for the `0x40` min field: the value used here is based on this ROM's QTI/encoder table and reference behavior.

The native QTI normalizer stores its internal quality values with an offset of `+4`. For a requested quality index 7, `x24=11`. The old P7 lookup thresholds were in the plain index scale, but compared directly against the offset value. With max=0, the old lookup returned `x25=7`; the comparison `11 > 7` clamped the saved user config to `0x8003` / index 3 before it was copied to the active config.

Read-only runtime tracing identified these config fields in the active QTI object:

- `object+0xc8`: active `codecSpecific1`;
- `object+0x1c8`: saved user `codecSpecific1`;
- `object+0x208`: secondary config.

At normalization entry, saved user config was `0x8007` while active config was `0x8003`. The max clamp wrote `0x8003` at QTI ELF VA `0x490944`; afterwards the normalized saved value was copied to active config.

The corrected thresholds in the internal index+4 scale are:

| Field | P7 bits | Corrected threshold |
|---|---:|---:|
| Max | `0x00` | 12 — no upper cap |
| Max | `0x10` | 9 — max 400 |
| Max | `0x20` | 10 — max 500 |
| Max | `0x30` | 11 — max 900 |
| Min | `0x00` | 4 — no lower floor |
| Min | `0x40` | 5 — min 128 on this firmware |
| Min | `0x80` | 7 — min 256 |
| Min | `0xC0` | 9 — min 400 |

## 7. Eight ARM64 instruction sites and stock/patched comparison

The zero-limit correction changes eight instructions in the exact ARM64 QTI ELF:

| ELF VA / file offset in this ELF | Old bytes | New bytes |
|---:|---|---|
| `0x4908f8` | `e9 a0 80 52` | `89 21 81 52` |
| `0x4908fc` | `c9 e0 a0 72` | `49 61 a1 72` |
| `0x49090c` | `19 09 00 12` | `19 0d 00 12` |
| `0x490918` | `08 09 40 92` | `08 0d 40 92` |
| `0x490954` | `09 20 80 52` | `89 a0 80 52` |
| `0x490958` | `69 a0 a0 72` | `e9 20 a1 72` |
| `0x490968` | `19 09 00 12` | `19 0d 00 12` |
| `0x490974` | `08 09 40 92` | `08 0d 40 92` |

For this exact ELF, the PT_LOAD segment covering the range has matching `p_offset` and `p_vaddr`, so these virtual-address values also match file offsets. This is a property of this ELF only.

The private research repository contains stock ARM64 `libbluetooth_qti.so` and whitelist-patched `qti64_patched.so` comparison copies:

- stock SHA-256: `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734`;
- whitelist-patched SHA-256: `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`;
- both are 6,980,240 bytes;
- the files differ in exactly four bytes at `0x48E228–0x48E22B`, the existing whitelist patch;
- all eight zero-limit instruction sites are byte-identical in both copies.

Therefore, the whitelist patch did not shift or modify the zero-limit instruction sites. However, the runtime Frida test was run only on the already whitelist-patched library. The stock runtime variant was not tested.

Calculated offline candidate hashes after applying the eight zero-limit replacements:

| Variant | SHA-256 after zero-limit patch | Status |
|---|---|---|
| stock + zero-limit patch | `152e6f8365e6d5d64a67e510a677f187385340a46af2ba988f67bf8143a2779b` | Calculated; not installed or runtime-tested |
| whitelist patch + zero-limit patch | `6bdf15cd260af4485c036e043ac89e1347373fd7882b1ff0e91e2392bc5a5727` | Offline candidate; not installed or runtime-tested |

No proprietary vendor binaries are stored in the repository.

## 8. Frida instrumentation and what each trace established

The tools directory contains the nine scripts below. Exact links and reproduction notes are in [tools/README.md](../tools/README.md).

- [`lhdc_v5_trace.js`](../tools/frida/lhdc_v5_trace.js): attaches to exported V5 encoder functions and records target/max/min setter arguments, statuses, getter output, ABR queue length and caller stack. It avoids missing calls resolved dynamically through `dlopen/dlsym`.
- [`lhdc_qti_config_trace.js`](../tools/frida/lhdc_qti_config_trace.js): traces QTI parser callbacks, codec-info parsing, peer P7/quality-word reads and selected QTI bitrate state.
- [`lhdc_qti_setter_trace.js`](../tools/frida/lhdc_qti_setter_trace.js): lightweight trace of the config-copy setter and parser callback; records incoming config, active object field, vtable and caller.
- [`lhdc_qti_lifecycle_trace.js`](../tools/frida/lhdc_qti_lifecycle_trace.js): traces constructor, config setter/getter and vtable slots; distinguishes active, saved-user and secondary config paths.
- [`lhdc_qti_source_trace.js`](../tools/frida/lhdc_qti_source_trace.js): follows config getters and the source of peer P7 fields, separating stored user config from parsed peer data.
- [`lhdc_qti_user_config_trace.js`](../tools/frida/lhdc_qti_user_config_trace.js): follows the saved user configuration path, including `object+0x1c8`, into the encoder-config callback.
- [`lhdc_qti_mutation_trace.js`](../tools/frida/lhdc_qti_mutation_trace.js): observes peer codec-info parsing and user/active config mutations.
- [`lhdc_qti_normalize_trace.js`](../tools/frida/lhdc_qti_normalize_trace.js): observes normalizer entry, max/min lookup and clamp branches, stores and copy-back; this exposed the missing internal +4 offset in the old lookup thresholds.
- [`lhdc_qti_zero_limit_runtime_test.js`](../tools/frida/lhdc_qti_zero_limit_runtime_test.js): the only write-capable script. It checks all eight original instruction words, performs the temporary in-memory patch, verifies all replacements, then hooks max/min/target setters.

The tracing scripts are read-only. The zero-limit runtime test changes only the loaded process image; it does not write a library file or Android partition. It checks the expected ARM64 process/module size and instruction bytes, but does not calculate the full SHA-256 of the live mapped image.

## 9. Runtime verification after the in-memory patch

The runtime test completed all prechecks and patch verification. During playback and after selecting 900, it recorded:

| Encoder API | Index | Return status |
|---|---:|---:|
| `lhdcv5BT_set_max_bitrate` | 7 | 0 |
| `lhdcv5BT_set_min_bitrate` | 0 | 0 |
| `lhdcv5BT_set_bitrate` | 7 | 0 |

A separate `dumpsys bluetooth_manager` snapshot then reported:

- `Current Codec: LHDC V5`;
- active `mCodecSpecific1=32775` (`0x8007`);
- `mIsPlaying: true`;
- `LHDC quality mode: HIGH_900`;
- `LHDC transmission bitrate: 900000`.

A2DP history recorded codec config `0x8007` at 12:58:08.298, audio STOPPED at 12:58:08.554 and STARTED at 12:58:09.433 (about 879 ms between state changes). This is consistent with a short audio reconfiguration, but the cause of the interruption is not established.

**Confirmed:** corrected normalization passed target index 7 to the V5 encoder API, the setter returned status 0, Android active codec config became `0x8007`, and QTI reported `HIGH_900 / 900000`.

**Not yet confirmed:** independent post-patch HCI/RTP media-stream throughput, getter readback in the same session, stock-library runtime behavior, and 1-Mbit/s operation.

## 10. Integration boundary: Magisk and LSPosed

The base Magisk ZIP performs three independent system integration fixes:

1. Xiaomi `support_lhdc` feature flag overlay.
2. Qualcomm LHDC V5 whitelist fix for ARM32 and ARM64 `libbluetooth_qti.so`.
3. QTI A2DP audio-policy routing correction.

The installer does not blindly replace the library with an arbitrary prebuilt file. It validates the full SHA-256, applies the known fixed-offset patch only to the exact stock binary, and verifies the resulting SHA-256. Unknown binaries are rejected. This is hash-guarded fixed-offset patching, not instruction-pattern scanning.

The optional LSPosed APK currently handles the Settings mapping and has diagnostic hooks. It does **not** contain the native zero-limit patch. A pure Java/Xposed hook cannot patch arbitrary native C/C++ instructions. Integrating the new correction into LSPosed is technically possible only with a native/JNI helper loaded in `com.android.bluetooth`. Such a helper must:

- detect the exact QTI library after it is loaded;
- patch before the normalizer is first called;
- verify device/build, ABI and exact source SHA/build identity;
- check all eight original instruction words before writing and all eight new words after writing;
- change code-page permissions safely, synchronize the instruction cache and restore permissions;
- be idempotent and fail closed on any mismatch or partial state.

The existing Magisk whitelist patch at `0x48E228` is separate from the eight zero-limit sites, so both fixes can coexist in the same library. The zero-limit runtime test was performed on the already whitelist-patched ARM64 library. The stock comparison confirms matching patch-site bytes, but stock runtime behavior still needs separate validation.

Do not alter the backend `g_bitrate_table_48k` to force 900: it already contains indexes 7 and 8 for 900 and 1000 kbit/s. Do not replace every target index 3 with 7; that would break normal 256-kbit/s selection and could affect Auto/ABR.

## 11. Related material

- [Native library map](NATIVE_LIBRARY_MAP.md)
- [Log findings](LOG_FINDINGS.md)
- [LSPosed runtime diagnostics](LSPOSED_RUNTIME_DIAGNOSTICS.md)
- [Developer notes](DEVELOPER.md)
- [Frida tools index](../tools/README.md)
- Private binary/capture research repository: [ENEIZEM/lhdc](https://github.com/ENEIZEM/lhdc)

Raw HCI captures, Bluetooth identifiers and proprietary vendor ELF files are not included in the public repository.
