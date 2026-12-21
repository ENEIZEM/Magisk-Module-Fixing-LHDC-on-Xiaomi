# Changelog

## 1.0.0 — initial unified package

- Combined the Qualcomm LHDC V5 whitelist patch and the QTI Bluetooth audio-policy routing fix into one Magisk module.
- Added a reversible, opt-in A2DP-offload property experiment (disabled by default).
- Added exact device/build checks, duplicate-module safeguards and bilingual installer output.
- Added SHA-256-verified host-side patch/build scripts; proprietary vendor libraries are not stored in the public source repository.
- Documented the investigation, observed routing behavior, bitrate tests and porting constraints.
- LHDC V5 routing is validated on `sweet`; a fixed 900 kbit/s session is not yet validated.
