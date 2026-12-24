**Languages**: [English](RESEARCH.md) | [Русский](RESEARCH.ru.md)

# Technical findings: LHDC V5 on Redmi Note 12 Pro 4G

## Tested configuration

- Xiaomi Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`.
- Qualcomm SM7150; board platform `sm6150`.
- Android 13 / SDK 33, HyperOS build `V816.0.34.0.THGMIXM`.
- Headset: headphones supporting LHDC V5 and up to 1 Mbps on this codec.

The findings below apply only to this device and firmware. They are not a generic Qualcomm LHDC fix.

## What is verified

### Xiaomi feature flag

The original `/product/etc/device_features/sweet.xml` had `support_lhdc=false`. The module changes only this value to `true`. It does not add or modify `support_lhdc_offload`.

### Qualcomm LHDC V5 whitelist

The Qualcomm QTI Bluetooth library rejected the product name `sweet` in `is_support_lhdc5()`. The module applies a build-specific patch to the ARM32 and ARM64 `libbluetooth_qti.so` files.

| ABI | File offset | Instruction change | Original SHA-256 | Patched SHA-256 |
|---|---:|---|---|---|
| ARM64 | `0x48E228` | `CSET W0, EQ` → `MOV W0, #1` | `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734` | `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14` |
| ARM32 Thumb | `0x2EB9C2` | Boolean return → `MOVS R0,#1; NOP; NOP` | `6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e` | `a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff` |

The patcher checks the complete source and output hashes. These offsets must not be reused on another firmware build.

### QTI A2DP audio-policy route

The active policy contained an unloadable legacy `a2dp` module and duplicate A2DP outputs under `primary`. The systemless correction removes those entries and includes the existing vendor file `/vendor/etc/bluetooth_qti_audio_policy_configuration.xml`. It validates the expected XML structure and preserves the source SELinux context and file permissions.

The module does not modify physical `/vendor` files or VINTF.

### Runtime playback

With headphones supporting LHDC V5 and up to 1 Mbps on this codec connected and music playing, the following were verified:

- Bluetooth reports LHDC V5, codec type 19, 48 kHz, 24-bit, stereo.
- The `bluetooth_qti` audio-policy module loads with a non-zero handle.
- AudioFlinger routes audio to `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP`.
- The vendor LHDC V5 software encoder reads PCM and emits encoded packets.

This confirms the LHDC V5 software-encoding path. It does not establish hardware offload. The generic `A2dpOffloadEnabled` service field is not proof that LHDC itself is offloaded.

## Bitrate status

The Developer-options menu offers fixed quality choices, including 900 kbit/s, and an adaptive option. A menu selection is a request, not proof of the active encoder rate.

The baseline test showed the stock Settings controller sending `codecSpecific1=0x8003` for the 900-kbit/s row because it used the row position instead of the LHDC quality index. LSPosed corrects this forward mapping at runtime. A separate Frida in-memory test of the corrected QTI normalization then confirmed active configuration `0x8007` and QTI state `HIGH_900 / 900000`. An independent post-patch media-stream measurement and the 1-Mbit/s mode have not yet been verified.

### LHDC V5 quality-index reference

The following mapping is used to interpret `codecSpecific1`. The active encoder status remains the runtime confirmation.

| codecSpecific1 | Index | Mode | Nominal bitrate at 48 kHz |
|---:|---:|---|---:|
| `0x8003` | 3 | LOW_256 | 256 kbit/s |
| `0x8004` | 4 | LOW_320 | 320 kbit/s |
| `0x8005` | 5 | LOW | 400 kbit/s |
| `0x8006` | 6 | MID | 500 kbit/s |
| `0x8007` | 7 | HIGH | 900 kbit/s |
| `0x8008` | 8 | HIGH1 | 1000 kbit/s |
| `0x8009` | 9 | AUTO/adaptive | Adaptive |

`mCodecPriority=1000000` is a priority value, not a bitrate. The meaning of `codecSpecific2=0xC000` has not been independently established.

### OEM Settings implementation

The supplied system APK at `/system_ext/priv-app/Settings/Settings.apk` has SHA-256 `74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1`. In MT Manager, the APK was opened with **DEX Editor+** and `classes2.dex` Smali was inspected for `BluetoothLHDCAudioQualityPreferenceController` and `BluetoothA2dpConfigStore` (the two corresponding Smali files).

The decoded controller confirms the source of the observed 900-kbit/s mismatch:

- displayPreference() creates five menu rows. The reviewed Smali constructs their labels programmatically rather than reading the titles array directly.
- writeConfigurationValues() calls findIndexOfValue(), which returns the selected row position (0–4), not the numeric entry value. The controller then ORs that position with 0x8000. Therefore row 4 (900 kbit/s, position 3) is sent as 0x8003. This exactly matches the captured Bluetooth request and LOW_256 encoder state.
- BluetoothA2dpConfigStore.setLhdcSpecificValue() stores the integer, and createCodecConfig() copies it unchanged into BluetoothCodecConfig.Builder.setCodecSpecific1(). No remapping occurs in this config-store class.
- getCurrentA2dpSettingIndex() reads the low byte but clamps all values above 4 to menu row 4. A valid 0x8007 readback would therefore be displayed as the final Auto row instead of the 900-kbit/s row.

#### resources.arsc results

The APK's resources.arsc was successfully inspected with MT Manager's standard **ARSC Editor** (not ARSC Editor+). Arsc Editor+ returned “No a dex or arsc project” when opened on this APK resource table; the standard Arsc Editor is the correct mode for this inspection.

| Resource ID | Resource | Extracted values |
|---|---|---|
| 0x7f030065 | bluetooth_a2dp_codec_lhdc_playback_quality_values | 32768, 32769, 32770, 32771, 32772 (0x8000–0x8004) |
| 0x7f030064 | bluetooth_a2dp_codec_lhdc_playback_quality_titles | 256, 320, 500/560, 900 kbit/s, Best effort (Auto bit rate) |
| 0x7f030063 | bluetooth_a2dp_codec_lhdc_playback_quality_summaries | Optimized for low latency; Optimized for connection quality; Balanced audio and connection quality; Optimized for audio quality; Best effort (Auto bit rate) |

Each array has five entries. The entryValues are identifiers used by the preference; findIndexOfValue() returns their row position. Editing these five resource integers alone cannot repair the bug because the Smali code uses the position rather than the entry's numeric content.

The second visible row is generated programmatically by `BluetoothLHDCAudioQualityPreferenceController` using R$string argument `0x190` (400). The `bluetooth_a2dp_codec_lhdc_playback_quality_titles` array in `resources.arsc` still contains 320 for that position, but the controller does not use that array for its visible programmatic label. The forward row-to-quality-index mapping for this ROM is therefore fixed as [3, 5, 6, 7, 9]:
- 256 kbit/s → index 3 / 0x8003
- 400 kbit/s → index 5 / 0x8005
- 500/560 kbit/s → index 6 / 0x8006
- 900 kbit/s → index 7 / 0x8007
- Auto → index 9 / 0x8009

The reverse mapping must be implemented as a paired change: index 3 → row 0; index 5 → row 1; index 6 → row 2; index 7 → row 3; index 9 → row 4. Unknown values should use the controller's default row; do not blindly treat every value above 4 as Auto.

#### Static Settings APK patch notes (not applied)

This section records the paired DEX correction that would be needed only if a future static OEM Settings APK patch is considered. The system Settings APK has **not** been modified, re-signed or installed by this project.

1. In `writeConfigurationValues()`, keep `findIndexOfValue()` only to identify the selected row, validate that the position is in 0–4, then use the explicit row-to-quality-index table [3,5,6,7,9].
2. In `getCurrentA2dpSettingIndex()`, validate the LHDC tag and use the inverse quality-index-to-row mapping. Do not clamp every value above 4 to the final Auto row.
3. Leave `BluetoothA2dpConfigStore` unchanged: its pass-through behavior is correct.
4. Do not modify the values array as a substitute for the DEX logic. Do not change codecSpecific2/3/4, codec priority, offload properties, vendor libraries or encoder handles.

The reversible LSPosed module now implements and runtime-verifies the **forward** mapping. Its reverse/current-row reader hook is not found on the actual Settings controller, so reverse UI readback remains pending. Keep the system Settings APK untouched; do not merge the add-on into the base Magisk package or claim 900 kbit/s until the active codec callback, Bluetooth dump and encoder runtime status all agree.

### Review of existing public projects and LSPosed approach

A public search found **ExtA2DP**, an LSPosed module focused on adding A2DP codecs:

- Its README identifies it as an LSPosed codec-extension module and lists "Fix codec quality selection" as an outstanding TODO.
- Its Android 13 line ends at v2.3.0. Release v2.2.5 mentions a fix for empty codec-selection and bitrate menus in its SettingsUI module, but this is not documented as the row-position-to-LHDC-index correction described above.
- Release v2.1.1 changes LHDC V5 adaptive-bitrate tables (including the 48 kHz values 256, 320, 400, 400, 500, 500, 900). That changes adaptive encoder bitrate selection, not the OEM Settings controller's fixed-mode mapping.

No public ready-made module was found that documents the exact paired fix for this ROM's Settings controller. ExtA2DP is not a drop-in fix for this device-specific issue and should not be installed as a substitute.

The target LSPosed v2.2.3 (build 7982, released 2026-12-18) supports both legacy Xposed modules and modern libxposed API modules. The optional add-on source is therefore implemented using the legacy Xposed API 82 entry point to retain compatibility with older LSPosed releases as well. Official references: [ExtA2DP README](https://github.com/anonymix007/ExtA2DP), [ExtA2DP releases](https://github.com/anonymix007/ExtA2DP/releases), [LSPosed README and compatibility](https://github.com/LSPosed/LSPosed#readme).

#### Optional LSPosed add-on — Settings mapping

The APK source is in `lsposed-module/`. It is a regular Android APK, not a Magisk ZIP, and is enabled manually in LSPosed Manager with both `com.android.settings` and `com.android.bluetooth` scopes.

The Java-side runtime test confirms that the module maps the 900-kbit/s row to `0x8007` and passes it through BluetoothA2dp, A2dpService, A2dpCodecConfig and A2dpNativeInterface. The Java/JNI wrapper returns `true`. Before the QTI zero-limit correction, the next active configuration remained `0x8003` / LOW_256.

The reverse/current-row reader hook was not found on the actual Settings controller. Forward write mapping and reverse display readback are therefore one conceptual mapping feature, but only the forward direction is runtime-verified. The abstract base `writeConfigurationValues(int)` hook is unnecessary; the concrete override is installed and works. See the [runtime report](LSPOSED_RUNTIME_DIAGNOSTICS.md) and [LSPosed README](../lsposed-module/README.md).

The new native correction is **not part of the current APK**. The Frida runtime test is a separate diagnostic tool that changed the memory of the already-loaded QTI library; it is not an LSPosed component. Integration would require a native/JNI helper inside `com.android.bluetooth`, guarded by build/SHA/ABI and eight instruction signatures, plus reliable timing after QTI loads and before the normalizer is first called.

## Native encoder status

Read-only Frida tracing localized the clamp to QTI normalization: quality index 7 is represented internally as 11 (index+4), while the old P7 max/min lookup thresholds remained in the plain index scale. With max=0, QTI compared 11 against 7 and stored target index 3 / `0x8003`. Eight ARM64 instruction replacements correct the lookup tables and masks while preserving explicit peer min/max limits. Exact bytes and stock/patched ELF comparison are documented in the [native library map](NATIVE_LIBRARY_MAP.md).

A temporary Frida in-memory test on the already whitelist-patched QTI library applied the correction and recorded `set_max_bitrate(7)`, `set_min_bitrate(0)`, `set_bitrate(7)`, all with status 0. A separate dumpsys reported active `codecSpecific1=0x8007`, `HIGH_900` and `900000`. This confirms normalization and the QTI-reported bitrate state, but not an independent wire/media-stream bitrate measurement.

The `com.android.bluetooth` process loads `/system/lib64/liblhdcv5BT_enc.so` and `/system/lib64/liblhdcv5.so`; device hashes and exports are documented in the [native library map](NATIVE_LIBRARY_MAP.md). The 48-kHz backend table already contains index 7 → 900 and index 8 → 1000 and was not modified. No permanent patch has been installed, the current LSPosed APK contains no native helper, and 1-Mbit/s mode remains untested.

## Useful diagnostics

Connect the headset, start playback, and inspect the active codec and audio route:

```sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|codecName:|mCodecSpecific1|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|a2dp|A2DP|Handle:|Available output devices'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:|Sample rate:'
```

To capture the preference change while music is playing:

```sh
adb logcat -c
# Select a quality option, then capture the log:
adb logcat -d -v threadtime > lhdc_preference_capture.txt
```

On Windows CMD, filter the capture with:

```bat
findstr /I "DevSettingsDashboard BluetoothA2dp setCodecConfigPreference A2dpService A2dpNativeInterface a2dp_vendor_lhdcv5 lhdcv5BT_enc a2dp_vendor_lhdcv5_encoder" lhdc_preference_capture.txt
```

Do not treat the Developer-options label as a measured bitrate. Check the codec configuration and encoder status together.

## Porting

For another device or ROM, re-identify the Bluetooth libraries, source hashes, audio-policy layout, HALs, VINTF registrations, SELinux contexts and runtime behavior. Do not reuse fixed offsets or XML assumptions. See [Developer notes](DEVELOPER.md) and the [Porting checklist](PORTING.md).

## References

- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [LHDC V5 encoder and quality-index reference](https://github.com/WillyBilly06/LHDC-V5-Encoder)
- [Android 13 A2DP Developer-options controller](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android13-release/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java)
- [Android BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)

## Update from the new live dump (2026-12-23)

The new dumpsys bluetooth_manager simultaneously reports Current Codec = LHDC V5, active codecSpecific1 = 0x8003 and a separate A2DP LHDC V5 State block with LOW_256 and transmission-bitrate field 256000 (256 kbit/s). Encoder config is 48 kHz, 24 bit, stereo; playback is active. A2DP history shows an earlier 0x8004 followed by a transition to 0x8003. Separate earlier captures associated 0x8004 with LOW_320 / 320 kbit/s.

For this tested build at 48 kHz, the practical observed mapping is therefore refined to 0x8003 ↔ LOW_256 / 256 kbit/s and 0x8004 ↔ LOW_320 / 320 kbit/s. This does not prove that the headset rejected 900; in the earlier capture QTI itself passed target LOW3, while the new dump confirms a 256-kbit/s active state in a separate session. Fixed 900-kbit/s operation remains unachieved.

A2dpOffloadEnabled=true is a global flag and does not prove hardware offload for LHDC V5 specifically. TxQueue reports zero flushed/dropped/dropouts and one 1440-byte underflow; do not link this to the quality issue without a separate test. The 0/2266 encoder packet-counter semantics are unknown.

Read-only analysis tools: [dumpsys parser](../tools/inspect_bt_dump.py), [ELF inspector](../tools/inspect_elf.py), [tool guide](../tools/README.md). The original dump and proprietary binaries were not added to Git.
