LHDC V5 Fix for Xiaomi sweet — v1.1.0

TARGET
- Redmi Note 12 Pro 4G, model 2209116AG, codename sweet
- Qualcomm SM7150
- Android 13 / SDK 33
- HyperOS build V816.0.34.0.THGMIXM
- Validated headset: headphones supporting LHDC V5 and up to 1 Mbps on this codec

THREE FIXES
1. Systemless Xiaomi feature flag: /product/etc/device_features/sweet.xml, support_lhdc=false -> true. support_lhdc_offload is not changed.
2. ARM32 and ARM64 Qualcomm libbluetooth_qti.so whitelist patch. The installer verifies the original or already-patched library by SHA-256, applies the patch only to known original inputs, verifies the final hashes and rejects unknown binaries.
3. Systemless QTI A2DP audio-policy correction: removes the unloadable legacy a2dp module and duplicate primary A2DP output ports/routes, then includes the existing vendor bluetooth_qti policy.

The package does not contain Qualcomm proprietary libraries. The patches are generated from matching libraries on the target phone. No physical /vendor file or VINTF entry is modified. The module does not change Bluetooth A2DP hardware-offload settings or bitrate properties.

INSTALL
Install this ZIP from Magisk -> Modules -> Install from storage. The installer is locked to the exact device and ROM listed above. It aborts if the library hashes or required audio-policy structure do not match. Reboot after installation, then reconnect the headset.
A clean installation needs only this module. Before migrating from an earlier test setup, disable or remove previous standalone LHDC / A2DP audio-policy overlays and reboot.

VERIFY
Connect headphones supporting LHDC V5 and up to 1 Mbps on this codec and play music. The Bluetooth device row may show LHDC or HD Audio; the exact label varies by ROM. Confirm the active codec and route with:
  adb shell dumpsys bluetooth_manager
  adb shell dumpsys media.audio_policy
  adb shell dumpsys media.audio_flinger
The encoder's quality mode and transmission bitrate determine the active rate. In a 900-kbit/s selection test, the corrected Java request reached the Bluetooth JNI boundary as codecSpecific1=0x8007, but the next active codec event remained 0x8003 and the encoder reported LOW_256 / 256000 bit/s. Native QTI logs show maximum LHDCV5_QUALITY_HIGH and current target LHDCV5_QUALITY_LOW3; these are separate parameters. A sustained 900-kbit/s stream is not confirmed. See the native bitrate report in the main project documentation.

ROLLBACK
Disable this module in Magisk and reboot. All changes are systemless overlays. Keep a recovery/safe-mode route available before installing a device-specific audio module.

LICENSE
The project license applies to original project files only. Qualcomm/Xiaomi vendor libraries remain third-party proprietary components and are not redistributed in this ZIP.
