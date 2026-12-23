**Languages**: [English](README.md) | [Русский](README.ru.md)

# LHDC V5 Fix for Xiaomi Redmi Note 12 Pro 4G (sweet)

A Magisk module for enabling the existing LHDC V5 software-encoding path on the Xiaomi Redmi Note 12 Pro 4G. It combines three device-specific fixes: Xiaomi's LHDC feature flag, Qualcomm's LHDC V5 device whitelist, and QTI A2DP audio-policy routing.

> [!WARNING]
> **Verified only on this configuration:** Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`, Qualcomm SM7150, Android 13 / SDK 33, HyperOS build `V816.0.34.0.THGMIXM`. Do not install on another device or ROM build; the Bluetooth libraries are build-specific.
>
> Keep a way to disable Magisk modules from recovery or safe mode. Fixed 900 kbit/s is not verified.

## For users

### What the module changes

1. **Xiaomi feature flag:** systemlessly changes only `support_lhdc=false` to `true` in `/product/etc/device_features/sweet.xml`. It does not add or change `support_lhdc_offload`.
2. **Qualcomm whitelist:** patches the ARM32 and ARM64 `libbluetooth_qti.so` device check so `sweet` is accepted for LHDC V5.
3. **A2DP routing:** removes the unloadable legacy `a2dp` policy module and duplicate A2DP outputs from `primary`, then includes the existing vendor QTI policy.

All changes are systemless Magisk overlays. The module does not write directly to `/vendor`, replace the QTI HAL, modify VINTF, add an encoder, or change Bluetooth offload properties.

### Compatibility

- Device: Xiaomi Redmi Note 12 Pro 4G, `2209116AG` / `sweet`.
- SoC: Qualcomm SM7150.
- OS: Android 13 / SDK 33.
- ROM build: `V816.0.34.0.THGMIXM`.
- Tested headset: headphones supporting LHDC V5 and up to 1 Mbps on this codec.
- Requires Magisk 20.4 or newer.

### Installation

1. Install `LHDC_Xiaomi_Sweet.zip` from **Magisk → Modules → Install from storage**.
2. Reboot.
3. Reconnect the headphones supporting LHDC V5 and up to 1 Mbps on this codec.

A clean installation needs only this module. When migrating from an earlier test setup, disable or remove previous standalone LHDC / A2DP audio-policy overlays and reboot first. Do not stack two audio-policy fixes.

### How to check

Connect the headphones supporting LHDC V5 and up to 1 Mbps on this codec and start music. The Bluetooth settings row may show **LHDC** or **HD Audio**; wording depends on the ROM. This is only a quick indication, not bitrate proof.

Check the active codec and route with:

```sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|BT A2DP|Handle:'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:'
```

Look for `codecName:LHDC V5`, `Current Codec: LHDC V5`, a non-zero handle for `bluetooth_qti`, and an active `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP` output. The encoder's quality mode and transmission bitrate are the evidence for the active rate.

### Developer options and bitrate

The stock Settings controller used the selected menu row as the LHDC quality index. The optional LSPosed add-on corrects the forward mapping to [3,5,6,7,9]. Runtime testing confirms that selecting 900 kbit/s now sends `codecSpecific1=0x8007` through the Android Bluetooth Java path. However, the subsequent active codec event is still `0x8003`; HCI packet cadence and the encoder dump remain consistent with `LOW_256 / 256000`. The menu-mapping part is fixed, but actual 900-kbit/s operation is **not** achieved yet. See the [runtime diagnostics report](docs/LSPOSED_RUNTIME_DIAGNOSTICS.md) and [technical findings](docs/RESEARCH.md).

### Optional LSPosed add-on

A separate APK project is maintained in `lsposed-module/`. It is not included in the base Magisk ZIP. Install it as a normal Android app, then manually enable it in LSPosed Manager with both `com.android.settings` and `com.android.bluetooth` scopes. Version 0.3.0-diagnostics is runtime-tested: it converts and submits the 900-kbit/s request correctly, but the active codec remains LOW_256. It is a debug diagnostic build, not a stable public release. See the [module instructions](lsposed-module/README.md).

### Rollback

Disable this module in Magisk and reboot. The feature XML, patched libraries and audio-policy file are systemless overlays; original vendor files are not overwritten. If audio routing fails, disable this module before trying another audio modification.

## For developers

- [Developer notes and binary patch details](docs/DEVELOPER.md)
- [Technical findings and bitrate status](docs/RESEARCH.md)
- [Porting checklist](docs/PORTING.md)
- [Project license](LICENSE)

The proprietary Qualcomm libraries are not distributed. During installation, the module verifies the exact original or already-patched ARM32/ARM64 library hashes, applies the patch only to known original files, verifies the output hashes, and aborts on unknown binaries. See the developer notes before attempting a port.

## Updates

Magisk reads update metadata from [update.json](update.json). The configured release asset is `LHDC_Xiaomi_Sweet.zip`; the project release page must contain that asset for in-app updates to work.

## Contact and support

[Telegram: @ENEIZEM](https://t.me/ENEIZEM) · [Support the project](https://www.donationalerts.com/r/eneizem)

**Project authors:** ENEIZEM & OpenAI ChatGPT. Third-party Qualcomm, Xiaomi and Savitech code remains subject to their own licenses and terms.

## Native bitrate investigation

The detailed [native bitrate investigation](docs/NATIVE_BITRATE_INVESTIGATION.md) documents the Settings.apk DEX/resources work and the target-vs-maximum bitrate discrepancy. Complementary reports: [Bluetooth library map](docs/NATIVE_LIBRARY_MAP.md) and [log findings, capture provenance and ADB commands](docs/LOG_FINDINGS.md).

### Diagnostic update 2026-12-23

A new live dumpsys confirms active LHDC V5 LOW_256 / 256 kbit/s with codecSpecific1=0x8003 (48 kHz / 24 bit / stereo). Earlier separate captures associated 0x8004 with LOW_320 / 320 kbit/s. The requested 900 kbit/s mode is still not achieved; Java mapping is fixed and the unresolved behavior remains below the Java/JNI boundary. Raw Bluetooth dumps are not published. See [updated findings](docs/LOG_FINDINGS.md), [native investigation](docs/NATIVE_BITRATE_INVESTIGATION.md) and [read-only tools](tools/README.md).
