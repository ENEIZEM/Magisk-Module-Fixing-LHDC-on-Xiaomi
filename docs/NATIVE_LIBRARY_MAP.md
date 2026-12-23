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

## Five libraries examined in `lhdc-bins/`

All five files are ELF64 AArch64. The analyzed copies are stored in the private research repository `ENEIZEM/lhdc/lhdc-bins/`.

| Repository file | Device path | Role | Effect on bitrate |
|---|---|---|---|
| `bluetooth_impl_qti.so` | `/vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so` | Qualcomm HCI HAL: HCI UART transport, firmware download, transport/power/QMI and controller connectivity. Runs in the separate `android.hardware.bluetooth@1.0-service-qti` process. | Does not select `LOW_256`, `HIGH` or a fixed LHDC bitrate. It can affect Bluetooth transport stability/throughput generally, but is not the target for fixing codec quality mapping. |
| `libbluetooth_qti_jni.so` | `/system/lib64/libbluetooth_qti_jni.so` | JNI bridge between Java Bluetooth service and native Qualcomm code. Strings/symbols include A2DP JNI operations, `setCodecConfigPreferenceNative`, `getCodecSpecific1/2/3/4`, `prepareCodecPreferences` and `A2dpNativeInterface` integration. | Passes the codec config request down. Runtime testing confirms `0x8007` reaches `A2dpNativeInterface.setCodecConfigPreference` and the JNI wrapper returns `true`. This proves the JNI call succeeded, not that 900 kbit/s was applied by the encoder or accepted by the peer. |
| `qti_audio_2_1.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so` | Generated HIDL proxy/stub for `vendor.qti.hardware.bluetooth_audio@2.1`, including Bluetooth Audio Provider interfaces. | Interface/transport layer. The examined ELF does not indicate that it calculates the target LHDC V5 bitrate. |
| `qti_audio_2_0.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.0.so` | Older generated HIDL proxy/stub for Bluetooth Audio Provider / Factory interfaces. | Interface-call compatibility and transport, not the primary LHDC V5 quality-selection algorithm. |
| `qualcomm_audio_1_0.so` | `/system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so` | Legacy HIDL interface wrappers for `com.qualcomm.qti.bluetooth_audio@1.0`. | Legacy interface/transport layer. There is no evidence that it assigns the active LHDC V5 encoder bitrate. |

### Why these five are not the right 900-kbit/s patch targets

`bluetooth_impl_qti.so` sits at the HCI transport layer. The three HIDL libraries are interface proxy/stub implementations. `libbluetooth_qti_jni.so` receives and forwards the request, but runtime hooks already show that `0x8007` reaches the JNI path while the subsequent active event still reports `0x8003`.

Changing the HCI HAL, HIDL wrappers or the already-passed Java/JNI stage again would not explain the return to `0x8003`. The next investigation belongs below JNI: in the Qualcomm A2DP codec adapter and encoder API.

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

### Existing whitelist patch

The active ARM64 path in the diagnostic snapshot is `/system_ext/lib64/libbluetooth_qti.so`. `lhdc-v5-diag/device.txt` records SHA-256:

`6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`

This is the patched ARM64 library hash expected by the primary Magisk whitelist fix. The diagnostic snapshot therefore records the patched library.

However, `lhdc-v5-diag/logcat.txt` repeatedly reports around `22:04:16`:

`is_support_lhdc5: can not support lhdc 5.0`

Do not automatically treat this as proof that the exact predicate changed by the known whitelist patch rejected the device. Locate the call site for this message and determine whether it is a separate capability/parser check. Its appearance while the patched SHA is active is a discrepancy that requires investigation.

## Actual LHDC encoder libraries found in `com.android.bluetooth`

`lhdc-v5-diag/maps.log` contains two `/proc/<PID>/maps` snapshots for `com.android.bluetooth`:

- `22:04:09`, PID `25659`: `libbluetooth_qti.so`, JNI and Bluetooth Audio interface libraries are mapped; the four separate LHDC libraries are not yet visible.
- `22:04:11`, the same PID: all four files below are mapped.

This confirms dynamic loading of the LHDC libraries during the Bluetooth session/codec initialization. Their absence from an earlier process snapshot does not mean they are absent from the ROM.

| Library | Device path | Size | SHA-256 from `device.txt` | Role / dependency |
|---|---|---:|---|---|
| `liblhdcv5BT_enc.so` | `/system/lib64/liblhdcv5BT_enc.so` | 23,224 B | `e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab` | LHDC V5 BT encoder API; depends on `liblhdcv5.so`; exports bitrate-control and encoder-handle functions. |
| `liblhdcv5.so` | `/system/lib64/liblhdcv5.so` | 3,542,520 B | `63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606` | Main LHDC V5 codec/backend; contains codec processing/AR APIs. |
| `liblhdcBT_enc.so` | `/system/lib64/liblhdcBT_enc.so` | 23,264 B | `228e9f7393d528917dcdc2d49f7a4ec39571ad53ff486dcfdee78c3b33520692` | Bluetooth encoder API for earlier LHDC; depends on `liblhdc.so`. This is not the V5 API. |
| `liblhdc.so` | `/system/lib64/liblhdc.so` | 4,001,592 B | `3cdc73f296a56864e245dfca8385d2d4f9a21793d05336c754779802b984573a` | Main backend for earlier LHDC; dependency of legacy `liblhdcBT_enc.so`. Do not confuse it with `liblhdcv5.so`. |

All four files in `lhdc-analysis/` were verified as ELF64 AArch64. SHA-256 values computed from the repository binaries match the hashes in `lhdc-v5-diag/device.txt`.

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

An exported setter must not be called from an arbitrary context. First establish its exact signature, parameter order, accepted enum and lifetime of a valid encoder handle. Do not use a guessed or fabricated pointer.

### Legacy encoder API

`liblhdcBT_enc.so` separately exports `lhdcBT_set_bitrate`, `lhdcBT_set_max_bitrate`, `lhdcBT_adjust_bitrate`, `lhdcBT_get_bitrate`, `lhdcBT_init_encoder` and handle operations. This is the legacy LHDC API. For the current V5 task, trace `lhdcv5BT_*` first; consider legacy calls only if active use is demonstrated.

## What runtime logs show about the request chain

LSPosed diagnostic records from 2026-12-23 show:

1. Selecting the 900-kbit/s row passes through the corrected Settings mapping: `0x8003` (the value supplied by OEM Settings for the fourth row) becomes `0x8007`.
2. `createCodecConfig()` and `BluetoothA2dp.setCodecConfigPreference()` receive `0x8007`.
3. In the Bluetooth process, `A2dpService`, `A2dpCodecConfig` and `A2dpNativeInterface` see the request with `codecSpecific1=0x8007`.
4. `A2dpNativeInterface.setCodecConfigPreference` returns `true`, and `A2dpCodecConfig` reports `isSelectable=true`.
5. The next `A2dpStateMachine.processCodecConfigEvent` still receives/retains active `codecSpecific1=0x8003`.

The Java mapping is fixed and the request reaches the native interface, but the active codec configuration does not transition to `0x8007`. A `true` return from the JNI/API wrapper is not proof that the encoder changed bitrate.

## Most promising direction

Prioritize the following native investigation:

1. Inspect `libbluetooth_qti.so` relocation/import tables to locate calls to `lhdcv5BT_set_bitrate`, `lhdcv5BT_set_max_bitrate`, `lhdcv5BT_set_min_bitrate`, `lhdcv5BT_adjust_bitrate` and `lhdcv5BT_get_bitrate`.
2. Correlate those calls with `A2DP_VendorAdjustCodecLhdcV5` and `A2dpLhdcToHalConfig`: determine which incoming `codecSpecific1`, quality mode and min/max limits are passed to the encoder.
3. With native instrumentation, record arguments, return values, handle and call order around the 900-kbit/s selection. Compare this with the 256-kbit/s case.
4. Analyze ABR separately. Earlier logcat captures contained `final quality mode(0x08) = ABR`, `lhdcv5BT_set_max_bitrate: Update Max target bitrate(HIGH)` and `lhdcv5BT_set_bitrate: Update target bitrate(LOW4)`. This confirms that max cap and current target are separate parameters. The exact fixed-kbit/s mapping of `LOW4` in this build is not established.
5. Only after establishing signatures, enums and valid encoder-handle lifetime should a native hook or systemless binary patch be considered. A Java-only LSPosed hook does not intercept arbitrary C/C++ API calls.

`libbluetooth_qti.so` is the primary candidate for investigating conversion logic; `liblhdcv5BT_enc.so` is the most promising confirmed observation/control point for the real V5 encoder API; `liblhdcv5.so` is its linked backend. The HCI HAL and HIDL wrapper libraries are not priority targets.

## Do not

- Treat a Settings selection, `isSelectable=true` or JNI `result=true` as proof of the active bitrate.
- Fake the UI/dumpsys callback with 900; this does not change the stream.
- Change `codecSpecific2/3/4`, codec priority or arbitrary config fields.
- Disable or force Bluetooth offload with properties. A previous `persist.bluetooth.a2dp_offload.disabled=true` test broke routing and did not fix the bitrate.
- Treat ELF `st_value` as a file offset. Account for ABI, build hash, relocations and ASLR.
- Publish proprietary Qualcomm binaries; paths, hashes, sizes and analysis findings are enough for documentation.

## Related material

- [Log findings](LOG_FINDINGS.md)
- [Settings/Smali/ARSC mapping report](RESEARCH.md)
- [LSPosed runtime diagnostics](LSPOSED_RUNTIME_DIAGNOSTICS.md)
- Research binaries and diagnostic captures: [ENEIZEM/lhdc](https://github.com/ENEIZEM/lhdc)
- Main Magisk and LSPosed sources: [Magisk-Module-Fixing-LHDC-on-Xiaomi](https://github.com/ENEIZEM/Magisk-Module-Fixing-LHDC-on-Xiaomi)
