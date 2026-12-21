**Languages**: [English](README.md) | [Русский](README.ru.md)

# Unified LHDC V5 Compatibility Module for Xiaomi (sweet)

A device-specific Magisk module that combines the two tested LHDC compatibility changes for the Xiaomi Redmi Note 12 Pro 4G (`sweet`). An optional, disabled-by-default A2DP-offload property experiment is retained for diagnostics.

> [!WARNING]
> **This package is built for one exact device/build:** Redmi Note 12 Pro 4G (`2209116AG`, codename `sweet`), Android 13 / SDK 33, HyperOS build `V816.0.34.0.THGMIXM`. Do not flash it on another Xiaomi model, a different codename, or another ROM build. The patched Qualcomm libraries are extracted from and matched to this exact build.
>
> The module is experimental. Keep a way to disable Magisk modules from safe mode or recovery. It does not guarantee a 900 kbit/s LHDC link.

## For users

### What it does

1. Applies a systemless patch to both ARM64 and ARM32 copies of Qualcomm `libbluetooth_qti.so`, changing the `is_support_lhdc5()` device-whitelist result so `sweet` is not rejected by that check.
2. Rebuilds the active audio-policy XML as a Magisk overlay: removes the non-loadable legacy `a2dp` module and duplicate A2DP ports/routes from `primary`, then includes the vendor-provided `bluetooth_qti` audio policy.
3. Keeps the old A2DP-offload property test as an **opt-in experiment**. It is off by default and does not change properties during a normal installation.

The module does not replace the QTI audio HAL, add a new encoder, edit files directly in `/vendor`, modify VINTF, or enable LHDC hardware offload.

### Compatibility

- Device: Xiaomi Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`.
- Build tested: `V816.0.34.0.THGMIXM`, Android 13 / SDK 33.
- Headphones used for validation: OPPO Enco X3s.
- Requires Magisk. Install from the Magisk app.

### Installation

1. Disable or remove the older separate modules before rebooting with this package: `lhdc5_sweet_whitelist_fix`, `lhdc_qti_policy_sweet`, and the experimental `lhdc_flag_test`. The installer also marks these known module IDs disabled when it finds them.
2. Install the unified ZIP in **Magisk → Modules → Install from storage**.
3. Reboot once installation completes.
4. Reconnect the OPPO Enco X3s.

Do not enable the old broken `LHDC_A2DP_Policy_Fix_sweet_v1.0` together with this module.

### How to check that LHDC V5 is active

In Bluetooth settings, open the connected OPPO Enco X3s device card and check the HD-audio / codec line. It should indicate **LHDC V5** (the exact UI wording varies by ROM). This is a useful quick check, but the Developer options codec dropdown alone is not proof that the active encoder uses a particular quality mode.

For a stronger check, with the headphones connected and music playing, run:

```sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|BT A2DP|Handle:'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:'
```

Expected signs are `codecName:LHDC V5`, `Current Codec: LHDC V5`, a non-zero `bluetooth_qti` HAL handle, and an active `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP` output. The bitrate is reported separately by `LHDC quality mode` and `LHDC transmission bitrate`.

### Developer options and bitrate note

The Android Developer options menu offers LHDC choices such as 256, 400, 500, 900 kbit/s and adaptive quality on this build. **Those controls are not reliable persistent bitrate controls on this phone.** Previous captures after selecting 900 showed actual encoder modes of 256 or 320 kbit/s instead. No 900 kbit/s session has yet been confirmed. Do not interpret “Best possible (adaptive bitrate)” or a visible 900 option as proof of the current transmitted bitrate.

The next bitrate work is tracked separately in [the research notes](docs/RESEARCH.md). The module's current proven scope is LHDC V5 availability and working A2DP routing—not a fixed bitrate.

### Rollback

Disable this module in Magisk and reboot. The patched libraries and audio-policy file are systemless overlays; the underlying vendor files are not overwritten. If Bluetooth or audio behaves incorrectly, disable this module first. Remove or disable the old standalone modules rather than enabling two policy fixes at once.

### Optional offload-property experiment

`module/offload_flag_test.conf` contains `0` by default. Changing it to `1` enables the preserved `resetprop` experiment for `persist.bluetooth.a2dp_offload.disabled`. This is not part of the verified LHDC fix and can affect other Bluetooth codecs. Leave it at `0` unless explicitly testing that property and recording before/after state.

## For developers

- [Developer notes and reproducible binary patch](docs/DEVELOPER.md)
- [Research log and diagnostic chronology](docs/RESEARCH.md)
- [Porting checklist](docs/PORTING.md)
- [Changelog](CHANGELOG.md)
- [Custom project license](LICENSE)

The Qualcomm shared libraries are vendor-proprietary binaries. They are intentionally **not committed to this public source repository**. The build tool takes the exact original libraries pulled from the target phone, checks their SHA-256 hashes, applies the documented instruction patches, verifies the patched hashes, and packages them into the installable ZIP. See the developer notes.

## Updates

The module points Magisk's update checker to `update.json`. The ZIP URL is configured for the project's GitHub Releases. An update becomes available through Magisk only after the maintainer publishes the matching ZIP asset under the documented release filename.

## Credits

Project owner and device tester: **ENEIZEM**. AI-assisted research, documentation and tooling contribution: **OpenAI ChatGPT**. Qualcomm and Android components remain the property of their respective rights holders.
