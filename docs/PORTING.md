**Languages**: [English](PORTING.md) | [Русский](PORTING.ru.md)

# Porting checklist

This module is locked to Redmi Note 12 Pro 4G (2209116AG / sweet), Android 13 SDK 33, HyperOS V816.0.34.0.THGMIXM. Treat it as a case study, not a universal Qualcomm LHDC fix.

## Before changing code

1. Record model, product, codename, SoC, Android SDK, ROM fingerprint/build and Bluetooth chipset.
2. Collect the active audio policy XML, vendor QTI policy XML (if present), VINTF fragments, HAL library paths and permissions/SELinux contexts.
3. Capture dumpsys media.audio_policy, media.audio_flinger and bluetooth_manager while the headset is connected and audio is playing.
4. Identify whether the phone uses QTI Bluetooth Audio HAL or a legacy A2DP HAL. A zero module handle means the module did not load.
5. Check whether the target Bluetooth stack actually contains LHDC V5 support. Find the device whitelist gate, identify its function and disassemble the return path in both 32-bit and 64-bit libraries.

## Binary patch requirements

- Pull untouched libraries from the target ROM. Do not patch a library already overlaid by another module.
- Record file size, ELF architecture, source path and SHA-256.
- Identify the exact function and code path with symbols/strings plus disassembly; do not copy this project's offsets.
- Make the smallest instruction change possible and preserve file length/ELF layout.
- Verify the result hash and test the matching 32-bit and 64-bit processes.
- If the original hash or surrounding code differs, stop. Do not force fixed offsets.

## Audio-policy requirements

- Rebuild from the target ROM's own XML, not from this project's generated output.
- Understand which A2DP HAL module is loadable and whether routes/ports are duplicated across modules.
- Preserve XML namespaces, XIncludes, ordering, SELinux label and file permissions.
- Prefer the vendor-provided QTI policy/HAL when that is the supported path on the target.
- Validate the resulting XML before installing it; keep an untouched backup for rollback.
- Do not edit /vendor or VINTF as a shortcut.

## Runtime verification

For each incremental change, verify:
- LHDC V5 is selected in the Bluetooth service, not just listed in Developer options.
- AudioPolicy has a loaded module with non-zero handle and A2DP output.
- AudioFlinger routes to AUDIO_DEVICE_OUT_BLUETOOTH_A2DP.
- The vendor encoder is active and emits packets.
- The encoder reports the expected quality/bitrate separately from the UI selection.
- Speaker, headset, reconnect and reboot paths still work.

## Port report to provide

A useful port report includes device/build identity, hashes of untouched and patched libraries, exact disassembly around the change, before/after XML diff, HAL/VINTF evidence, SELinux context, installer logs and runtime dumps. Never claim a bitrate or compatibility level that is not present in the captured runtime evidence.
