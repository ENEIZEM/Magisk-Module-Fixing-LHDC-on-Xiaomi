**Languages**: [English](RESEARCH.md) | [Русский](RESEARCH.ru.md)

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
| 0x8009 | 9 | AUTO/adaptive | adaptive, not a fixed target |

This mapping is useful for interpreting the codec-specific field, but the phone's own A2DP encoder status remains the runtime confirmation. An index alone should not be treated as proof of transmitted bitrate.

### Captured attempts before the current pending bitrate work

| Capture | Requested UI state | Runtime codec-specific value | Encoder state |
|---|---|---:|---|
| after900_* | 900 kbit/s | 0x8003 | LOW_256 / 256000 |
| negotiate900_* after Bluetooth restart | 900 kbit/s attempt | 0x8004 | LOW_320 / 320000 |
| 900reboot_* after reboot and reconnect | attempted 900, later UI showed adaptive | 0x8004 | LOW_320 / 320000 |

In the earlier after900 snapshot, codec priority was 1000000. That is a codec-priority field, not a 1-Mbit/s bitrate. After the later Bluetooth restart, the priority was 20001, the ordinary LHDC V5 codec priority, while the actual quality was LOW_320.

The screenshots clarified the exact visible options, but none of the previously inspected runtime states showed both codecSpecific1=0x8007 and the encoder reporting HIGH / 900000. Therefore a working 900-kbit/s session was not established. The reason the UI request was not reflected remains unresolved: the UI may not be issuing the preference expected by the vendor stack, a reconnect may restore the negotiated default, the peer/stack may clamp the setting, or the vendor encoder may limit selectable modes. Do not patch 0x8007 into memory or a file without confirming the supported API and response; doing so could leave the phone and headset with inconsistent expectations.

The newest lhdc_900_apply.txt and lhdc_900_now.txt captures are analysed in section 11 below.

## 6. Offload-property experiment

A third, experimental module named lhdc_flag_test ran:

~~~sh
resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
~~~

and logged the property before/after. There was no evidence that this made LHDC use hardware offload or increased the bitrate. That experiment was later removed from the normal module: it changed A2dpOffloadEnabled to false and broke music routing to the headset. The property is not changed by the current module.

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

This research log is reconstructed from the complete initial conversation export, the original diagnostic files, the two source module ZIPs, the additional Bluetooth HCI trace, the supplied screenshots and the latest bitrate captures. It is a technical reconstruction with commands and measured results, not a verbatim transcript. Append new measurements and changes as further evidence becomes available.


## 11. Additional findings restored from the original investigation

### The feature flag was necessary, but it was not the final fix

The first diagnostic search found the LHDC runtime libraries:

~~~sh
adb shell su -c "find /vendor /odm /system /product -iname '*lhdc*' 2>/dev/null"
~~~

The actual XML was found under `/product/etc/device_features/sweet.xml`, not vendor. Its `support_lhdc` value was false. A grep for both `support_lhdc` and `support_lhdc_offload` found only `support_lhdc=false`; the latter key was absent. After the systemless feature-flag test, the local codec list grew to include V5, V1, V3 and V2, but the selectable list for Enco X3s still contained only SBC/AAC. That is why the whitelist patch was the next necessary fix.

### Why the HCI result mattered

The HCI response for the headset's LHDC endpoint was:

~~~text
00 FF 3A 05 00 00 35 4C 30 16 11 40 00
~~~

The important fields were vendor ID `0x0000053A`, codec ID `0x4C35` and version `0x11`. The headset offered LHDC V5 and the phone queried its endpoint. The earlier phone trace then configured SBC and AAC, without an LHDC `SET_CONFIGURATION`. This directed attention away from HeyMelody and toward the handset's codec parsing/allowlist.

### NLSound and HeyMelody conclusions

The inspected NLSound Vendor Hi-Fi step affected `support_lhdc_offload`, not the missing/false `support_lhdc` feature registration. The code only adjusted an existing `a2dp_lhdc` port if present; it did not create one. Its generic Bluetooth improvements were unrelated to enabling LHDC V5 on this exact device. HeyMelody's region and Golden Sound scan did not alter codec negotiation. These approaches were not included in the tested module.

### The two A2DP controls must stay distinct

The Developer options item to disable Bluetooth A2DP hardware offload did not give us a useful LHDC result; an early Bluetooth dump continued to show `A2dpOffloadEnabled: true`. The separate Magisk property test `persist.bluetooth.a2dp_offload.disabled=true` did flip the general state to false, but it broke phone-to-headphone music routing. Restoring false recovered playback. Do not copy that property experiment into a module or interpret it as a prerequisite for LHDC software encoding.

### Newest bitrate capture (21 December 2026)

The latest `lhdc_900_now.txt` reported a playing, connected LHDC V5 session at 48 kHz / 24-bit / stereo, but the applied `mCodecSpecific1` was 32771 (`0x8003`) and the encoder reported `LOW_256` / `256000` bit/s. Codec priority was 1000000; that number is not the transmission bitrate. The dump also said `A2dpOffloadEnabled: true`.

The paired `lhdc_900_apply.txt` contained repeated `LHDC not enabled in offload currently` messages and software encoder activity: a 20 ms encoder interval, 4 frames per iteration, PCM reads and emitted packets (for example 648-byte encoded packet output). It did not contain a logged `setCodecConfigPreference` call or a `0x8007` configuration. The paired dump and log therefore confirm active LHDC software encoding at 256 kbit/s, not a 900 kbit/s session.

Earlier captures varied between `0x8003 / LOW_256 / 256000` and `0x8004 / LOW_320 / 320000`. No provided capture shows `0x8007` and `HIGH / 900000` together.

### Why the Developer options codec choice resets

The AOSP A2DP Developer options controller explicitly documents that the selected codec setting is **not persisted into permanent storage**. When the user chooses a quality, Settings builds a codec config and calls `BluetoothA2dp.setCodecConfigPreference()`; it then optimistically updates the displayed preference. When the Bluetooth service reconnects, the controller reads the current negotiated codec config again and updates the UI from that actual state. This is a source-level explanation for why the selection is transient and can revert after Bluetooth-service reconnect or reboot. It does not by itself explain why a 900 kbit/s selection becomes 256/320 kbit/s; the latter still requires tracing the exact requested value and the vendor stack's applied configuration.

The Android Bluetooth API documents `setCodecConfigPreference()` as a hidden/System API guarded by `BLUETOOTH_CONNECT` and `BLUETOOTH_PRIVILEGED` (or an eligible Companion Device Manager association). A normal third-party app or plain ADB shell therefore cannot be assumed to have permission to call it. We have not yet implemented a persistence hook in this Magisk module; the next task is to trace the Settings request through the Android Bluetooth service and native stack, then determine a safe system-level way to re-apply the preference after each connection.

AOSP source references: [A2DP Developer options controller](https://android.googlesource.com/platform/packages/apps/Settings/%2B/fdb5a1ce2a428a5ccd789b35fd79aee30bd4d98d/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java) and [BluetoothA2dp.setCodecConfigPreference API](https://android.googlesource.com/platform/packages/modules/Bluetooth/%2B/57b823f4f7/framework/java/android/bluetooth/BluetoothA2dp.java).

### Why we did not add a bitrate-force service

The encoder library exposes functions including `lhdcv5BT_set_bitrate` and `lhdcv5BT_get_bitrate`, and the stack contains references to `lhdcv5BT_get_handle`. The setter takes a live encoder handle and a quality index; the handle lifecycle and callable interface in this exact vendor build have not yet been verified. Calling it with a guessed pointer or patching a config field blindly could crash Bluetooth or leave the phone and headset with mismatched configurations.

Android's `BluetoothA2dp.setCodecConfigPreference()` is a hidden/System API guarded by `BLUETOOTH_PRIVILEGED`. A regular third-party app or plain ADB shell is not automatically allowed to call it. The next step is to trace the Developer options preference through Android Settings → Bluetooth service → native codec config, and inspect where the selected 900 request becomes 256/320. Only then should a persistent bitrate policy be implemented.

### Current state for context handoff

- Fix 1: `support_lhdc=true` overlay — included in the main module.
- Fix 2: Qualcomm ARM32/ARM64 whitelist patch — included.
- Fix 3: corrected QTI AudioPolicy route — included; Bluetooth headphone sound works.
- Fix 4: fixed bitrate — still unresolved; latest measurement 256 kbit/s, previous capture 320 kbit/s; no 900 kbit/s proof.
- Old offload-property service and the early broken audio-policy ZIPs must remain disabled/unused.
