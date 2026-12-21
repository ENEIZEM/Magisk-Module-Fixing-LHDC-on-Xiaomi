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
| Headset | OPPO Enco X3s |

Do not port by changing the device-name check alone. For any other ROM, re-identify all Bluetooth libraries, policy files, HALs, VINTF registrations, SELinux contexts and build hashes.

## Repository layout

- `README.md`, `README.ru.md`: bilingual user documentation.
- `module/module.prop`: Magisk module ID, version, authors and updateJson URL.
- `module/customize.sh`: exact target guards; source/patched SHA-256 checks; feature-flag overlay; QTI audio-policy transformation; XML structure validation; SELinux context and permissions. It does not inspect or disable other module IDs.
- `module/system/system_ext/lib` and `lib64`: destinations for patched ARM32 and ARM64 `libbluetooth_qti.so`. Proprietary libraries are not stored in the source tree.
- `module/META-INF`: Magisk recovery installer entrypoint.
- `module/README.txt`, `module/SHA256SUMS.txt`: package-local notes and patched library hashes.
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

The patcher refuses files with unknown source hashes, checks bounds and verifies the final hashes. Do not copy offsets to another build.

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

With Enco X3s connected and music playing, the following were confirmed:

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

Deployment is not solved: changing DEX invalidates the APK signature; re-signing with another key is not equivalent to the ROM's platform certificate and may fail package/shared-UID verification or alter privileged behavior. No APK has been modified, re-signed, installed, or added to the Magisk module. Do not replace the live system Settings APK. Prefer a reversible runtime-hook proof of concept, scoped only to com.android.settings, if the required framework is already installed and confirmed compatible. Runtime validation must compare the selected menu row, codecSpecific1 request, Bluetooth readback, and the encoder's actual quality mode/bitrate.

## Optional LSPosed add-on

A separate Android APK source project is maintained at `optional-lsposed/lhdc-bitrate-fix/`. It uses legacy Xposed API 82 and declares `com.android.settings` as its only recommended scope. The code observes class loading in the Settings process, then hooks:

- `BluetoothA2dpConfigStore.setLhdcSpecificValue(int)` to map the five stock Preference values to LHDC indices [3,5,6,7,9].
- `BluetoothLHDCAudioQualityPreferenceController.getCurrentA2dpSettingIndex(BluetoothCodecConfig)` to map codec readback to a menu row.

This is a proof of concept. It has not yet been built or runtime-tested. The project includes mapping unit tests and a GitHub Actions build workflow.

Install the resulting APK as a normal Android app, then manually enable it in LSPosed Manager and verify its only scope is `com.android.settings`. The module is not copied into a special LSPosed folder: it is installed through Android's package manager and then registered/enabled by LSPosed. The scope metadata recommends the Settings package but does not switch the module on.

Do not attempt to automate LSPosed Manager by modifying its private database or internal files from the Magisk installer. The add-on should be published as a separate APK release asset only after build and device testing. It must not be silently installed or activated by the base Magisk module.



### Build and test status

GitHub Actions run 50860488595 completed successfully on 2026-12-21. Gradle compilation, mapping unit tests, APK assembly, and artifact upload passed. The generated APK is a debug build, not a release-signed package. It has not been installed or runtime-tested on the target device. A stable project release key has not yet been configured; a later APK signed by a different key may require uninstalling the test build before installation.

After activation, inspect LSPosed Manager logs for the `[LHDC-V5-Bitrate-Fix]` tag. Expected messages include successful attachment to the supported build, installation of both method hooks, and forward/reverse mapping messages. Absence of the hook messages means the module has not been verified active.

## Sources

- [Magisk module guide](https://topjohnwu.github.io/Magisk/guides.html)
- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [Android 13 BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)
