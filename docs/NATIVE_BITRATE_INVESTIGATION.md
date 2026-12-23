# Native LHDC V5 bitrate investigation

This is the English summary of the [detailed Russian report](NATIVE_BITRATE_INVESTIGATION.ru.md).

## Verified platform and current result

Target: Xiaomi Redmi Note 12 Pro 4G, codename sweet, Qualcomm SM7150, Android 13 / SDK 33, HyperOS V816.0.34.0.THGMIXM. The connected headphones support LHDC V5 and advertise up to 1 Mbps on this codec.

The Settings-to-codec forward mapping is fixed by the separate LSPosed module. A 900-kbit/s selection is translated to codecSpecific1=0x8007 and reaches BluetoothA2dp, A2dpService, A2dpCodecConfig and A2dpNativeInterface. The JNI wrapper returns true. However, the subsequent active codec event remains codecSpecific1=0x8003. Actual 900-kbit/s operation is not confirmed.

## Settings APK analysis

Settings.apk is /system_ext/priv-app/Settings/Settings.apk (SHA-256 74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1). In MT Manager, classes2.dex was examined using DEX Editor+. Classes:
- BluetoothLHDCAudioQualityPreferenceController
- BluetoothA2dpConfigStore

The controller calls findIndexOfValue(), which returns the selected row position (0–4), then ORs it with 0x8000. It does not use the entryValues numeric value as the LHDC quality index. ConfigStore stores and forwards the value unchanged.

The forward mapping is [3,5,6,7,9] for menu rows 0–4:
- 256 → 0x8003
- 400 → 0x8005
- 500/560 → 0x8006
- 900 → 0x8007
- Auto → 0x8009

resources.arsc was examined in MT Manager using the standard ARSC Editor (not ARSC Editor+). IDs: 0x7f030065 values, 0x7f030064 titles, 0x7f030063 summaries. The Smali builds visible labels separately; the second visible row is created with string argument 0x190 (400). Editing only the values array would not fix the position-vs-quality-index bug. Settings.apk was not edited, resigned or installed.

## Bluetooth library map

The detailed report lists all files and roles. Two additional stock QTI ELF copies are stored in the root of ENEIZEM/lhdc: libbluetooth_qti.so (ELF64 AArch64) and libbluetooth_qti2.so (ELF32 ARM). Compared with qti64_patched.so and qti32_patched.so, they differ only at the whitelist patch sites: 4 bytes at 0x48E228 (64-bit) and 6 bytes at 0x2EB9C2 (32-bit). They are offline stock comparison samples, not the active mapped library. The live process maps also showed generated interface libraries vendor.qti.hardware.bluetooth.audio-V1-ndk.so, android.hardware.bluetooth.audio-V2-ndk.so and android.hardware.bluetooth@1.0.so / @1.1.so; these are transport/interface wrappers, not LHDC encoder algorithms.

Key paths in the live com.android.bluetooth maps:
- /system_ext/lib64/libbluetooth_qti.so — QTI A2DP/native codec configuration and caller-side codec adaptation.
- /system/lib64/libbluetooth_qti_jni.so — Java/native bridge; Java-side preference reaches this boundary.
- /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so and @2.0.so — HIDL provider/port wrappers, not the encoder algorithm.
- /system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so — legacy QTI interface wrappers.
- /system/lib64/liblhdcv5BT_enc.so — Bluetooth-facing LHDC V5 encoder API.
- /system/lib64/liblhdcv5.so — Savitech LHDC V5 encoder implementation.
- /system/lib64/liblhdcBT_enc.so and /system/lib64/liblhdc.so — legacy LHDC libraries, distinct from the V5 encoder path.
- /vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so — QTI HCI UART HAL; controller transport/firmware, not bitrate logic.

The five wrappers in lhdc-bins and the four encoder libraries in lhdc-analysis were inspected as ELF files. The V5 BT encoder sample exports lhdcv5BT_set_bitrate, lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate, lhdcv5BT_get_bitrate and lhdcv5BT_adjust_bitrate. The sample ELF virtual addresses are not file offsets or live addresses.

SHA-256 was recomputed from all four ELF binaries in lhdc-analysis and matches the corresponding device hashes recorded in lhdc-v5-diag/device.txt, including both V5 files. The current repository samples are therefore byte-identical to the files referenced by that diagnostic capture. Still distinguish ELF virtual addresses from file offsets and runtime addresses; verify the exact file hash and ELF load bias before native hooking or patching.

## Native encoder log observation

The passive diagnostic capture in ENEIZEM/lhdc/lhdc-v5-diag shows:
- Peer maximum bitrate: 1000 Kbps; peer minimum: 64 Kbps.
- At a 900-kbit/s selection, QTI logs final quality HIGH (900 Kbps).
- The encoder max setter is called with LHDCV5_QUALITY_HIGH.
- The encoder target setter is called with LHDCV5_QUALITY_LOW3.
- The following active codec event still reports codecSpecific1=0x8003.

This separates maximum allowed bitrate from current target bitrate. The exact Kbps meaning of LOW3 has not yet been established for this device build; the enum label alone does not provide a numeric rate.

Older test files show separate active outcomes: after900_bluetooth.txt reports LOW_256 / 256000, while negotiate900_bluetooth.txt and 900reboot_bluetooth.txt report LOW_320 / 320000. These are separate captures and must not be conflated.

The raw diagnostic captures and ELF evidence archive are stored in `ENEIZEM/lhdc`, which is currently private on GitHub. Access to those files requires repository permissions; this public report includes the derived observations, runtime paths and hashes. Raw Bluetooth identifiers and vendor binaries are not reproduced here.

## Open native questions

The available evidence does not yet establish:
- how the incoming `codecSpecific1` and QTI quality mode are translated into `lhdcv5BT_set_bitrate` arguments;
- the numeric Kbps meanings of `LOW3` and `LOW4` for this exact encoder build;
- which native stage or callback produces active `codecSpecific1=0x8003` after `0x8007` reaches the JNI boundary;
- the relationship between target/max/min setters, ABR adjustment and `lhdcv5BT_get_bitrate` readback.

The exported V5 encoder functions and QTI string references identify the relevant native interfaces, but do not reveal the full call graph or runtime arguments. The detailed [native library map](NATIVE_LIBRARY_MAP.md) and [log analysis](LOG_FINDINGS.md) document the available evidence.
