**Languages**: [English](DEVELOPER.md) | [Русский](DEVELOPER.ru.md)

# Developer notes

## Tested target

| Property | Tested value |
|---|---|
| Product | Redmi Note 12 Pro 4G |
| Model | 2209116AG |
| Codename | sweet |
| SoC | Qualcomm SM7150 |
| Board platform | sm6150 |
| Android / SDK | Android 13 / 33 |
| ROM build | V816.0.34.0.THGMIXM |
| Headphones | LHDC V5, support up to 1 Mbps |

Do not port by changing the device-name check alone. For any other ROM, re-identify all Bluetooth libraries, policy files, HALs, VINTF registrations, SELinux contexts and build hashes.

## Repository layout

- `README.md`, `README.ru.md`: bilingual user documentation.
- `magisk-module/module.prop`: Magisk module ID, version, authors and updateJson URL.
- `magisk-module/customize.sh`: exact target guards; source/patched SHA-256 checks; feature-flag overlay; QTI audio-policy transformation; XML structure validation; SELinux context and permissions. It does not inspect or disable other module IDs.
- `magisk-module/system/system_ext/lib` and `lib64`: destinations for patched ARM32 and ARM64 `libbluetooth_qti.so`. Proprietary libraries are not stored in the source tree.
- `magisk-module/META-INF`: Magisk recovery installer entrypoint.
- `magisk-module/README.txt`, `magisk-module/SHA256SUMS.txt`: package-local notes and patched library hashes.
- `tools/patch_whitelist.py`: fixed-build, SHA-256-guarded instruction patcher.
- `tools/build_module.py`: Magisk ZIP builder from original phone libraries.
- `docs/RESEARCH.md`: verified technical findings, diagnostic commands and bitrate status.
- `docs/PORTING.md`: checklist for analysing another device.

The generated `system/vendor/etc/audio/audio_policy_configuration.xml` is created by `customize.sh` on the phone from that ROM's active XML. It is not a universal static policy file.

## Fix 1: Xiaomi feature flag

The original `/product/etc/device_features/sweet.xml` contained:

```xml
<bool name="support_lhdc">false</bool>
```

There was no `support_lhdc_offload` entry. The module changes only `support_lhdc` to `true` systemlessly. This feature flag is necessary on the tested ROM but is not sufficient by itself.

## Fix 2: Qualcomm LHDC V5 whitelist

The headset advertised LHDC V5 in addition to SBC and AAC. The Qualcomm Bluetooth library contained `is_support_lhdc5()`, which checked `ro.product.device` against a fixed allowlist that did not include `sweet`. The patch changes the result of that device check; it does not add an encoder or implement LHDC.

### Binary changes

| ABI | Overlay path | File offset | Instruction change | Original SHA-256 | Patched SHA-256 |
|---|---|---:|---|---|---|
| ARM64 | `system/system_ext/lib64/libbluetooth_qti.so` | `0x48E228` | `CSET W0, EQ` → `MOV W0, #1` | `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734` | `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14` |
| ARM32 Thumb | `system/system_ext/lib/libbluetooth_qti.so` | `0x2EB9C2` | boolean return → `MOVS R0,#1; NOP; NOP` | `6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e` | `a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff` |

The installer does not scan the library for instruction patterns. It compares the complete SHA-256 with a known original/already-patched file, copies the library into a systemless overlay, and applies the fixed-offset change only to the exact stock SHA. It then verifies the resulting SHA-256; unknown files are rejected. This is not a blind replacement with a prebuilt ELF, but it is also not a universal signature scanner: offsets and hashes are specific to this build.

### Rebuild

The installable ZIP does not bundle proprietary Qualcomm libraries. At installation, `customize.sh` locates the tested original or exact already-patched ARM32/ARM64 libraries on the device. It patches only known original files and rejects unknown binaries.

Build the ZIP from source:

```sh
python tools/build_module.py --output dist/LHDC_Xiaomi_Sweet.zip
```

To reproduce the binary patch on a PC, pull the untouched libraries from the tested ROM and run:

```sh
python tools/patch_whitelist.py --arm32 libbluetooth_qti32.so --arm64 libbluetooth_qti64.so --out-dir patched
```

Never substitute libraries from another firmware build.

## Fix 3: QTI A2DP audio-policy routing

The active audio policy contained an unloadable legacy `a2dp` module and duplicate A2DP output ports/routes under `primary`. The tested ROM also provides the QTI policy and HAL:

- `/vendor/etc/bluetooth_qti_audio_policy_configuration.xml`
- `/vendor/lib/hw/audio.bluetooth_qti.default.so`
- `/vendor/lib64/hw/audio.bluetooth_qti.default.so` (where present)

The installer removes the duplicate A2DP entries and legacy module, then includes the existing vendor QTI policy. It validates the resulting XML and writes a systemless overlay with the source SELinux context and root:root 0644 permissions. It does not edit physical `/vendor` files or VINTF.

For an upgrade from an earlier test setup, disable or remove previous standalone audio-policy overlays and reboot first. A clean installation needs no other Magisk module.

## Runtime validation

With headphones supporting LHDC V5 and up to 1 Mbps on this codec connected and music playing, the following were confirmed:

- `codecName:LHDC V5`, 48 kHz, 24-bit, stereo.
- A non-zero audio-policy handle for `bluetooth_qti`.
- Active AudioFlinger output `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP`.
- PCM reaches the audio HAL, and the vendor LHDC V5 software encoder emits packets.

This confirms the software-encoding path, not a particular bitrate. See [Technical findings](RESEARCH.md) for the current bitrate result.

## Settings LHDC menu mapping (investigation only)

The Android 13 Settings APK was examined statically; its original SHA-256 is recorded in RESEARCH.md. The relevant classes are BluetoothLHDCAudioQualityPreferenceController and BluetoothA2dpConfigStore.

The forward bug is in the preference controller: findIndexOfValue() returns a row position, but the code treats that position as the codec quality index. The reverse reader also clamps all raw indices above 4 to the final row. ConfigStore is a pass-through and should remain unchanged.

The live second row was confirmed as 400 kbit/s. Use the fixed row-to-index mapping [3,5,6,7,9]. The inverse reader maps 3→row 0, 5→row 1, 6→row 2, 7→row 3, and 9→row 4, with unknown values falling back to the preference default.

The implementation must change both writeConfigurationValues() and getCurrentA2dpSettingIndex() as a pair. Do not change ConfigStore, the entryValues resource array, codec fields 2–4, offload properties, or encoder internals for this fix.

Deployment is not solved: changing DEX invalidates the APK signature; re-signing with another key is not equivalent to the ROM's platform certificate and may fail package/shared-UID verification or alter privileged behavior. The system Settings APK remains untouched and is not re-signed by this project. The LSPosed runtime test confirms the forward Settings-to-Bluetooth mapping; the reverse reader hook was not found. The Java-only test did not reach 900 kbit/s before the native correction. A later, separate Frida in-memory test of corrected QTI normalization confirmed active `0x8007` and QTI state `HIGH_900 / 900000`; an independent post-patch media-stream measurement is still pending. See the runtime diagnostics report and native library map.

## Optional LSPosed add-on

The separate APK source project is located in `lsposed-module/`. It uses legacy Xposed API 82 and recommends both `com.android.settings` and `com.android.bluetooth` scopes. The scope array in the APK already contains both packages; LSPosed Manager still requires the user to enable the module and select the scopes manually.

The add-on hooks the Settings ConfigStore setter and codec-config creation path, then observes the Settings BluetoothA2dp API and the Bluetooth service/native-interface path. Its forward row mapping is [3,5,6,7,9].

### Runtime result

The Java-only runtime test of build 0.3.0-diagnostics confirmed: the 256-kbit/s selection maps `0x8000` to `0x8003` and changes the active codec/HCI media-stream format; the 900-kbit/s selection maps `0x8003` to `0x8007`, reaches BluetoothA2dp, A2dpService, A2dpCodecConfig and A2dpNativeInterface, and the Java/JNI wrapper returns `true`. Before the QTI normalization correction, the next active event still reported `0x8003` / LOW_256.

A separate Frida in-memory test later corrected eight instructions in QTI normalization inside the Bluetooth process. Setter calls received max=7, min=0 and target=7 (status 0); a separate dumpsys reported active `0x8007` and `HIGH_900 / 900000`. This confirms the native correction for the tested ARM64 patched library, but does not independently measure media-stream throughput. The Frida test is not a feature of the current LSPosed APK.

### Known hook limitations

The runtime log says the reverse/current-row reader hook was not found in `BluetoothQualityDialogPreferenceController`; reverse UI readback is not yet validated. A diagnostic attempt to hook the abstract base `writeConfigurationValues(int)` also fails, but the concrete controller override is hooked and executes. The abstract base hook adds no coverage because the concrete override is already hooked and executes.

See the [runtime diagnostics report](LSPOSED_RUNTIME_DIAGNOSTICS.md) and the [LSPosed module README](../lsposed-module/README.md). The current APK remains a separate debug build. It contains Java mapping and diagnostic hooks, but no native/JNI helper for the QTI patch.

## Sources

- [Magisk module guide](https://topjohnwu.github.io/Magisk/guides.html)
- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [Android 13 BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)

## Native LHDC analysis tools

Read-only utilities are now available under tools:
- tools/inspect_bt_dump.py extracts sanitized codecSpecific1, LHDC quality/bitrate, A2DP TxQueue and codec-config history from dumpsys bluetooth_manager. It records only the BTSNOOP summary compression envelope/hash and does not decode its undocumented binary schema.
- tools/inspect_elf.py reads ELF64 section headers, dynsym/symtab, strings and relocation symbol names; when llvm-objdump is available it can disassemble a requested ELF VA range.
- tools/extract_elf_tables.py extracts uint32 arrays from named ELF symbols, including backend bitrate lookup tables.
- tools/inspect_lhdc_logcat.py summarizes LHDC encoder/setter/getter and offload messages without printing raw lines or identifiers.
- tools/README.md documents commands, limitations and the distinction between ELF VA, file offset and runtime address.

Syntax can be checked with python -m py_compile tools/inspect_bt_dump.py tools/inspect_elf.py tools/extract_elf_tables.py tools/inspect_lhdc_logcat.py. Reproduce the dumpsys findings against a local capture and use exact ELF files with verified SHA-256 for native analysis. Proprietary binaries and raw Bluetooth captures are not stored in the repository.
- tools/frida/lhdc_v5_trace.js — read-only runtime trace of LHDC V5 encoder exports; records setter/getter/ABR arguments and caller offsets without changing calls.
