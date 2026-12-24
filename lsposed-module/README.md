**Languages**: [English](README.md) | [Русский](README.ru.md)

# LHDC V5 Bitrate Fix — optional LSPosed module

A separate Android APK module for the tested Redmi Note 12 Pro 4G build. It is not a Magisk ZIP and is not included in the base Magisk package.

## Target

- Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`
- Android 13 / SDK 33
- HyperOS `V816.0.34.0.THGMIXM`
- headphones supporting LHDC V5 and up to 1 Mbps on this codec
- LSPosed v2.2.3; legacy Xposed API 82

The module checks the target build before enabling its hooks. Its recommended LSPosed scope includes both `com.android.settings` and `com.android.bluetooth`.

## Module responsibilities and current build boundary

The OEM Settings controller uses the selected menu row position as the LHDC quality index. For this ROM, the menu-to-codec mapping is:

| Menu row | LHDC quality index | `codecSpecific1` |
|---|---:|---:|
| 256 kbit/s | 3 | `0x8003` |
| 400 kbit/s | 5 | `0x8005` |
| 500/560 kbit/s | 6 | `0x8006` |
| 900 kbit/s | 7 | `0x8007` |
| Auto | 9 | `0x8009` |

The reverse mapping is implemented in source, but the reader hook was not found on this ROM's Settings controller. Reverse UI readback is therefore not yet runtime-verified. Forward mapping and reverse UI readback are parts of one Settings-mapping feature; both directions must not be described as runtime-verified.

## Installation and scope

1. Install the APK as a normal Android application.
2. Open LSPosed Manager → Modules.
3. Enable **LHDC V5 Bitrate Fix**.
4. Select both `com.android.settings` and `com.android.bluetooth` in Scope.
5. Force-stop Settings and Bluetooth or reboot.

The APK is enabled manually in LSPosed Manager. The base Magisk installer does not install it or edit LSPosed Manager's private data.

## Runtime validation

The `0.3.0-diagnostics` APK was installed and tested on the target phone.

- Selecting 256 at 23:11:40.681 mapped `0x8000 → 0x8003`. Bluetooth then reported active `0x8003`; the HCI media stream changed from 427-byte packets at 10-ms cadence to 671-byte packets at 20-ms cadence, consistent with roughly 260 kbit/s. The A2DP state log recorded STOPPED then STARTED about one second later.
- Selecting 900 at 23:11:50.671 mapped the Settings value `0x8003 → 0x8007`. The value `0x8007` reached BluetoothA2dp, A2dpService, A2dpCodecConfig and A2dpNativeInterface. The Java/JNI wrapper returned `true`.
- In the Java-only test, the next active codec event still reported `0x8003`; HCI packet size/cadence remained unchanged, and the dump reported `LOW_256 / 256000`. A separate Frida in-memory test (not an APK feature) later corrected QTI normalization: encoder setters received max=7, min=0 and target=7, all with status 0. A separate dump reported active `codecSpecific1=0x8007`, `HIGH_900 / 900000`.

**Conclusion:** the current APK confirms the Settings-mapping feature only. Native zero-limit normalization has been localized and runtime-tested separately through Frida on the already whitelist-patched ARM64 QTI library, but it is **not yet integrated into the APK**. Integration would require a native/JNI helper inside `com.android.bluetooth`, guarded by SHA/build/ABI and eight byte checks, and triggered after QTI loads but before the first normalizer call. The QTI-reported `900000` agrees with active `0x8007`, but post-patch HCI/RTP throughput has not been independently measured; 1 Mbps has not been tested.

See the full [runtime diagnostics report](../docs/LSPOSED_RUNTIME_DIAGNOSTICS.md) and [native bitrate investigation](../docs/NATIVE_BITRATE_INVESTIGATION.md).

## Known diagnostic limitations

- The reader hook for the current Settings row is not found on `BluetoothQualityDialogPreferenceController`; reverse readback is pending.
- A diagnostic hook attempt on the abstract base `writeConfigurationValues(int)` fails, as expected for an abstract method. The concrete controller override is hooked and works; the abstract attempt should be skipped in a cleanup build.
- `isSelectable=true` and a successful return from the Java/JNI wrapper do not confirm that a particular LHDC quality index became active.

## Safety and rollback

- Settings and Bluetooth hooks are limited to the exact tested device/build.
- Bluetooth hooks in the current APK are observational; they do not force encoder internals or alter callback values.
- The current APK does not modify or re-sign Settings.apk, vendor files, audio-policy XML, VINTF, offload properties or native encoder memory. The Frida runtime patch is a separate diagnostic script, not part of this APK.
- To roll back, disable the module in LSPosed Manager and force-stop Settings/Bluetooth or reboot.

This is a debug-signed diagnostic build, not a stable public release. A future APK signed with a different debug key may require uninstalling the previous debug build before installing it.
