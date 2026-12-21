LHDC V5 Fix for Xiaomi sweet — v1.1.0

TARGET
- Redmi Note 12 Pro 4G, model 2209116AG, codename sweet
- Qualcomm SM7150
- Android 13 / SDK 33
- HyperOS build V816.0.34.0.THGMIXM
- Validated headset: OPPO Enco X3s

THREE FIXES
1. Systemless Xiaomi feature flag: /product/etc/device_features/sweet.xml, support_lhdc=false -> true. support_lhdc_offload is not changed.
2. ARM32 and ARM64 Qualcomm libbluetooth_qti.so whitelist patch. The installer locates either the exact original or an already-patched library on the device by SHA-256. It patches only original inputs, verifies the final hashes and rejects unknown binaries.
3. Systemless QTI A2DP audio-policy correction: removes the unloadable legacy a2dp module and duplicate primary A2DP output ports/routes, then includes the existing vendor bluetooth_qti policy.

The package does not contain Qualcomm proprietary libraries. The patches are generated from the matching libraries already on the target phone. No physical /vendor file or VINTF entry is modified. The module does not change Bluetooth A2DP hardware-offload settings or bitrate properties.

INSTALL
Install this ZIP from Magisk -> Modules -> Install from storage. The installer is locked to the exact device and ROM listed above. It aborts if the original ARM32/ARM64 libraries do not match the recorded SHA-256 hashes or if required audio-policy files are missing. Reboot after successful installation, then reconnect the headset.
A clean installation needs only this module. When upgrading from an earlier test setup, disable or remove previous standalone LHDC / A2DP audio-policy overlays and reboot first. The installer does not inspect or disable other module IDs.

VERIFY
Connect OPPO Enco X3s and play music. The Bluetooth device row may show LHDC or HD Audio (the exact label varies by ROM). Confirm the active codec and route with:
  adb shell dumpsys bluetooth_manager
  adb shell dumpsys media.audio_policy
  adb shell dumpsys media.audio_flinger
The encoder's LHDC quality mode / transmission bitrate fields determine the actual rate. A recent 900-kbit/s Developer-options selection sent `codecSpecific1=0x8003` to the Bluetooth service and the resulting dump reported LOW_256 / 256000 bit/s. A sustained 900-kbit/s stream is not claimed by this release.

ROLLBACK
Disable this module in Magisk and reboot. All changes are systemless overlays. Keep a recovery/safe-mode route available before installing a device-specific audio module.

LICENSE
The project license applies to original project files only. Qualcomm/Xiaomi vendor libraries remain third-party proprietary components and are not redistributed in this ZIP.
