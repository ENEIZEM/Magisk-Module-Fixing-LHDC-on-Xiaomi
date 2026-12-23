**Languages**: [English](LOG_FINDINGS.md) | [Русский](LOG_FINDINGS.ru.md)

# Findings from Bluetooth, logcat and LSPosed diagnostics

## Sources and capture conditions

Research artifacts are stored in the private repository [ENEIZEM/lhdc](https://github.com/ENEIZEM/lhdc).

### Passive diagnostic snapshot from 2026-12-23

The `lhdc-v5-diag/` directory contains a passive diagnostic capture produced by the diagnostic Magisk module:

| File | Contents |
|---|---|
| `device.txt` | Device configuration, capture start time and SHA-256 hashes of system libraries |
| `maps.log` | Timed `/proc/<PID>/maps` snapshots for `com.android.bluetooth` |
| `logcat.txt` | Android logcat recorded during the Bluetooth session |
| `modules_2026-12-23T21_59_43.29838.log` | LSPosed Framework / hook logs; this is not the output of `magisk --list modules` |
| `status.txt` | Capture stop time |
| `logcat.pid`, `monitor.pid`, `STOP` | Diagnostic collector service files |

`device.txt` records `started=2026-12-23 21:59:41`. `status.txt` records `stopped=2026-12-23 22:09:04`. This is approximately 9 minutes and 23 seconds of one passive diagnostic session.

`maps.log` has snapshots at `22:04:09` and `22:04:11`. Between them, four LHDC libraries appeared in the Bluetooth process memory; see the [native library map](NATIVE_LIBRARY_MAP.md). This is an observation from timestamps in the file, not an assumed fixed delay after a button press.

`modules_...log` contains LSPosed entries for `com.android.settings` and `com.android.bluetooth`. They show diagnostic hooks and actual request parameters.

The collector source code is not stored in this directory. Therefore, this report does not attribute an unverified shell command to the automatic collector. Reproducible manual commands are listed separately below.

### Manual process/library checks (Windows CMD)

Get the current Bluetooth service PID:

~~~bat
adb shell ps -A | findstr com.android.bluetooth
~~~

Inspect mapped Bluetooth/LHDC libraries (replace `<PID>` with the current PID from the previous command):

~~~bat
adb shell su -c "grep -E 'liblhdc|libbluetooth_qti|bluetooth_audio' /proc/<PID>/maps"
~~~

Read SHA-256 hashes directly from the device:

~~~bat
adb shell su -c "sha256sum /system/lib64/liblhdcv5.so /system/lib64/liblhdcv5BT_enc.so /system/lib64/liblhdc.so /system/lib64/liblhdcBT_enc.so /system_ext/lib64/libbluetooth_qti.so /system/lib64/libbluetooth_qti_jni.so"
~~~

Save current Bluetooth, audio-policy and AudioFlinger dumps:

~~~bat
adb shell dumpsys bluetooth_manager > bluetooth_manager.txt
adb shell dumpsys media.audio_policy > audio_policy.txt
adb shell dumpsys media.audio_flinger > audio_flinger.txt
~~~

To compare state **about 3 seconds after selecting** a fixed mode:

~~~bat
timeout /t 3 >nul
adb shell dumpsys bluetooth_manager > bluetooth_manager_after_selection.txt
adb shell dumpsys media.audio_policy > audio_policy_after_selection.txt
adb shell dumpsys media.audio_flinger > audio_flinger_after_selection.txt
~~~

For a focused logcat capture: clear the buffer before the action, select quality while LHDC V5-capable headphones are connected and audio is playing, wait about 3 seconds after selection, then save logcat:

~~~bat
adb logcat -c
rem Connect headphones, start playback and select a quality in Developer options
timeout /t 3 >nul
adb logcat -d -v threadtime > lhdc_after_selection_logcat.txt
~~~

This is a recommended repeatable manual protocol for future comparisons. It is not claimed to be the exact command sequence used to create every older file in the repository root.

To copy a system library into a working directory before `adb pull`, root `cp` is sufficient; `chmod` is not required for this operation:

~~~bat
adb shell su -c "cp /system/lib64/liblhdcv5BT_enc.so /data/local/tmp/liblhdcv5BT_enc.so"
adb pull /data/local/tmp/liblhdcv5BT_enc.so liblhdcv5BT_enc.so
~~~

Do not publish Bluetooth MAC addresses, raw btsnoop captures containing device identifiers, serial numbers or personal data.

## Findings from earlier bitrate captures

The root-level files in `ENEIZEM/lhdc` belong to separate tests. They must not be combined into one continuous session:

| Artifact | Observation |
|---|---|
| `after900_bluetooth.txt` | After choosing 900, active `codecSpecific1=0x8003`, mode `LOW_256`, dump reports bitrate `256000`. |
| `negotiate900_bluetooth.txt` | A separate test reports active `codecSpecific1=0x8004`, mode `LOW_320`, bitrate `320000`. |
| `900reboot_bluetooth.txt` | A separate post-reboot check again reports `0x8004` / `LOW_320` / `320000`. |

The difference between `0x8003` and `0x8004` confirms that separate snapshots produced different results. It does not prove that one 900-kbit/s attempt moved through those states in sequence.

### Peer capability and ABR

`negotiate900_logcat.txt` and `900reboot_logcat.txt` contain vendor LHDC V5 parser messages:

- peer maximum bitrate: `1000 Kbps`;
- peer minimum bitrate: `64 Kbps`;
- final quality mode: `ABR`;
- `lhdcv5BT_set_max_bitrate: Update Max target bitrate(HIGH)`;
- `lhdcv5BT_set_bitrate: Update target bitrate(LOW4)`.

The peer-reported 1000-Kbps maximum means that the peer capability advertised in those captures is not capped below 900 Kbps. This alone does not prove that a fixed 900-kbit/s configuration became active.

`ABR` is an adaptive mode. The maximum target and current bitrate target are separate settings: the log reports `HIGH` for max and `LOW4` for the current target. The exact mapping of this build's internal `LOW4` to a fixed numeric bitrate has not been established; do not assign it 256/400/900 without finding the enum or the build-specific table.

`after900_logcat.txt` contains `LHDC not enabled in offload currently`, consistent with the software encoder path in that check. Do not infer LHDC offload from the generic `A2dpOffloadEnabled` field alone.

### Important distinction: max target vs current target in the new capture

The new `lhdc-v5-diag/logcat.txt` shows two separate encoder states:

| Device log time | QTI quality mode | `set_max_bitrate` | `set_bitrate` | Context |
|---|---|---|---|---|
| 22:04:16.732 | initial `ABR` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW4` | Initial encoder setup after negotiation |
| 22:05:07.928 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | QTI native quality configuration |
| 22:06:12.296 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Timestamp aligns with the LSPosed 900 request reaching the service as `0x8007` |
| 22:09:00.438 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Repeated 900 request in the LSPosed log |

This is the key diagnostic fact: a `HIGH` maximum cap does not mean the current target was also set to `HIGH`. For the later 900 configurations, QTI selects `HIGH (900 Kbps)` as the quality/cap mode but calls the target setter with `LOW3`; the active codec event after the request still reports `codecSpecific1=0x8003`. The fixed numeric bitrate represented by `LOW3` in this firmware has not yet been established. The earlier `LOW4` at 22:04:16 belongs to the initial ABR state and must not be conflated with `LOW3` in the later 900 attempts.

## What the new 2026-12-23 snapshot shows

### 1. Dynamic loading of encoder libraries

In `maps.log`:

- `22:04:09`: PID `25659` maps `libbluetooth_qti.so`, JNI and QTI Bluetooth Audio interface libraries; separate `liblhdc*` files are not yet visible.
- `22:04:11`: the same PID maps `/system/lib64/liblhdcv5.so`, `/system/lib64/liblhdcv5BT_enc.so`, `/system/lib64/liblhdc.so` and `/system/lib64/liblhdcBT_enc.so`.

Conclusion: these libraries are dynamically loaded during the Bluetooth codec session/initialization. When checking `/proc/<PID>/maps`, search after the Bluetooth session starts, not only immediately after the process starts.

### 2. Peer max/min and quality mode

Around `22:04:16`, `logcat.txt` contains:

- `peer Max Bit Rate ... = 1000Kbps`;
- `peer Min Bit Rate ... = 64Kbps`;
- `final quality mode(0x08) = ABR`;
- parsed capabilities include 48 kHz, 24-bit and stereo options.

This indicates a peer-advertised upper limit of 1 Mbit/s and adaptive quality mode in this negotiation section. The peer-reported 1-Mbit/s cap does not, by itself, explain the return to `0x8003`.

### 3. Conflicting support/whitelist message

The same `logcat.txt` repeatedly reports around `22:04:16`:

`is_support_lhdc5: can not support lhdc 5.0`

At the same time, `device.txt` records the ARM64 QTI library SHA-256 as `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`, matching the patched binary. Treat this as a separate discrepancy: locate the function that emits the message and determine whether it is the same predicate changed by the whitelist patch. Do not conclude that the known patch failed to load, and do not assume the message must be related to bitrate selection.

### 4. Repeated LSPosed mapping runtime test

`modules_2026-12-23T21_59_43.29838.log` contains:

- around `22:05:08`: Auto maps to `0x8009`; active state remains `0x8003`;
- around `22:06:12`: selecting 900 maps `0x8003 -> 0x8007`; the value passes through `BluetoothA2dp`, `A2dpService`, `A2dpCodecConfig` and `A2dpNativeInterface`; the native-interface wrapper returns `true`;
- afterwards `A2dpStateMachine.processCodecConfigEvent` receives `codecSpecific1=0x8003`;
- around `22:09:00`: a repeated 900 request again reaches the native interface as `0x8007`, `A2dpNativeInterface` again returns `true`, and the incoming active event remains `0x8003`.

In `A2dpCodecConfig`, request `0x8007` is marked `isSelectable=true`. That does not mean it became the active configuration. The log places the unresolved stage below Java-side mapping, but does not identify which native branch returned `0x8003`.

## Overall interpretation

Confirmed:

- Settings/LSPosed mapping sends the correct `0x8007` request for the 900-kbit/s row.
- Java Bluetooth service and JNI path see `0x8007`; the native interface reports `true`.
- The active codec event still reports `0x8003`.
- Peer parser logs report max 1000 Kbps and min 64 Kbps in separate captures.
- The vendor encoder uses adaptive ABR in some logs; its max target and current target are configured separately.
- The encoder libraries are loaded and export separate V5 bitrate APIs.
- The latest diagnostic snapshot also contains `is_support_lhdc5: can not support lhdc 5.0`, which needs call-site localization.

Not proven:

- that the peer rejected the fixed 900 request;
- that `A2dpNativeInterface` returning `true` means the active encoder rate changed;
- that internal `LOW4` equals any particular numeric bitrate;
- that the problem is in the HCI HAL or HIDL wrappers;
- that changing only the maximum bitrate is sufficient.

## Next data with the highest value

Correlate one 900-kbit/s selection with native setter calls:

1. Observe `lhdcv5BT_set_bitrate`, `lhdcv5BT_set_max_bitrate`, `lhdcv5BT_set_min_bitrate`, `lhdcv5BT_adjust_bitrate` and `lhdcv5BT_get_bitrate`.
2. Record parameters, valid handle, return value and timestamps.
3. Correlate them with `A2DP_VendorAdjustCodecLhdcV5`, `A2dpLhdcToHalConfig` and incoming `codecSpecific1`.
4. Compare 256 and 900 using the same connection/playback sequence.

See the [native library map](NATIVE_LIBRARY_MAP.md).
