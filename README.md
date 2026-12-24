**Languages**: [English](README.md) | [Русский](README.ru.md)

# LHDC V5 for Xiaomi Redmi Note 12 Pro 4G (sweet)

This repository contains two separate components with different responsibilities: Magisk-based LHDC V5 system enablement and LSPosed-based quality selection correction. They are separate packages and are not combined into one ZIP.

## 1. Magisk ZIP — base LHDC V5 enablement

The base Magisk module fixes three independent system-integration issues:

1. **Xiaomi feature flag:** systemlessly changes support_lhdc=false to true in /product/etc/device_features/sweet.xml. It does not add or modify support_lhdc_offload.
2. **Qualcomm whitelist:** fixes the LHDC V5 support check in ARM32 and ARM64 libbluetooth_qti.so.
3. **QTI A2DP audio policy:** removes the unusable legacy a2dp route and duplicate A2DP entries, then connects the existing vendor QTI policy.

The installer does not blindly replace the library with an arbitrary prebuilt file. It locates the on-device library, validates its full SHA-256, applies the known fixed-offset patch only to the exact original binary, and verifies the resulting SHA-256. An already patched expected binary is accepted as the verified result; unknown builds are rejected.

This component enables the LHDC V5 software path. It does not fix the Developer-options Java mapping and does not contain the new zero-limit bitrate patch.

### Compatibility

Verified only on:

- Xiaomi Redmi Note 12 Pro 4G, model 2209116AG, codename sweet;
- Qualcomm SM7150 / board sm6150;
- Android 13 / SDK 33;
- HyperOS V816.0.34.0.THGMIXM.

Do not reuse binary offsets on another firmware without a separate analysis.

### Installation and rollback

1. Install LHDC_Xiaomi_Sweet.zip through Magisk.
2. Reboot.
3. To roll back, disable the Magisk module and reboot.

The module does not write directly to vendor partitions, modify VINTF, add an encoder, or change Bluetooth offload properties. Do not combine it with another modification of the same QTI audio policy.

## 2. LSPosed APK — Settings mapping and native bitrate correction

The LSPosed APK is a separate Android module. It is not included in the Magisk ZIP and must be enabled manually in LSPosed Manager.

### Feature 1: LHDC V5 Settings mapping

OEM Settings uses the menu-row position as the codec quality index. The correct mapping for this ROM is:

| Menu row | LHDC index | codecSpecific1 |
|---|---:|---:|
| 256 kbit/s | 3 | 0x8003 |
| 400 kbit/s | 5 | 0x8005 |
| 500/560 kbit/s | 6 | 0x8006 |
| 900 kbit/s | 7 | 0x8007 |
| Auto | 9 | 0x8009 |

The forward Settings → Bluetooth conversion is runtime-verified. A reverse function for displaying the current menu row exists in source, but the reader hook has not been found in this ROM's OEM Settings controller. The write-side correction and visual readback are therefore aspects of one mapping feature, not two separately verified fixes.

### Feature 2: native QTI zero-limit normalization correction

In LHDC V5 peer capabilities, zero P7 fields mean that no upper or lower bitrate bound is specified. In this QTI build, the normalization tables compared a quality index with bounds that were missing the internal +4 offset. As a result, a 900-kbit/s request was clamped to 256 kbit/s.

A temporary Frida runtime test changed eight ARM64 instructions in the already-loaded libbluetooth_qti.so. After selecting 900, the native setters received max=7, min=0 and target=7; the active codec configuration became 0x8007, and QTI state reported HIGH_900 / 900000.

**Native integration status:** the `0.4.0-native` LSPosed APK now includes an ARM64 native helper. It uses the LSPosed Native Hook API and applies the eight-instruction QTI correction only after checking the library file size, an accepted full SHA-256, the mapped ELF span and every original instruction word. CI unit tests and APK packaging completed successfully. The new helper has not yet been exercised on the phone; its runtime activation and the resulting media-stream throughput remain unverified. The patch changes only the current Bluetooth process memory and disappears when that process restarts.

Full LHDC V5 operation still requires the base system integration provided by the Magisk component. LSPosed does not replace the feature flag, whitelist or QTI audio-policy routing.

### Verification status and limits

The latest runtime dump after the Frida in-memory patch reports:

- Current Codec: LHDC V5;
- mCodecSpecific1=32775 (0x8007);
- mIsPlaying: true;
- LHDC quality mode: HIGH_900;
- LHDC transmission bitrate: 900000.

This is consistent evidence for the active codec configuration and QTI-reported encoder state. An independent measurement of the actual RTP/HCI media-stream bitrate after the patch has not yet been completed. The 1-Mbit/s mode has not been tested either. See the [native bitrate report](docs/NATIVE_BITRATE_INVESTIGATION.md) and [log findings](docs/LOG_FINDINGS.md).

## Developer documentation

- [Technical findings](docs/RESEARCH.md)
- [Developer notes and Magisk build](docs/DEVELOPER.md)
- [LSPosed runtime diagnostics](docs/LSPOSED_RUNTIME_DIAGNOSTICS.md)
- [Native bitrate investigation](docs/NATIVE_BITRATE_INVESTIGATION.md)
- [Bluetooth library map](docs/NATIVE_LIBRARY_MAP.md)
- [Bluetooth/logcat findings](docs/LOG_FINDINGS.md)
- [Analysis tools](tools/README.md)
- [LSPosed APK README](lsposed-module/README.md)

Proprietary vendor binaries and raw Bluetooth/HCI captures are not distributed. Runtime tests refer to headphones supporting LHDC V5 and up to 1 Mbps on this codec.

## Contact and support

[Telegram: @ENEIZEM](https://t.me/ENEIZEM) · [Support the project](https://www.donationalerts.com/r/eneizem)

**Project authors:** ENEIZEM & OpenAI ChatGPT.
