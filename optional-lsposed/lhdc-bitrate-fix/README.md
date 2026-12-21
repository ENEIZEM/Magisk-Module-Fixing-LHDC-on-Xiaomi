# LHDC V5 Bitrate Fix (optional LSPosed module)

This is a separate, optional Xposed module for the tested target:

- Redmi Note 12 Pro 4G (2209116AG, sweet)
- Android 13 / SDK 33
- HyperOS V816.0.34.0.THGMIXM
- OPPO Enco X3s

It corrects a Settings preference mapping bug without modifying or re-signing Settings.apk.

## Mapping

The OEM menu has five rows: 256, 400, 500/560, 900 kbit/s and Auto. The stock controller uses the preference row position as the codec quality index. This module changes that mapping to:

| Menu value | LHDC quality index | codecSpecific1 |
|---|---:|---:|
| 256 kbit/s | 3 | 0x8003 |
| 400 kbit/s | 5 | 0x8005 |
| 500/560 kbit/s | 6 | 0x8006 |
| 900 kbit/s | 7 | 0x8007 |
| Auto | 9 | 0x8009 |

The reverse readback is mapped to the corresponding menu row. Values 0–2 are retained as display aliases for settings saved by the unpatched OEM mapper; index 4 is accepted as a compatibility alias for the second row.

## Installation and activation

1. Install the APK as a normal Android application.
2. Open LSPosed Manager → Modules.
3. Enable **LHDC V5 Bitrate Fix**.
4. Check that the only selected scope is com.android.settings.
5. Force-stop Settings or reboot.

The APK is not a Magisk module ZIP. LSPosed loads it as an installed Android app module. The xposedscope metadata recommends com.android.settings; the user still enables the module in LSPosed Manager.

## Compatibility

The project uses the legacy Xposed API 82 entry point. Current LSPosed v2.x supports both legacy and modern Xposed APIs; older compatible LSPosed releases also support API 82 modules. This does not imply that every unofficial fork or framework build is compatible.

No LSPosed module manager database is edited. The Magisk installer does not silently install or activate this APK.

## Safety and rollback

- The hook runs only in the com.android.settings process.
- It changes only the LHDC codecSpecific1 quality index at the Settings ConfigStore boundary and the corresponding menu readback.
- It does not modify Settings APK, vendor files, audio-policy XML, VINTF, offload properties or native encoder internals.
- To roll back, disable the module in LSPosed Manager and force-stop Settings or reboot.

## Validation status

GitHub Actions run 50860488595 completed successfully: Java compilation, mapping unit tests, APK assembly and artifact upload passed. The debug APK is available from the [workflow run](https://github.com/ENEIZEM/Magisk-Module-Fixing-LHDC-on-Xiaomi/actions/runs/50860488595). It has not yet been installed or runtime-tested on the target phone.

This is a debug-signed test build, not a stable release. A project-maintained release signing key has not been configured; a later build with a different signature may require uninstalling this test APK first.

Do not treat 900 kbit/s as confirmed until the outgoing request, Bluetooth readback and encoder runtime logs all agree.
