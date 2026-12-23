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

The detailed report lists all files and roles. Two stock QTI ELF comparison copies were analyzed: libbluetooth_qti.so (ELF64 AArch64) and libbluetooth_qti2.so (ELF32 ARM). Compared with qti64_patched.so and qti32_patched.so, they differ only at the whitelist patch sites: 4 bytes at 0x48E228 (64-bit) and 6 bytes at 0x2EB9C2 (32-bit). They are offline stock comparison samples, not the active mapped library. The live process maps also showed generated interface libraries vendor.qti.hardware.bluetooth.audio-V1-ndk.so, android.hardware.bluetooth.audio-V2-ndk.so and android.hardware.bluetooth@1.0.so / @1.1.so; these are transport/interface wrappers, not LHDC encoder algorithms.

Key paths in the live com.android.bluetooth maps:
- /system_ext/lib64/libbluetooth_qti.so — QTI A2DP/native codec configuration and caller-side codec adaptation.
- /system/lib64/libbluetooth_qti_jni.so — Java/native bridge; Java-side preference reaches this boundary.
- /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so and @2.0.so — HIDL provider/port wrappers, not the encoder algorithm.
- /system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so — legacy QTI interface wrappers.
- /system/lib64/liblhdcv5BT_enc.so — Bluetooth-facing LHDC V5 encoder API.
- /system/lib64/liblhdcv5.so — Savitech LHDC V5 encoder implementation.
- /system/lib64/liblhdcBT_enc.so and /system/lib64/liblhdc.so — legacy LHDC libraries, distinct from the V5 encoder path.
- /vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so — QTI HCI UART HAL; controller transport/firmware, not bitrate logic.

The five Bluetooth interface/HAL libraries and four encoder libraries were inspected as ELF files. The V5 BT encoder sample exports lhdcv5BT_set_bitrate, lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate, lhdcv5BT_get_bitrate and lhdcv5BT_adjust_bitrate. The sample ELF virtual addresses are not file offsets or live addresses.

SHA-256 was independently recomputed from all four analyzed encoder ELF files and matches the corresponding device hashes recorded in the diagnostic metadata, including both V5 libraries. The analyzed files are therefore byte-identical to the binaries recorded on the device. Still distinguish ELF virtual addresses from file offsets and runtime addresses; verify the exact file hash and ELF load bias before native hooking or patching.

## Native encoder log observation

The passive diagnostic capture shows:
- Peer maximum bitrate: 1000 Kbps; peer minimum: 64 Kbps.
- At a 900-kbit/s selection, QTI logs final quality HIGH (900 Kbps).
- The encoder max setter is called with LHDCV5_QUALITY_HIGH.
- The encoder target setter is called with LHDCV5_QUALITY_LOW3.
- The following active codec event still reports codecSpecific1=0x8003.

This separates maximum allowed bitrate from current target bitrate. The exact Kbps meaning of LOW3 has not yet been established for this device build; the enum label alone does not provide a numeric rate.

Older test files show separate active outcomes: after900_bluetooth.txt reports LOW_256 / 256000, while negotiate900_bluetooth.txt and 900reboot_bluetooth.txt report LOW_320 / 320000. These are separate captures and must not be conflated.

The underlying captures may contain Bluetooth identifiers and vendor binaries; this report records only the relevant derived observations, runtime paths and hashes.

## Open native questions

The available evidence does not yet establish:
- how the incoming `codecSpecific1` and QTI quality mode are translated into `lhdcv5BT_set_bitrate` arguments;
- the numeric Kbps meanings of `LOW3` and `LOW4` for this exact encoder build;
- which native stage or callback produces active `codecSpecific1=0x8003` after `0x8007` reaches the JNI boundary;
- the relationship between target/max/min setters, ABR adjustment and `lhdcv5BT_get_bitrate` readback.

The exported V5 encoder functions and QTI string references identify the relevant native interfaces, but do not reveal the full call graph or runtime arguments. The detailed [native library map](NATIVE_LIBRARY_MAP.md) and [log analysis](LOG_FINDINGS.md) document the available evidence.

## 10. Clarification from the new live dump and numeric bitrate (2026-12-23)

The new Bluetooth dump confirms, for this firmware at 48 kHz:
- active codecSpecific1 is 0x8003;
- LHDC V5 quality mode is LOW_256;
- the transmission-bitrate field is 256000, representing 256 kbit/s in this output;
- Config is 48000 / 24 / stereo and playback is active.

The history in this dump shows a transition from 0x8004 at 23:57:54.243/23:57:55.160 to 0x8003 at 23:59:00.873 and later. Earlier independent captures with 0x8004 reported LOW_320 / 320 kbit/s. Combined with the earlier QTI logcat where the target setter received LOW3 for a 900-kbit/s request, this establishes a cross-capture correlation LOW3 → 0x8003 → LOW_256 / 256 kbit/s and LOW4 → 0x8004 → LOW_320 / 320 kbit/s. The earlier “numeric mapping unknown” note is therefore refined for the tested 48-kHz runtime, but this mapping is not claimed to be universal across builds/sample rates.

The new dump separately reports TxQueue flushed/dropped/dropouts = 0/0/0, underflow = 1 and 1440 underflow bytes; PCM read bytes differ by 1440. Do not interpret encoder Packet counts expected/dropped = 0/2266 as 2266 lost packets: its semantics are not established and it differs from the separate TxQueue drop counters.

The user's SHA-256 values for three runtime libraries and the PID are recorded in [LOG_FINDINGS](LOG_FINDINGS.md). The maps failure is explained by an empty PID variable in the Windows CMD → su -c command; see the corrected two-step example in the log report.

Reproducible read-only analysis uses [tools/inspect_bt_dump.py](../tools/inspect_bt_dump.py); ELF metadata/disassembly uses [tools/inspect_elf.py](../tools/inspect_elf.py) and llvm-objdump. The raw Bluetooth dump and proprietary ELF binaries were not added to the repository.

### Addendum: 48-kHz backend lookup table

The statically extracted g_bitrate_table_48k in backend liblhdcv5.so contains index 3 → 256 and index 4 → 320 (table units are kbit/s). This agrees with live dumpsys captures reporting LOW_256 / 256 kbit/s and LOW_320 / 320 kbit/s. The table is a build-specific reference array; it does not replace runtime readback and does not establish identical behavior at another sample rate. Re-extract it with [tools/extract_elf_tables.py](../tools/extract_elf_tables.py).
## 2026-12-24 capture: capabilities are not the active bitrate

The new dumpsys shows mCodecSpecific1=0x8003 in every recorded active LHDC V5 mCodecConfig event, while separate mCodecsLocalCapabilities and mCodecsSelectableCapabilities entries contain 0x8004. The active encoder state is LOW_256 / 256000 at 48 kHz / 24 bit / stereo. Therefore 0x8004 in the capability list is not proof of an active 320-kbit/s stream; it is an available profile only.

The new logcat (12-24 00:22:23.693–00:24:16.120) contains 2115 LHDC not enabled in offload currently messages, 2115 successful Output frames(4) encoded pkt len(648) records, and 6345 insufficient-queued-sample messages while accumulating four frames. TxQueue drop/dropout counters are zero; one 1440-byte underflow is separately recorded, but no causal relationship to bitrate is established. The global A2DP offload flag does not prove LHDC V5 offload; this capture shows the software encoder path.

The same logcat contains no messages for lhdcv5BT_set_bitrate, max/min setters, or lhdcv5BT_get_bitrate; this does not prove that the functions were not called. The capture starts after some codec-selection events, and native API arguments/return values were not traced. Further passive logcat collection without runtime instrumentation will repeat the known result. The next research step is read-only runtime observation of target/max/min setter arguments and getter return value in one session, accounting for QTI's dynamic dlopen/dlsym resolution of the V5 API.

Separately, the previously attempted reverse/current-row reader hook in BluetoothQualityDialogPreferenceController was not found. Thus a wrong displayed menu selection (for example, Auto visually showing 900) may be a reverse readback/UI issue rather than the actual codec configuration. In this new dump the actual encoder state remains 256 kbit/s. Do not treat the menu label as proof of the active bitrate until UI readback and encoder readback are separated.

Do not modify g_bitrate_table_48k merely to force 900: it contains valid entries, including index 3 → 256 and index 7 → 900. The native stage that turns the 900 request into active 0x8003 remains unproven, so the exact patch site is not yet established.


## Runtime maps from 2026-12-24 and encoder API addresses

The new /proc/19024/maps output confirms that the same com.android.bluetooth process maps libbluetooth_qti.so, libbluetooth_qti_jni.so, liblhdcv5BT_enc.so, and liblhdcv5.so.

The V5 encoder mapping begins at 0x6fe1fe0000 (file offset 0); its executable segment begins at 0x6fe1fe3000 (file offset 0x3000). With ELF load bias 0x6fe1fe0000, current PID 19024 resolves to:

| V5 API | ELF VA | Runtime address |
|---|---:|---:|
| get_bitrate | 0x320c | 0x6fe1fe320c |
| set_bitrate | 0x32f4 | 0x6fe1fe32f4 |
| set_max_bitrate | 0x349c | 0x6fe1fe349c |
| set_min_bitrate | 0x35f8 | 0x6fe1fe35f8 |
| adjust_bitrate | 0x36dc | 0x6fe1fe36dc |

These addresses are specific to the current PID/ASLR and change after Bluetooth restarts. The new Frida tool resolves exports by name instead of hard-coding addresses.

The QTI mapping begins at 0x700461e000; its executable segment begins at 0x7004799000 with file offset 0x17b000. The previously identified QTI getter/report area around ELF VA 0x493620–0x493760 would correspond approximately to 0x7004ab4620–0x7004ab4760. This is a bitrate read/report area, not a confirmed patch site.

### Read-only runtime trace

A Frida script has been added at tools/frida/lhdc_v5_trace.js. It hooks V5 encoder exports directly and records the handle, target/max/min indices, setter status codes, the value written by get_bitrate to its output pointer, adjust_bitrate queue length, and a short caller stack as module+offset.

The public Savitech LHDC V5 AOSP source documents the expected API shapes: set_bitrate(handle, bitrate_index), set_max_bitrate(handle, max_index), set_min_bitrate(handle, min_index), get_bitrate(handle, uint32_t *bitrate), and adjust_bitrate(handle, queue_len). This is an upstream reference for API shape; the proprietary runtime ELF remains authoritative. Directly hooking the encoder function entry also observes calls made through dlopen/dlsym, even when the QTI caller has no ordinary PLT relocation for these symbols.

Run from Windows CMD; a compatible Frida client and running Frida server on the phone are required:

~~~bat
frida -U -p 19024 -l tools/frida/lhdc_v5_trace.js > lhdc_native_trace.txt 2>&1
~~~

Connect LHDC V5 and start playback before attaching. After attach succeeds, select 900 once, continue playback for a few seconds, then stop Frida with Ctrl+C. Save the final state separately:

~~~bat
adb shell dumpsys bluetooth_manager > lhdc_after_native_trace.txt
~~~

Refresh the PID if Bluetooth restarts. The script does not change arguments, return values, memory, or binary files. An attach failure or missing export is an instrumentation failure, not proof that the API is absent.

### How to interpret the result

1. If set_bitrate receives index 3 and get_bitrate returns 256000 immediately after the 900 request, QTI is passing a 256 target to the encoder. Inspect the narrow caller-side branch in libbluetooth_qti.so that constructs the target for request 0x8007.
2. If set_bitrate initially receives index 7 / 900 but get_bitrate returns 256000 after adjust_bitrate or a later setter, the problem is in the subsequent ABR/adjust path, not the initial request conversion.
3. If get_bitrate consistently returns 900000 while Android active config remains 0x8003, the encoder is already at 900 and the stale/mismatched codec-status callback must be investigated separately. Do not patch the encoder in this scenario.

Do not globally replace all index 3 calls with 7: this would affect the normal 256-kbit/s selection and potentially Auto/ABR. A permanent binary patch is appropriate only after locating the QTI call site and the condition that limits the change to request 0x8007. The new patch must be combined with the existing whitelist patch, verify source and resulting SHA-256, and retain systemless rollback. Current tools/patch_whitelist.py and magisk-module/customize.sh implement only the whitelist change and are not yet prepared for another binary modification.

