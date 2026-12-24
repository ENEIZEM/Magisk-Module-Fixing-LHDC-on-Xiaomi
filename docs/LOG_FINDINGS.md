**Languages**: [English](LOG_FINDINGS.md) | [Русский](LOG_FINDINGS.ru.md)

# Findings from Bluetooth, logcat and LSPosed diagnostics

## Sources and capture conditions

The following findings summarize Bluetooth dumpsys, logcat, process maps and LSPosed runtime diagnostics captured on the tested configuration.

### Passive diagnostic capture

The passive diagnostic capture contains:

| File | Contents |
|---|---|
| `device.txt` | Device configuration, capture start time and SHA-256 hashes of system libraries |
| Process maps | `/proc/<PID>/maps` snapshots for `com.android.bluetooth` |
| Logcat | Android logcat recorded during the Bluetooth session |
| `modules_2026-12-23T21_59_43.29838.log` | LSPosed Framework and diagnostic hook records |
| Capture status | Capture stop time |
| `logcat.pid`, `monitor.pid`, `STOP` | Diagnostic collector service files |

`device.txt` records `started=2026-12-23 21:59:41`. `status.txt` records `stopped=2026-12-23 22:09:04`. This is approximately 9 minutes and 23 seconds of one passive diagnostic session.

`maps.log` has snapshots at `22:04:09` and `22:04:11`. Between them, four LHDC libraries appeared in the Bluetooth process memory; see the [native library map](NATIVE_LIBRARY_MAP.md). This is an observation from timestamps in the file, not an assumed fixed delay after a button press.

The LSPosed log contains entries for `com.android.settings` and `com.android.bluetooth`. They show diagnostic hooks and actual request parameters.

The collector source code is not stored in this directory. Therefore, this report does not attribute an unverified shell command to the automatic collector. Reproducible manual commands are listed separately below.

### Manual process/library checks (Windows CMD)

Get the current Bluetooth service PID:

~~~bat
adb shell ps -A | findstr com.android.bluetooth
~~~

Inspect mapped Bluetooth/LHDC libraries (replace `<PID>` with the current PID from the previous command):

~~~bat
adb shell su -c "grep libbluetooth_qti /proc/<PID>/maps"
adb shell su -c "grep liblhdcv5BT_enc /proc/<PID>/maps"
adb shell su -c "grep liblhdcv5.so /proc/<PID>/maps"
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

Earlier Bluetooth and logcat captures belong to separate tests. They must not be combined into one continuous session:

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

### Maximum target vs current encoder target

The passive diagnostic logcat shows two separate encoder states:

| Device log time | QTI quality mode | `set_max_bitrate` | `set_bitrate` | Context |
|---|---|---|---|---|
| 22:04:16.732 | initial `ABR` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW4` | Initial encoder setup after negotiation |
| 22:05:07.928 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | QTI native quality configuration |
| 22:06:12.296 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Timestamp aligns with the LSPosed 900 request reaching the service as `0x8007` |
| 22:09:00.438 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Repeated 900 request in the LSPosed log |

This is the key diagnostic fact: a `HIGH` maximum cap does not mean the current target was also set to `HIGH`. For the later 900 configurations, QTI selects `HIGH (900 Kbps)` as the quality/cap mode but calls the target setter with `LOW3`; the active codec event after the request still reports `codecSpecific1=0x8003`. The fixed numeric bitrate represented by `LOW3` in this firmware has not yet been established. The earlier `LOW4` at 22:04:16 belongs to the initial ABR state and must not be conflated with `LOW3` in the later 900 attempts.

## Contents of the passive diagnostic capture

### Dynamic loading of encoder libraries

In the process-map capture:

- `22:04:09`: PID `25659` maps `libbluetooth_qti.so`, JNI and QTI Bluetooth Audio interface libraries; separate `liblhdc*` files are not yet visible.
- `22:04:11`: the same PID maps `/system/lib64/liblhdcv5.so`, `/system/lib64/liblhdcv5BT_enc.so`, `/system/lib64/liblhdc.so` and `/system/lib64/liblhdcBT_enc.so`.

Conclusion: these libraries are dynamically loaded during the Bluetooth codec session/initialization. When checking `/proc/<PID>/maps`, search after the Bluetooth session starts, not only immediately after the process starts.

### Peer max/min and quality mode

Around `22:04:16`, `logcat.txt` contains:

- `peer Max Bit Rate ... = 1000Kbps`;
- `peer Min Bit Rate ... = 64Kbps`;
- `final quality mode(0x08) = ABR`;
- parsed capabilities include 48 kHz, 24-bit and stereo options.

This indicates a peer-advertised upper limit of 1 Mbit/s and adaptive quality mode in this negotiation section. The peer-reported 1-Mbit/s cap does not, by itself, explain the return to `0x8003`.

### Support/whitelist message

The same `logcat.txt` repeatedly reports around `22:04:16`:

`is_support_lhdc5: can not support lhdc 5.0`

The device metadata records the ARM64 QTI library SHA-256 as `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`, matching the patched binary. Treat this as a separate discrepancy: locate the function that emits the message and determine whether it is the same predicate changed by the whitelist patch. Do not conclude that the known patch failed to load, and do not assume the message must be related to bitrate selection.

### Repeated LSPosed mapping runtime test

The LSPosed runtime log contains:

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

## Information not present in the captures

The current captures do not record, at the same instant, the native setter arguments and return values, the valid encoder handle, and the result of `lhdcv5BT_get_bitrate` when the active codec event reports `0x8003`. The native call graph from `A2dpNativeInterface` through `A2DP_VendorAdjustCodecLhdcV5` to the encoder API is also not fully established. The exact branch that selects `LOW3` therefore remains unknown.

See the [native library map](NATIVE_LIBRARY_MAP.md).

## Update 2026-12-23: new live Bluetooth dump

A new dumpsys bluetooth_manager capture confirms both codecSpecific1 and the separate LHDC V5 encoder status:

- Current Codec is LHDC V5 and playback is active.
- Active mCodecSpecific1 = 32771 = 0x8003; config is 48 kHz / 24 bit / stereo; priority is 1000000.
- A2DP LHDC V5 State reports LOW_256, transmission-bitrate field 256000, encoder queue length 0. In this dump, 256000 represents 256 kbit/s despite the field label “Kbps”.
- A2DP history reports 0x8004 at 23:57:54.243 and 23:57:55.160, then 0x8003 from 23:59:00.873 through 23:59:48.491. This is a transition within one capture, not a combination of unrelated files.
- For this tested firmware at 48 kHz, the new live capture directly correlates active 0x8003 with LOW_256 / 256 kbit/s. Earlier separate captures correlate 0x8004 with LOW_320 / 320 kbit/s. Do not generalize this mapping to other encoder builds or sample rates without rechecking.

An earlier logcat capture recorded QTI calling set_bitrate(LOW3) after a 900-kbit/s request, followed by active config 0x8003. The new dumpsys is a different session, so LOW3 → 0x8003 → LOW_256 / 256 kbit/s is a cross-capture correlation, not a single synchronized trace of every native call.

### Additional counters in the new dump

- PCM reads: 19720 expected / 19719 actual.
- PCM bytes: 28396800 expected / 28395360 actual, a difference of 1440 bytes.
- A2DP TxQueue flushed/dropped/dropouts = 0 / 0 / 0; underflow count = 1, underflow bytes = 1440.
- The encoder packet counter reports expected/dropped = 0 / 2266. Its semantics are not established here; do not interpret 2266 as lost packets because the separate TxQueue dropped/dropouts counters are zero.
- The global A2dpOffloadEnabled=true flag does not prove that LHDC V5 itself uses hardware offload.

### Library hashes and the failed maps command

The user obtained PID 19024 and these SHA-256 values:

| Runtime file | SHA-256 |
|---|---|
| /system_ext/lib64/libbluetooth_qti.so | 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 |
| /system/lib64/liblhdcv5BT_enc.so | e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab |
| /system/lib64/liblhdcv5.so | 63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606 |

These hashes match the previously analyzed device metadata / ELF copies. The maps command returned /proc//maps because the PID variable was empty inside the command passed through su -c. The PID had been obtained separately; this is a command-form issue, not evidence that the libraries are absent from the process.

From Windows CMD, use two steps: obtain the PID, then insert that literal value into the second command:

~~~bat
adb shell su -c "pidof com.android.bluetooth"
adb shell su -c "grep -E 'libbluetooth_qti|liblhdcv5BT_enc|liblhdcv5.so' /proc/19024/maps"
~~~

Refresh the PID if the Bluetooth process restarts. To capture the codec status only:

~~~bat
adb shell dumpsys bluetooth_manager > lhdc_bluetooth_dump.txt
findstr /i /c:"Current Codec:" /c:"LHDC quality mode" /c:"LHDC transmission bitrate" lhdc_bluetooth_dump.txt
~~~

The sanitized analysis is reproducible with [tools/inspect_bt_dump.py](../tools/inspect_bt_dump.py). The original user dump is not committed because it contains Bluetooth addresses, a device name and a BTSnoop payload.

### BTSnoop summary

The dump contains BTSNOOP_LOG_SUMMARY. Its base64 payload decodes to 247193 bytes; a zlib stream starts at offset 9; decompressed size is 262133 bytes. SHA-256 of the decompressed payload: ee5329c1453c6d44190e8944ac0b91e8b24b96b85fe65c4332344a87c9f54273. The internal binary schema has not been recovered, so this is only compression-envelope/hash metadata, not HCI packet analysis.

## Limitations of the original passive diagnostic module

The previously inspected lhdc_v5_diag_module v0.1.0 is a passive collector: it records device/build metadata, process maps and selected logcat tags; it does not replace encoder exports or record arguments/return values of lhdcv5BT_* calls. Therefore, the absence of handle parameters, setter arguments or get_bitrate results in that capture does not mean those functions were not called. Establishing them requires separate runtime instrumentation or an available built-in diagnostics/dumpsys getter. The collector does not modify Bluetooth or encoder settings.
## New capture, 2026-12-24: active codec state and logcat

The new lhdc_900_dump.txt and lhdc_900_logcat.txt were reviewed as a test pair, but their time windows do not fully overlap: logcat starts at 12-24 00:22:23.693, while the Bluetooth state history contains earlier events. Therefore the logcat does not cover the entire selection path that led to the earlier codec configurations.

### What dumpsys confirms

- Current Codec: LHDC V5; active configuration is 48 kHz / 24 bit / stereo.
- In every recorded active LHDC V5 mCodecConfig event, mCodecSpecific1 is 32771 (0x8003). Events around 00:21:32–00:23:15 also remain at 0x8003.
- By contrast, mCodecsLocalCapabilities and mCodecsSelectableCapabilities report mCodecSpecific1=32772 (0x8004). This is an advertised local/selectable capability, not the active configuration. Do not treat the 0x8004 capability field as the running bitrate.
- The separate encoder state reports LOW_256, transmission bitrate 256000 (256 kbit/s), and saved queue length 0.
- PCM read counts: 97730 / 97729; PCM bytes: 140731200 / 140729760 (difference 1440 bytes).
- A2DP TxQueue flushed/dropped/dropouts: 0 / 0 / 0; underflow = 1, bytes = 1440.
- Encoder Packet counts (expected/dropped) = 0 / 16821 has unknown semantics. Do not interpret it as 16821 lost packets or conflate it with the separate TxQueue drop counters.

This snapshot therefore again confirms an actual encoder state of 256 kbit/s, not 900 kbit/s. The presence of 0x8004 in the selectable capability list does not mean it became active.

### What logcat adds

Logcat window: 12-24 00:22:23.693 to 12-24 00:24:16.120, approximately 192,380 lines.

Counts:
- LHDC not enabled in offload currently: 2115;
- a2dp_lhdcv5_read_feeding: 8460;
- a2dp_lhdcV5_encode_frames: 25422;
- Output frames(4) encoded pkt len(648): 2115;
- samples queued is not enough: 6345, with intermediate buffers (1920,7680), (3840,7680), and (5760,7680).

This confirms activity in the software LHDC V5 encoder path during this window; the global A2dpOffloadEnabled=true field in dumpsys does not prove that LHDC V5 itself was offloaded. The insufficient queued-sample messages must be considered in the context of four-frame accumulation: successful Output frames(4) ... records are also present, and TxQueue drop/dropout counters are zero. These messages do not establish 6345 audio failures or a bitrate-caused problem.

This logcat contains no lhdcv5BT_set_bitrate, set_max_bitrate, set_min_bitrate, get_bitrate, LOW3, LOW4, LOW_256, or LOW_320 strings. This is a limitation of this logcat snapshot: absence of a diagnostic string does not prove that the native function was not called. The log starts after earlier selection events and does not capture native setter/getter arguments or results.

### Conclusion from the passive capture

This logcat confirms the software LHDC V5 encoder path, but it does not contain native setter/getter arguments. The next instrumentation layer was completed separately: Frida tracing followed the QTI configuration object and normalization clamp, and a temporary in-memory patch showed that the corrected lookup allows target index 7. These results are documented below and in the [native library map](NATIVE_LIBRARY_MAP.md).

## Runtime result: QTI zero-limit normalization

### Frida setter trace after correction

On the ARM64 `libbluetooth_qti.so` build with the existing whitelist patch, `tools/frida/lhdc_qti_zero_limit_runtime_test.js`:

1. Checked the original bytes at all eight normalization instructions.
2. Wrote the eight replacements into the loaded QTI image with Frida `Memory.patchCode`.
3. Read back and verified all eight modified instructions.
4. Hooked the V5 encoder setter functions.

When 900 was selected during playback, the hooks recorded:

| API | Index | Return status |
|---|---:|---:|
| `lhdcv5BT_set_max_bitrate` | 7 | 0 |
| `lhdcv5BT_set_min_bitrate` | 0 | 0 |
| `lhdcv5BT_set_bitrate` | 7 | 0 |

This differs from the earlier passive logcat, where QTI passed max HIGH but target LOW3. After the correction, the target setter received index 7.

### Separate dumpsys snapshot from the corrected test state

A separate `dumpsys bluetooth_manager` taken after selecting 900 reported:

- `Current Codec: LHDC V5`;
- `mCodecSpecific1=32775 (0x8007)`;
- `mIsPlaying: true`;
- `LHDC quality mode: HIGH_900`;
- `LHDC transmission bitrate: 900000`.

The A2DP history contains these related events:

| Event | Time |
|---|---:|
| Codec config changed to 0x8007 | 12:58:08.298 |
| Audio state STOPPED | 12:58:08.554 |
| Audio state STARTED | 12:58:09.433 |

The interval between STOPPED and STARTED is about 879 ms. This is consistent with a brief audio-stream reconfiguration/restart, but the exact cause of the interruption is not established.

### What the result proves

Three observations agree in this runtime session: the native encoder target setter received index 7 with status 0; the Android active codec config became `0x8007`; and QTI status reported `HIGH_900 / 900000`. The corrected QTI normalization therefore no longer clamps the 900 request to `0x8003`.

The Frida patch changed only the Bluetooth process memory. It did not modify a file on disk or an Android partition; restarting `com.android.bluetooth` or rebooting restores the original code. This test ran on the already whitelist-patched QTI library. Stock/patched binary comparison showed that the eight original instruction bytes match, but the stock runtime variant was not tested.

**Limitations:** no independent post-patch HCI/RTP packet-rate measurement was made in this session; `lhdcv5BT_get_bitrate` was not hooked in the same session; and 1-Mbit/s mode was not tested. Therefore 900000 is a consistent QTI-reported bitrate state and active codec configuration, not an independent measurement of actual media-stream throughput.

### Windows CMD /proc/19024/maps command error

The errors /system/bin/sh: liblhdcv5BT_enc: inaccessible or not found and /system/bin/sh: liblhdcv5.so: inaccessible or not found indicate that the | characters in grep -E 'a|b|c' were interpreted as shell pipelines after crossing Windows CMD → adb → su -c. This does not mean that the libraries are absent or that the process hung because a library was missing.

Use three simple commands without | inside the remote shell command:

~~~bat
adb shell su -c "grep libbluetooth_qti /proc/19024/maps"
adb shell su -c "grep liblhdcv5BT_enc /proc/19024/maps"
adb shell su -c "grep liblhdcv5.so /proc/19024/maps"
~~~

Or pipe the complete maps output to Windows findstr:

~~~bat
adb shell su -c "cat /proc/19024/maps" | findstr /i "libbluetooth_qti liblhdcv5BT_enc liblhdcv5.so"
~~~

Refresh the PID after the Bluetooth process restarts. Do not publish raw maps/logcat without removing device identifiers.

