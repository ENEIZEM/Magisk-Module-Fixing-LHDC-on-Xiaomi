**Languages**: [English](README.md) | [Русский](README.ru.md)

# LHDC V5 Fix for Xiaomi Redmi Note 12 Pro 4G (sweet)

A Magisk module and research project for enabling the existing LHDC V5 software-encoding path on the Xiaomi Redmi Note 12 Pro 4G. It combines three device-specific fixes: Xiaomi's LHDC feature flag, Qualcomm's LHDC V5 device whitelist, and the QTI A2DP audio-policy route.

> [!WARNING]
> **The current package is verified only for this exact configuration:** Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`, Qualcomm SM7150, Android 13 / SDK 33, HyperOS build `V816.0.34.0.THGMIXM`. Do not flash it on another device or ROM build. The Bluetooth libraries are build-specific.
>
> Keep a way to disable Magisk modules from recovery or safe mode. This release does not claim that 900 kbit/s is working.

## For users

### What the module changes

1. **Xiaomi feature flag:** systemlessly overlays `/product/etc/device_features/sweet.xml` and changes only `support_lhdc=false` to `true`. It does not add or change `support_lhdc_offload`.
2. **Qualcomm whitelist:** patches the ARM32 and ARM64 `libbluetooth_qti.so` so the `sweet` product is not rejected by the LHDC V5 device-support check.
3. **A2DP routing:** removes the broken/unloadable legacy `a2dp` policy module and duplicate A2DP output declarations from `primary`, then includes the vendor's existing `bluetooth_qti` policy.

All modifications are systemless Magisk overlays. The module does not write directly to `/vendor`, replace the QTI HAL, modify VINTF, add a new encoder, or change Bluetooth offload properties.

### Compatibility

- Device: Xiaomi Redmi Note 12 Pro 4G, `2209116AG`, `sweet`.
- SoC: Qualcomm SM7150.
- OS: Android 13 / SDK 33.
- ROM build: `V816.0.34.0.THGMIXM`.
- Tested headset: OPPO Enco X3s.
- Requires Magisk 20.4 or newer.

### Installation

1. Install `LHDC_Xiaomi_Sweet.zip` from **Magisk → Modules → Install from storage**.
2. Reboot.
3. Reconnect the OPPO Enco X3s.

A clean installation needs only this module. When migrating from an earlier test setup, first disable or remove any previous standalone LHDC / A2DP audio-policy overlays and reboot. Do not stack two audio-policy fixes.

### How to check

Open Bluetooth settings and look at the connected OPPO Enco X3s row/details. The ROM may show an **LHDC** or **HD Audio** label next to the headset; the exact wording depends on the system UI. Treat this as a quick indication, not bitrate proof.

For a real status check, connect the headset, start music, and run:

```sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|BT A2DP|Handle:'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:'
```

Look for `codecName:LHDC V5`, `Current Codec: LHDC V5`, a non-zero handle for `bluetooth_qti`, and an active `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP` output. The encoder's `LHDC quality mode` and `LHDC transmission bitrate` fields are the evidence for the actual quality mode. A label in Settings or Developer options is not enough.

### Developer options and bitrate

Developer options expose fixed LHDC quality choices and an adaptive option, but on this firmware they are **not a reliable way to keep a fixed bitrate**. The chosen value is not persisted across Bluetooth reconnection, and the menu can return to adaptive. A menu selection is not proof of the active encoder bitrate; check the runtime `LHDC quality mode` and `LHDC transmission bitrate` fields. The latest capture showed 320 kbit/s, not 900 kbit/s. See [the detailed source-level explanation](docs/RESEARCH.md#why-the-developer-options-codec-choice-resets).

The latest immediate test shows that selecting 900 kbit/s in Developer options calls the A2DP preference API, but the Bluetooth service receives `codecSpecific1=0x8003` and reports **LOW_256 / 256000 bit/s**. A vendor parser line prints `HIGH (900 Kbps)`, but the final codec configuration and encoder status do not confirm a 900-kbit/s stream. The current research and the next safe investigation steps are documented in [Research](docs/RESEARCH.md).

### Rollback

Disable this module in Magisk and reboot. The feature XML, patched libraries and audio-policy file are systemless overlays; original vendor files are not overwritten. If audio routing fails, disable this module before trying any other audio modification.

## For developers

- [Developer notes and binary patch details](docs/DEVELOPER.md)
- [Research log, failed experiments and current bitrate status](docs/RESEARCH.md)
- [Porting checklist](docs/PORTING.md)
- [Custom project license](LICENSE)

The proprietary Qualcomm libraries are not distributed. During installation, the module locates either the exact original or an already-patched ARM32/ARM64 copy by SHA-256. It applies the byte patch only to original files, verifies both resulting hashes and aborts on unknown binaries. The installer does not require or inspect any earlier test-module IDs. See the developer notes before attempting a port.

## Updates

Magisk reads the update metadata from [update.json](update.json). The configured release asset is `LHDC_Xiaomi_Sweet.zip`; the project release page must contain that asset for in-app updates to work.

## Contact and support

[Telegram: @ENEIZEM](https://t.me/ENEIZEM) · [Support the project](https://www.donationalerts.com/r/eneizem)

**Project authors:** ENEIZEM & OpenAI ChatGPT. Third-party Qualcomm, Xiaomi, Savitech and OPPO code and trademarks remain subject to their own licenses and terms.
