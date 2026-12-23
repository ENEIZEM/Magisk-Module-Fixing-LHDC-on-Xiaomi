**Languages**: [English](LSPOSED_RUNTIME_DIAGNOSTICS.md) | [Русский](LSPOSED_RUNTIME_DIAGNOSTICS.ru.md)

# LSPosed runtime diagnostics — 2026-12-22

## Test target

- Device: Xiaomi Redmi Note 12 Pro 4G, model `2209116AG`, codename `sweet`.
- ROM: HyperOS `V816.0.34.0.THGMIXM`, Android 13 / SDK 33.
- Headset: headphones supporting LHDC V5 and up to 1 Mbps on this codec.
- Add-on: `LHDC V5 Bitrate Fix 0.3.0-diagnostics`, legacy Xposed API 82, LSPosed v2.2.3.
- Both LSPosed scopes were enabled: `com.android.settings` and `com.android.bluetooth`.

The test used continuous music playback and a Full HCI snoop capture. The user selected 256 kbit/s and then 900 kbit/s. The selection timestamps below come from the module log; the Bluetooth state and media-packet observations were cross-checked against the supplied dumpsys and HCI files.

## 1. The module attaches to the intended processes

The LSPosed log confirms:

- The module loaded into `com.android.settings` and `com.android.bluetooth`.
- The runtime identity matched the guarded target: `sweet`, `2209116AG`, `V816.0.34.0.THGMIXM`, SDK 33.
- The Settings ConfigStore setter and `createCodecConfig()` hooks were installed.
- The concrete `BluetoothQualityDialogPreferenceController.writeConfigurationValues(int)` hook was installed.
- The Android `BluetoothA2dp.setCodecConfigPreference(...)` hook was installed.
- Bluetooth-process hooks were installed for A2dpService, A2dpCodecConfig, A2dpNativeInterface and A2dpStateMachine.

This is evidence that the optional add-on is loaded and observing the intended Settings-to-Bluetooth path on this build.

## 2. Selecting 256 kbit/s changes the active configuration

At **23:11:40.681**, the Settings controller passed the stock row value `0x8000`. The add-on mapped it to `0x8003`.

The Bluetooth process then showed:

1. A2dpService received `codecSpecific1=0x8003`.
2. A2dpCodecConfig saw the request with `isSelectable=true`.
3. A2dpNativeInterface submitted the codec configuration containing `0x8003`; its Java/JNI wrapper returned `true`.
4. The subsequent codec-config event reported `0x8003`, changing the active configuration from the earlier `0x8004` to `0x8003`.

The Full HCI capture shows a matching media-stream change shortly after the selection:

| Observation | Before selecting 256 | After selecting 256 |
|---|---:|---:|
| HCI media packet length | 427 bytes | 671 bytes |
| RTP payload | 406 bytes | 650 bytes |
| RTP timestamp step | 480 samples / 10 ms | 960 samples / 20 ms |
| Approx. RTP-payload throughput | 325 kbit/s | 260 kbit/s |

The packet-level rate is an estimate based on captured RTP payload bytes and packet cadence, not a substitute for the vendor encoder's own bitrate field. The new stream is consistent with `LOW_256`.

The A2DP state log also reports audio `STOPPED` at 23:11:41.003 and `STARTED` at 23:11:41.966. This is consistent with the brief interruption the user heard when selecting 256.

## 3. Selecting 900 kbit/s is mapped and submitted, but does not become active

At **23:11:50.671**, the Settings controller passed `0x8003` for the 900-kbit/s row (the stock controller uses the row position as the quality index). The add-on mapped that value to **`0x8007`**.

The subsequent log proves that the mapped value travelled through the Android Java Bluetooth path:

1. `BluetoothA2dpConfigStore.setLhdcSpecificValue(int)` finished with `0x8007`.
2. `createCodecConfig()` produced `codecSpecific1=0x8007`.
3. `BluetoothA2dp.setCodecConfigPreference(...)` received `0x8007`.
4. `A2dpService.setCodecConfigPreference(...)` received `0x8007`.
5. `A2dpCodecConfig.setCodecConfigPreference(...)` saw the requested value `0x8007` and logged `isSelectable=true`.
6. `A2dpNativeInterface.setCodecConfigPreference(...)` submitted an array containing `0x8007`; its Java/JNI wrapper returned `true`.
7. The following codec-config event reported the active value as **`0x8003`**, not `0x8007`.

The HCI capture matches that readback: after the 900-kbit/s selection, the media packets remain 671 bytes with a 20-ms cadence and 650-byte RTP payload. There is no second packet-layout transition. The final Bluetooth dump reports:

- `codecSpecific1=32771 (0x8003)`
- `LHDC quality mode: LOW_256`
- `LHDC transmission bitrate: 256000`

This also matches the user's observation: there was no audible interruption on the 256 → 900 selection, because the active stream did not change.

## 4. What is proven — and what is not

**Proven:**

- The add-on's forward mapping is correct for the tested choices.
- The 900-kbit/s request is changed to `0x8007` before the Android Bluetooth API call.
- `0x8007` reaches the Bluetooth service and the A2dpNativeInterface Java/JNI wrapper.
- The subsequent active codec event is still `0x8003`.
- The encoder/dump and HCI media stream remain consistent with LOW_256.

**Not proven:**

- The logs do not identify which downstream component chooses or restores `0x8003`.
- They do not prove that the headset rejected 900 kbit/s.
- A `true` return from the Java/JNI wrapper only confirms that the call was accepted by that wrapper; it is not proof that the requested LHDC quality became active.
- `isSelectable=true` is not a bitrate-specific acceptance result. The selectable-capabilities record does not enumerate separate LHDC quality indices.
- The capture does not establish that LHDC uses hardware offload. The global `A2dpOffloadEnabled` field is not sufficient evidence.

The remaining problem is therefore **downstream of the corrected Settings mapping and the Java-side codec-preference submission**. The first active-state callback after the 900 request still reports `0x8003`. Further work must inspect the exact QTI/native implementation and the negotiation path; it must not assume a headset-side rejection.

## 5. Separate diagnostics issues in the LSPosed module

The current log contains two implementation issues which do not invalidate the forward-mapping result:

- The reverse/current-row hook is **not installed**. The module reports `controller reader not found in hierarchy of com.android.settings.development.bluetooth.BluetoothQualityDialogPreferenceController`. Thus the current UI readback mapping is not yet runtime-verified.
- A diagnostic attempt to hook the abstract base method `AbstractBluetoothDialogPreferenceController.writeConfigurationValues(int)` fails because abstract methods cannot be hooked. The concrete override on `BluetoothQualityDialogPreferenceController` is installed and executes successfully. The abstract-method attempt should be skipped in a cleanup build.

## 6. Next investigation

The next step is read-only inspection of the exact native Bluetooth/QTI libraries loaded by this ROM:

1. Record the resolved on-device paths for `libbluetooth_qti.so` and related Bluetooth JNI/native libraries.
2. Pull copies for local analysis and record their SHA-256 hashes and ELF ABI.
3. Trace the JNI/native preference path from `A2dpNativeInterface.setCodecConfigPreference` to the QTI codec-configuration update and callback.
4. Identify where the requested `0x8007` is discarded, normalized, or replaced by `0x8003`. Do not patch until that branch and its runtime conditions are established.
5. Keep the existing main Magisk overlays, vendor files, VINTF and offload properties unchanged during this investigation.

The raw HCI and LSPosed logs are intentionally not committed to this public repository: they contain device identifiers and Bluetooth metadata. This report contains only the derived, non-address-specific observations.
