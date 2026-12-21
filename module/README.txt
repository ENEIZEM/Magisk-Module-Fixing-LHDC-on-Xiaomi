Unified LHDC V5 Fix for Xiaomi sweet — v1.0.0

TARGET
- Redmi Note 12 Pro 4G, model 2209116AG, codename sweet
- Android 13 / SDK 33
- HyperOS build V816.0.34.0.THGMIXM
- Validated with OPPO Enco X3s

WHAT IT INSTALLS
- SHA-verified ARM32 and ARM64 Qualcomm Bluetooth library whitelist patch.
- Systemless audio-policy overlay routing A2DP through the existing QTI Bluetooth Audio policy/HAL.
- Optional A2DP offload-property experiment (off by default).

INSTALL
Install this ZIP from Magisk -> Modules -> Install from storage. Reboot after installation succeeds.
The installer disables the known older standalone module IDs to avoid duplicate overlays.
Keep the old LHDC_A2DP_Policy_Fix_sweet_v1.0 disabled.

VERIFY
With OPPO Enco X3s connected and music playing, inspect the Bluetooth device card for
LHDC V5 / HD Audio and run dumpsys bluetooth_manager, media.audio_policy and
media.audio_flinger. See the repository README and docs/RESEARCH for exact checks.
Developer-options quality choices do not reliably persist on this firmware. A 900 kbit/s
session is not claimed or guaranteed by this release.

ROLLBACK
Disable this module in Magisk and reboot. All changes are systemless overlays.

LICENSE
The project license applies to original project files only. Qualcomm/Xiaomi vendor
libraries remain third-party proprietary components and retain their owners' rights.
