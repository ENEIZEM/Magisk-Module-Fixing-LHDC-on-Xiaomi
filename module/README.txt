LHDC V5 Fix for Xiaomi sweet — v1.1.0

TARGET
- Redmi Note 12 Pro 4G, model 2209116AG, codename sweet
- Qualcomm SM7150
- Android 13 / SDK 33
- HyperOS build V816.0.34.0.THGMIXM
- Validated with OPPO Enco X3s

WHAT IT DOES
1. Systemless overlay: /product/etc/device_features/sweet.xml, support_lhdc=false -> true.
2. ARM32 and ARM64 Qualcomm libbluetooth_qti.so whitelist patch.
3. Systemless audio-policy overlay: removes the unloadable legacy a2dp module and duplicate primary A2DP outputs, then includes the existing vendor bluetooth_qti policy.

It does NOT edit /vendor or VINTF, add an encoder, change support_lhdc_offload, or set persist.bluetooth.a2dp_offload.disabled.

INSTALL
Install this ZIP from Magisk -> Modules -> Install from storage. Reboot after installation succeeds.
The installer disables the known older standalone module IDs to avoid duplicate overlays.
Keep the old broken LHDC_A2DP_Policy_Fix_sweet_v1.0 disabled.

VERIFY
Connect OPPO Enco X3s and play music. Inspect the Bluetooth device card for HD Audio / LHDC, then verify the active codec, encoder quality and bitrate via:
adb shell dumpsys bluetooth_manager
See docs/RESEARCH for the exact filters and evidence.

Developer-options quality choices do not reliably persist on this firmware. The latest capture showed LHDC V5 LOW_256 / 256000 bit/s, not 900 kbit/s. A fixed 900 kbit/s session is not claimed or guaranteed by this release.

A2DP OFFLOAD
Do not force persist.bluetooth.a2dp_offload.disabled=true. That experiment disabled the general A2DP offload service state and broke music routing on the tested phone. This module leaves all offload properties untouched.

ROLLBACK
Disable this module in Magisk and reboot. All changes are systemless overlays.

LICENSE
The project license applies to original project files only. Qualcomm/Xiaomi vendor libraries remain third-party proprietary components and are subject to their respective licenses.
