**Languages**: [English](RESEARCH.md) | [Русский](RESEARCH.ru.md)

# Technical findings: LHDC V5 on Redmi Note 12 Pro 4G

## Tested configuration

- Xiaomi Redmi Note 12 Pro 4G, model §2209116AG§, codename §sweet§.
- Qualcomm SM7150; board platform §sm6150§.
- Android 13 / SDK 33, HyperOS build §V816.0.34.0.THGMIXM§.
- Headset: OPPO Enco X3s.

The findings below apply only to this device and firmware. They are not a generic Qualcomm LHDC fix.

## What is verified

### Xiaomi feature flag

The original §/product/etc/device_features/sweet.xml§ had §support_lhdc=false§. The module changes only this value to §true§. It does not add or modify §support_lhdc_offload§.

### Qualcomm LHDC V5 whitelist

The Qualcomm QTI Bluetooth library rejected the product name §sweet§ in §is_support_lhdc5()§. The module applies a build-specific patch to the ARM32 and ARM64 §libbluetooth_qti.so§ files.

| ABI | File offset | Instruction change | Original SHA-256 | Patched SHA-256 |
|---|---:|---|---|---|
| ARM64 | §0x48E228§ | §CSET W0, EQ§ → §MOV W0, #1§ | §4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734§ | §6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14§ |
| ARM32 Thumb | §0x2EB9C2§ | Boolean return → §MOVS R0,#1; NOP; NOP§ | §6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e§ | §a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff§ |

The patcher checks the complete source and output hashes. These offsets must not be reused on another firmware build.

### QTI A2DP audio-policy route

The active policy contained an unloadable legacy §a2dp§ module and duplicate A2DP outputs under §primary§. The systemless correction removes those entries and includes the existing vendor file §/vendor/etc/bluetooth_qti_audio_policy_configuration.xml§. It validates the expected XML structure and preserves the source SELinux context and file permissions.

The module does not modify physical §/vendor§ files or VINTF.

### Runtime playback

With Enco X3s connected and music playing, the following were verified:

- Bluetooth reports LHDC V5, codec type 19, 48 kHz, 24-bit, stereo.
- The §bluetooth_qti§ audio-policy module loads with a non-zero handle.
- AudioFlinger routes audio to §AUDIO_DEVICE_OUT_BLUETOOTH_A2DP§.
- The vendor LHDC V5 software encoder reads PCM and emits encoded packets.

This confirms the LHDC V5 software-encoding path. It does not establish hardware offload. The generic §A2dpOffloadEnabled§ service field is not proof that LHDC itself is offloaded.

## Bitrate status

The Developer-options menu offers fixed quality choices, including 900 kbit/s, and an adaptive option. A menu selection is a request, not proof of the active encoder rate.

The latest 900-kbit/s selection test showed:

- The A2DP codec-preference API was called.
- The Bluetooth service received §codecSpecific1=0x8003§; the native callback returned the same value.
- The Bluetooth dump reported §LOW_256 / 256000 bit/s§.
- Encoder log samples reported a current data rate of about **259–264 kbit/s**, with packet usage of 97.44%.

The encoder measurements are consistent with the LOW_256 mode. They do not show a 900-kbit/s stream. A vendor parser message containing §HIGH (900 Kbps)§ is an intermediate configuration result, not the final encoder status.

The reason the visible 900-kbit/s choice produces §0x8003§ remains unresolved. The OEM menu mapping and the vendor codec-configuration path need to be understood before attempting a forced bitrate change.

### LHDC V5 quality-index reference

The following mapping is used to interpret §codecSpecific1§. The active encoder status remains the runtime confirmation.

| codecSpecific1 | Index | Mode | Nominal bitrate at 48 kHz |
|---:|---:|---|---:|
| §0x8003§ | 3 | LOW_256 | 256 kbit/s |
| §0x8004§ | 4 | LOW_320 | 320 kbit/s |
| §0x8005§ | 5 | LOW | 400 kbit/s |
| §0x8006§ | 6 | MID | 500 kbit/s |
| §0x8007§ | 7 | HIGH | 900 kbit/s |
| §0x8008§ | 8 | HIGH1 | 1000 kbit/s |
| §0x8009§ | 9 | AUTO/adaptive | Adaptive |

§mCodecPriority=1000000§ is a priority value, not a bitrate. The meaning of §codecSpecific2=0xC000§ has not been independently established.

### OEM Settings implementation

The supplied system APK at `/system_ext/priv-app/Settings/Settings.apk` has SHA-256 `74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1`. Static DEX inspection of `classes2.dex` identified `BluetoothLHDCAudioQualityPreferenceController` and `BluetoothA2dpConfigStore`.

The decoded controller confirms the source of the observed 900-kbit/s mismatch:

- displayPreference() creates five menu rows. The reviewed Smali constructs their labels programmatically rather than reading the titles array directly.
- writeConfigurationValues() calls findIndexOfValue(), which returns the selected row position (0–4), not the numeric entry value. The controller then ORs that position with 0x8000. Therefore row 4 (900 kbit/s, position 3) is sent as 0x8003. This exactly matches the captured Bluetooth request and LOW_256 encoder state.
- BluetoothA2dpConfigStore.setLhdcSpecificValue() stores the integer, and createCodecConfig() copies it unchanged into BluetoothCodecConfig.Builder.setCodecSpecific1(). No remapping occurs in this config-store class.
- getCurrentA2dpSettingIndex() reads the low byte but clamps all values above 4 to menu row 4. A valid 0x8007 readback would therefore be displayed as the final Auto row instead of the 900-kbit/s row.

#### resources.arsc results

The APK's resources.arsc was successfully inspected with MT Manager's standard Arsc Editor. Arsc Editor+ returned “No a dex or arsc project” when opened on this APK resource table; the standard Arsc Editor is the correct mode for this inspection.

| Resource ID | Resource | Extracted values |
|---|---|---|
| 0x7f030065 | bluetooth_a2dp_codec_lhdc_playback_quality_values | 32768, 32769, 32770, 32771, 32772 (0x8000–0x8004) |
| 0x7f030064 | bluetooth_a2dp_codec_lhdc_playback_quality_titles | 256, 320, 500/560, 900 kbit/s, Best effort (Auto bit rate) |
| 0x7f030063 | bluetooth_a2dp_codec_lhdc_playback_quality_summaries | Optimized for low latency; Optimized for connection quality; Balanced audio and connection quality; Optimized for audio quality; Best effort (Auto bit rate) |

Each array has five entries. The entryValues are identifiers used by the preference; findIndexOfValue() returns their row position. Editing these five resource integers alone cannot repair the bug because the Smali code uses the position rather than the entry's numeric content.

The live Developer-options menu was confirmed to show **400 kbit/s** on its second row. The titles array transcription that said 320 was a user transcription mistake; the programmatic displayPreference() Smali is consistent with the live 400 label. The forward row-to-quality-index mapping for this ROM is therefore fixed as [3, 5, 6, 7, 9]:
- 256 kbit/s → index 3 / 0x8003
- 400 kbit/s → index 5 / 0x8005
- 500/560 kbit/s → index 6 / 0x8006
- 900 kbit/s → index 7 / 0x8007
- Auto → index 9 / 0x8009

The reverse mapping must be implemented as a paired change: index 3 → row 0; index 5 → row 1; index 6 → row 2; index 7 → row 3; index 9 → row 4. Unknown values should use the controller's default row; do not blindly treat every value above 4 as Auto.

#### Required Settings-controller change (not implemented)

1. In writeConfigurationValues(), keep findIndexOfValue() only to identify the selected row, validate that the position is in 0–4, then use an explicit five-entry row-to-quality-index mapping. Compose codecSpecific1 with the existing LHDC quality tag 0x8000 and the mapped index.
2. In getCurrentA2dpSettingIndex(), validate the LHDC tag and use the inverse quality-index-to-row mapping. Do not clamp every index above 4 to row 4.
3. Leave BluetoothA2dpConfigStore unchanged: its current pass-through behavior is correct.
4. Do not modify the values array as a substitute for the Smali change. Do not change codecSpecific2, codecSpecific3, codecSpecific4, codec priority, audio offload properties, vendor libraries, or the encoder handle.
5. Keep the 900-kbit/s claim unverified until the request, Bluetooth readback, and encoder runtime status all agree.

No Settings APK modification, re-signing, or installation has been performed. Changing DEX invalidates the APK's existing signature; signing with an unrelated key is not equivalent to the ROM's platform certificate and may fail package/shared-UID signature checks or affect privileged behavior. Do not replace the live system APK or add this change to the main Magisk module yet. Prefer a reversible runtime-hook proof of concept (for example, an LSPosed module scoped only to com.android.settings) if the required framework is already available and compatible; confirm exact method signatures and a recovery path before enabling it.
The captured dumpsys package com.android.settings output confirms BLUETOOTH_CONNECT and BLUETOOTH_PRIVILEGED are granted to the system Settings package (granted=true). The shell_permissions.txt lookup failed because findstr could not open that file; this provides no evidence about shell permissions. A separate pm check-permission command is not available in this Android 13 shell. These findings do not establish that a normal third-party app or shell can call the privileged API.

### Review of existing public projects and LSPosed approach

A public search found **ExtA2DP**, an LSPosed module focused on adding A2DP codecs:

- Its README identifies it as an LSPosed codec-extension module and lists "Fix codec quality selection" as an outstanding TODO.
- Its Android 13 line ends at v2.3.0. Release v2.2.5 mentions a fix for empty codec-selection and bitrate menus in its SettingsUI module, but this is not documented as the row-position-to-LHDC-index correction described above.
- Release v2.1.1 changes LHDC V5 adaptive-bitrate tables (including the 48 kHz values 256, 320, 400, 400, 500, 500, 900). That changes adaptive encoder bitrate selection, not the OEM Settings controller's fixed-mode mapping.

No public ready-made module was found that documents the exact paired fix for this ROM's Settings controller. ExtA2DP is not a drop-in fix for this device-specific issue and should not be installed as a substitute.

The target LSPosed v2.2.3 (build 7982, released 2026-12-18) supports both legacy Xposed modules and modern libxposed API modules. The optional add-on source is therefore implemented using the legacy Xposed API 82 entry point to retain compatibility with older LSPosed releases as well. Official references: [ExtA2DP README](https://github.com/anonymix007/ExtA2DP), [ExtA2DP releases](https://github.com/anonymix007/ExtA2DP/releases), [LSPosed README and compatibility](https://github.com/LSPosed/LSPosed#readme).

#### Optional LSPosed proof of concept

Source is located in `optional-lsposed/lhdc-bitrate-fix/`. It defines a regular Android APK module (not a Magisk ZIP), scoped only to `com.android.settings`. It hooks the ConfigStore setter for the forward mapping and the controller's current-index reader for the reverse mapping. The table is [3,5,6,7,9]. Old positional values 0–2 are retained as display aliases so settings saved by the unpatched controller do not suddenly display as Auto.

The optional LSPosed project is now buildable: GitHub Actions run 50860488595 completed successfully on 2026-12-21. The Gradle Java compilation, mapping unit-test task, APK assembly and artifact upload all passed. A debug APK was uploaded as the `LHDC-V5-Bitrate-Fix-debug` workflow artifact. It is not a signed public release and has not been installed or runtime-tested on the phone. The debug build does not use a project-maintained release signing key, so do not assume future APK builds can update it in place.

The normal activation path is install APK → enable module in LSPosed Manager → confirm Settings-only scope → force-stop Settings or reboot. Scope metadata recommends Settings but does not silently enable the module.

The main Magisk installer will not edit the LSPosed Manager database, force-enable modules, or install the add-on silently. There is no documented stable public switch for toggling a third-party module on from `customize.sh`. Publish a separately signed APK release asset after build and device validation; keep the base Magisk package independent.

## Why no forced-bitrate service is included

The encoder library exposes bitrate-related functions, but the setter requires a live encoder handle. Its lifecycle and the correct call path in this vendor build have not been verified. Guessing a handle or patching a configuration field could break Bluetooth or desynchronize the phone and headset.

The current module therefore does not force a bitrate or change Bluetooth offload properties. A separate, temporary test of §persist.bluetooth.a2dp_offload.disabled§ broke audio routing and did not improve LHDC bitrate; do not apply that property as an LHDC fix.

## Useful diagnostics

Connect the headset, start playback, and inspect the active codec and audio route:

§§§sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|codecName:|mCodecSpecific1|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|a2dp|A2DP|Handle:|Available output devices'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:|Sample rate:'
§§§

To capture the preference change while music is playing:

§§§sh
adb logcat -c
# Select a quality option, then capture the log:
adb logcat -d -v threadtime > lhdc_preference_capture.txt
§§§

On Windows CMD, filter the capture with:

§§§bat
findstr /I "DevSettingsDashboard BluetoothA2dp setCodecConfigPreference A2dpService A2dpNativeInterface a2dp_vendor_lhdcv5 lhdcv5BT_enc a2dp_vendor_lhdcv5_encoder" lhdc_preference_capture.txt
§§§

Do not treat the Developer-options label as a measured bitrate. Check the codec configuration and encoder status together.

## Porting

For another device or ROM, re-identify the Bluetooth libraries, source hashes, audio-policy layout, HALs, VINTF registrations, SELinux contexts and runtime behavior. Do not reuse fixed offsets or XML assumptions. See [Developer notes](DEVELOPER.md) and the [Porting checklist](PORTING.md).

## References

- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [LHDC V5 encoder and quality-index reference](https://github.com/WillyBilly06/LHDC-V5-Encoder)
- [Android 13 A2DP Developer-options controller](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android13-release/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java)
- [Android BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)
