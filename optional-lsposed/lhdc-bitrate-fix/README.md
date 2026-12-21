# LHDC V5 Bitrate Fix (optional LSPosed module)

This is a separate, optional Xposed module for the tested target:

- Redmi Note 12 Pro 4G (2209116AG, sweet)
- Android 13 / SDK 33
- HyperOS V816.0.34.0.THGMIXM
- OPPO Enco X3s

It corrects the Settings preference mapping bug and includes read-only diagnostics in Settings and the Bluetooth service process. It does not modify or re-sign Settings.apk.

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

## Diagnostics

In **com.android.settings**, the module logs:
- process name, PID/UID, ROM identity and application ClassLoader;
- both ClassLoader.loadClass overloads and direct probes for known Bluetooth Settings classes;
- ConfigStore setter input and mapped value;
- createCodecConfig result;
- the actual BluetoothA2dp.setCodecConfigPreference(BluetoothDevice, BluetoothCodecConfig) call, full codec parameters, throwable and short caller stack.

In **com.android.bluetooth**, the module installs read-only hooks for:
- A2dpService.setCodecConfigPreference(BluetoothDevice, BluetoothCodecConfig);
- A2dpCodecConfig.setCodecConfigPreference(...), including the current configuration, requested configuration, selectable capability list and Android's isCodecConfigSelectable result;
- A2dpNativeInterface.setCodecConfigPreference(...), including the array sent toward native;
- A2dpStateMachine.processCodecConfigEvent(BluetoothCodecStatus), logging incoming, previous and resulting codec configurations;
- A2dpService.codecConfigUpdated, logging the codec configuration and broadcast flag.

The Bluetooth-process hooks do not modify arguments or results. They are intended to locate the first stage where a Settings request is absent, rejected, or not reflected in the active codec state.

## Installation and activation

1. Install the APK as a normal Android application.
2. Open LSPosed Manager → Modules.
3. Enable **LHDC V5 Bitrate Fix**.
4. Select both **com.android.settings** and **com.android.bluetooth** in Scope.
5. Force-stop Settings and Bluetooth from LSPosed Manager, or reboot.

The APK is not a Magisk module ZIP. LSPosed loads it as an installed Android app module. The main Magisk module is not modified by this optional project.

## Compatibility

The project uses the legacy Xposed API 82 entry point. Current LSPosed v2.x supports both legacy and modern Xposed APIs; older compatible LSPosed releases also support API 82 modules. This does not imply that every unofficial fork or framework build is compatible.

No LSPosed module manager database is edited. The Magisk installer does not silently install or activate this APK.

## Safety and rollback

- Settings hooks are limited to the known target build and to LHDC-specific menu/configuration methods.
- Bluetooth hooks are read-only and limited to the known target build.
- The module does not modify Settings APK, vendor files, audio-policy XML, VINTF, offload properties or native encoder internals.
- To roll back, disable the module in LSPosed Manager and force-stop Settings and Bluetooth or reboot.

## Validation status

The 0.2.0 diagnostics build compiled, passed mapping unit tests, assembled and uploaded. The 0.3.0 request-path build still needs CI validation and runtime testing on the target phone.

This is a debug-signed test build, not a stable release. A later build with a different signature may require uninstalling the previous debug APK first.

Do not treat 900 kbit/s as confirmed until the Settings API request, Bluetooth service/native handoff, resulting codec state and encoder runtime logs all agree.
