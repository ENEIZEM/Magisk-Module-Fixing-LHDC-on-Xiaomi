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

1. Disable or remove the older separate modules before installing: `lhdc5_sweet_whitelist_fix`, `lhdc_qti_policy_sweet`, and `lhdc_flag_test`. The installer marks these known module IDs disabled if it finds them.
2. Install `LHDC_Xiaomi_Sweet.zip` from **Magisk → Modules → Install from storage**.
3. Reboot.
4. Reconnect the OPPO Enco X3s.

Keep the earlier broken `LHDC_A2DP_Policy_Fix_sweet_v1.0` disabled. Do not enable multiple policy fixes at the same time.

### How to check

Open the Bluetooth details for the connected OPPO Enco X3s. Depending on the ROM interface, the device card may show **HD Audio** or the active codec. This is only a quick UI indication.

For a real status check, connect the headset, start music, and run:

```sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|BT A2DP|Handle:'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:'
```

Look for `codecName:LHDC V5`, `Current Codec: LHDC V5`, a non-zero handle for `bluetooth_qti`, and an active `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP` output. The encoder's `LHDC quality mode` and `LHDC transmission bitrate` fields are the evidence for the actual quality mode. A label in Settings or Developer options is not enough.

### Developer options and bitrate

Developer options on the tested build expose LHDC choices such as 256, 400, 500/560 and 900 kbit/s, plus adaptive quality. **The AOSP Developer options controller does not persist the custom A2DP codec choice to permanent storage:** it sends a preference for the active connection, then reads the negotiated codec state again when the Bluetooth service reconnects. This explains why the menu can revert after reconnect/reboot. It still does not explain why a 900 kbit/s request ended up at 256/320 kbit/s in our captures. See [the detailed source-level explanation](docs/RESEARCH.md#why-the-developer-options-codec-choice-resets).

The latest capture reports LHDC V5 at 48 kHz / 24-bit / stereo, but the actual encoder mode is **LOW_256 / 256000 bit/s**. A 900 kbit/s session has not yet been confirmed. The current research and the next safe investigation steps are documented in [Research](docs/RESEARCH.md).

### A2DP hardware offload warning

Do not confuse the Developer options item **“Disable Bluetooth A2DP hardware offload”** with the separate Magisk experiment that forced `persist.bluetooth.a2dp_offload.disabled=true`.

The forced property changed `A2dpOffloadEnabled` to false and caused the music output route to stop working on this phone. Reverting the property restored sound. That experiment is **not part of this module**. The module leaves offload-related properties untouched. The tested LHDC session used the software encoder even while the general A2DP offload service state was enabled.

### Rollback

Disable this module in Magisk and reboot. The feature XML, patched libraries and audio-policy file are systemless overlays; original vendor files are not overwritten. If audio routing fails, disable this module before trying any other audio modification.

## For developers

- [Developer notes and binary patch details](docs/DEVELOPER.md)
- [Research log, failed experiments and current bitrate status](docs/RESEARCH.md)
- [Porting checklist](docs/PORTING.md)
- [Changelog](CHANGELOG.md)
- [Custom project license](LICENSE)

The Qualcomm libraries are proprietary vendor binaries and are not committed as public source files. The patcher requires the original libraries from the exact tested firmware, checks their SHA-256 hashes, applies the instruction changes and verifies the output hashes. See the developer notes before attempting a port.

## Updates

Magisk reads the update metadata from [update.json](update.json). The configured release asset is `LHDC_Xiaomi_Sweet.zip`; the project release page must contain that asset for in-app updates to work.

## Screenshots

The diagram below summarizes the LHDC-related Developer options visible on the tested build. It is a schematic reference, not a screenshot. The UI shows a requested quality mode; it does not measure the actual transmitted bitrate.

![Schematic of LHDC developer settings](docs/images/lhdc-settings-overview.svg)

## Contact and support

[Telegram: @ENEIZEM](https://t.me/ENEIZEM) · [Support the project](https://www.donationalerts.com/r/eneizem)

**Project authors:** ENEIZEM & OpenAI ChatGPT. Third-party Qualcomm, Xiaomi, Savitech and OPPO code and trademarks remain subject to their own licenses and terms.
