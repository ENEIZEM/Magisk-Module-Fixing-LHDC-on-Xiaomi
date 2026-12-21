# Research log: LHDC V5 on Redmi Note 12 Pro 4G (sweet)

## 1. Scope and target

The investigation focused on enabling a real LHDC V5 A2DP session on this exact phone and ROM, using OPPO Enco X3s:

- Xiaomi Redmi Note 12 Pro 4G, model 2209116AG, codename sweet.
- Qualcomm SM7150; board platform reported as sm6150.
- Android 13, SDK 33; HyperOS build V816.0.34.0.THGMIXM.
- Headphones: OPPO Enco X3s.

The work was separated into four different questions: does the Bluetooth stack expose LHDC V5; does the audio policy route A2DP through a loadable HAL; does the software encoder actually emit LHDC packets; and can a fixed encoder quality (especially 900 kbit/s) be negotiated and retained? Evidence for one layer does not prove the others.

## 2. First blocker: LHDC V5 was not offered

The original Qualcomm Bluetooth QTI library had a device-support check in is_support_lhdc5(). On the tested build, that check rejected the product name sweet. A systemless binary patch was made in both ARM64 and ARM32 copies of libbluetooth_qti.so.

Exact patch:

| ABI | File offset | Original instruction(s) | Replacement | Original SHA-256 | Patched SHA-256 |
|---|---:|---|---|---|---|
| ARM64 | 0x48E228 | CSET W0, EQ | MOV W0, #1 | 4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734 | 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 |
| ARM32 Thumb | 0x2EB9C2 | Boolean-return sequence | MOVS R0,#1; NOP; NOP | 6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e | a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff |

The ARM64 replacement bytes are 20 00 80 52. The ARM32 Thumb replacement bytes are 01 20 00 BF 00 BF. The patch changes only the return result at the identified device gate. It does not add an encoder, codec implementation, HAL or bitrate option.

The host-side patcher therefore checks the complete original SHA-256 before writing fixed offsets and checks the full patched SHA-256 afterward. This is intentionally a single-build patch, not a generic patch for all Qualcomm phones.

**Observed result:** after the whitelist module was installed, LHDC V5 appeared in the Bluetooth codec selection UI. This was an availability check only; it did not yet prove that the A2DP route could play sound.

## 3. Second blocker: selecting LHDC did not produce sound

Audio-policy and AudioFlinger dumps were collected. The important observations were:

- The active policy XML contained an old module named a2dp and duplicated A2DP output ports/routes under primary.
- The legacy a2dp module could not load on this ROM; the reported module handle was 0.
- The device did have the QTI Bluetooth Audio policy at /vendor/etc/bluetooth_qti_audio_policy_configuration.xml and the QTI HAL library audio.bluetooth_qti.default.so.
- The QTI policy declared a bluetooth_qti module with PCM A2DP ports/routes.

An early policy experiment that moved A2DP routes to primary broke output to both headphones and speaker. Early versions 1.0.0–1.0.2 of the policy module also had faulty multi-line XML deletion ranges. They were abandoned and must stay disabled.

The corrected QTI policy transformation, kept as v1.0.3 and merged into this module, does the following systemlessly:

1. Starts from the active audio_policy_configuration.xml, or from the original backup created by the former policy module if that module's overlay is still mounted.
2. Removes the duplicated A2DP devicePort blocks from primary.
3. Removes the corresponding multi-line self-closing A2DP routes from primary.
4. Removes the non-loadable legacy module named a2dp.
5. Includes the existing vendor bluetooth_qti audio-policy XML exactly once before the closing modules tag.
6. Verifies the transformed XML, applies the source SELinux context and root:root 0644 permissions.

It does not modify the real /vendor files or VINTF.

**Observed result:** after the corrected v1.0.3 QTI overlay was applied, sound returned to the Enco X3s. The policy dump showed a non-zero handle for bluetooth_qti (one captured handle was 34), and AudioFlinger showed the A2DP output device.

## 4. Confirming a real LHDC software-encoding session

The route was then checked at several layers rather than relying on a Settings label:

- Bluetooth dump: codecName LHDC V5, codec type 19, 48 kHz, 24-bit, stereo.
- AudioPolicy: bluetooth_qti loaded and Bluetooth A2DP available as an output.
- AudioFlinger: active output device AUDIO_DEVICE_OUT_BLUETOOTH_A2DP. One successful capture showed PCM_24_BIT_PACKED, 48 kHz, stereo and no HAL write errors.
- Logcat: a2dp_vendor_lhdcv5_encoder read PCM and emitted encoded LHDC V5 packets.

This established that the software LHDC V5 encoder was active and output packets. It was not just a codec name in the UI.

The repeated log line “LHDC not enabled in offload currently” is consistent with the software encoder route. A2dpOffloadEnabled: true in a Bluetooth service dump is a generic service/adapter state and does not prove that LHDC itself is offloaded. The observed offload capability string did not list LHDC. Hardware offload for LHDC was not demonstrated.

## 5. Bitrate investigation: what the screenshots and dumps actually prove

The developer-options screenshot showed the firmware's LHDC quality choices:

- minimum latency: 256 kbit/s;
- connection quality: 400 kbit/s;
- quality/connection balance: 500/560 kbit/s;
- sound quality: 900 kbit/s;
- best possible: adaptive bitrate.

A UI entry is a request/choice, not a measurement of the encoder output. The useful runtime fields are mCodecSpecific1 and the encoder-reported quality mode / transmission bitrate.

The upstream LHDC V5 encoder quality-index mapping used for interpreting the dumps is:

| codecSpecific1 | Index | Mode | Nominal bitrate at 48 kHz |
|---:|---:|---|---:|
| 0x8003 | 3 | LOW_256 | 256 kbit/s |
| 0x8004 | 4 | LOW_320 | 320 kbit/s |
| 0x8005 | 5 | LOW | 400 kbit/s |
| 0x8006 | 6 | MID | 500 kbit/s |
| 0x8007 | 7 | HIGH | 900 kbit/s |
| 0x8008 | 8 | HIGH1 | 1000 kbit/s |
| 0x800D | 13 | AUTO/adaptive | adaptive, not a fixed target |

This mapping is useful for interpreting the codec-specific field, but the phone's own A2DP encoder status remains the runtime confirmation. An index alone should not be treated as proof of transmitted bitrate.

### Captured attempts before the current pending bitrate work

| Capture | Requested UI state | Runtime codec-specific value | Encoder state |
|---|---|---:|---|
| after900_* | 900 kbit/s | 0x8003 | LOW_256 / 256000 |
| negotiate900_* after Bluetooth restart | 900 kbit/s attempt | 0x8004 | LOW_320 / 320000 |
| 900reboot_* after reboot and reconnect | attempted 900, later UI showed adaptive | 0x8004 | LOW_320 / 320000 |

In the earlier after900 snapshot, codec priority was 1000000. That is a codec-priority field, not a 1-Mbit/s bitrate. After the later Bluetooth restart, the priority was 20001, the ordinary LHDC V5 codec priority, while the actual quality was LOW_320.

The screenshots clarified the exact visible options, but none of the previously inspected runtime states showed both codecSpecific1=0x8007 and the encoder reporting HIGH / 900000. Therefore a working 900-kbit/s session was not established. The reason the UI request was not reflected remains unresolved: the UI may not be issuing the preference expected by the vendor stack, a reconnect may restore the negotiated default, the peer/stack may clamp the setting, or the vendor encoder may limit selectable modes. Do not patch 0x8007 into memory or a file without confirming the supported API and response; doing so could leave the phone and headset with inconsistent expectations.

The separate investigation of the newer lhdc_900_apply.txt and lhdc_900_now.txt files is intentionally tracked after this initial documentation snapshot. Update this section with their measured values only after analysing the complete captures.

## 6. Offload-property experiment

A third, experimental module named lhdc_flag_test ran:

~~~sh
resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
~~~

and logged the property before/after. There was no evidence that this made LHDC use hardware offload or increased the bitrate. The behavior was preserved in the unified module only as an opt-in experiment with offload_flag_test.conf defaulting to 0. It is not part of the verified compatibility fix and may affect other codecs.

## 7. Diagnostic commands used

### Identify phone and firmware

~~~sh
adb shell getprop ro.product.model
adb shell getprop ro.product.device
adb shell getprop ro.soc.model
adb shell getprop ro.board.platform
adb shell getprop ro.build.version.sdk
adb shell getprop ro.build.version.incremental
~~~

### Inspect policy and actual audio route

~~~sh
adb shell dumpsys media.audio_policy > audio_policy.txt
adb shell dumpsys media.audio_flinger > audio_flinger.txt
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|a2dp|A2DP|Handle:|Available output devices'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:|Sample rate:'
~~~

### Inspect negotiated codec and encoder

~~~sh
adb shell dumpsys bluetooth_manager > bluetooth.txt
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|codecName:|mCodecSpecific1|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb logcat -c
# Choose one fixed quality option, then capture soon after while music plays:
adb logcat -d -v threadtime > lhdc_apply_logcat.txt
~~~

Windows CMD filtering of a captured log:

~~~bat
findstr /I "setCodecConfigPreference A2dpService A2dpCodecConfig codecSpecific LHDC" lhdc_apply_logcat.txt
~~~

The logs should be captured immediately after selecting the fixed quality while music plays. A Bluetooth reconnect before the snapshot may replace the requested configuration.

### Inspect offload-related properties

~~~sh
adb shell getprop persist.bluetooth.a2dp_offload.disabled
adb shell getprop persist.vendor.qcom.bluetooth.a2dp_offload_cap
~~~

Changing a persistent property is an experiment, not a read-only diagnostic.

### Android service command limitation

On this Android 13 build, cmd bluetooth_manager help lists only enable and disable. It has no command to set an A2DP codec quality. Therefore the bitrate cannot be pinned through that shell command interface.

## 8. Lessons and porting guidance

- Separate codec visibility, codec negotiation, audio-policy routing, AudioFlinger output, packet emission and encoder bitrate. Each is a separate proof point.
- Handle 0 indicates a failed/unavailable audio hardware module, not a successfully loaded module.
- Never assume an XML layout or binary offset is reusable across devices/ROMs.
- Keep untouched binaries and hashes; refuse unknown sources.
- Preserve XInclude namespaces, SELinux labels and vendor policy ownership.
- Verify speaker output, headset output, Bluetooth reconnect and reboot separately.
- A UI menu entry or Hi-Res label does not prove a specific LHDC bitrate.

For a new device, follow [PORTING.md](PORTING.md) and [DEVELOPER.md](DEVELOPER.md).

## 9. External references

- Savitech LHDC Codec for AOSP Android 13 integration project: https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2
- Independent LHDC V5 encoder implementation and quality-index table: https://github.com/WillyBilly06/LHDC-V5-Encoder
- Independent Android A2DP codec-specific API notes (not a vendor guarantee): https://github.com/WillyBilly06/BDK-AUDIO-APP/blob/main/docs/validation/2026-10-20-android-codec-api.md
- Android 13 A2DP Developer options controller: https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android13-release/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java
- Xiaomi support note about Developer options codec controls: https://www.mi.com/uk/support/article/KA-07821/
- OPPO Enco X3s official specifications: https://www.oppo.com/en/accessories/enco-x3s/specs/

## 10. Provenance and completeness

This research log is reconstructed from the diagnostic files that were available in the conversation, the two original module ZIPs supplied by the device owner, the captured settings screenshots, and the technical findings preserved in the discussion. The large initial conversation export mentioned by the owner was not present in the current file set or in this repository when these notes were written. This is a technical summary, not a verbatim transcript. Append later measurements and PR revisions as new evidence becomes available.
