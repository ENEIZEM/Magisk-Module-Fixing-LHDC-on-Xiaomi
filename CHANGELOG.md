# Changelog

## 1.1.0 — LHDC V5 Fix for Xiaomi sweet

- Restored the first feature-flag fix in the main module: systemless `support_lhdc=false` → `true` in `sweet.xml`.
- Included the ARM32 and ARM64 Qualcomm LHDC V5 whitelist patches.
- Included the corrected QTI A2DP routing fix from policy module v1.0.3.
- Removed the forced A2DP offload property experiment from the installable module; it had broken music routing on the tested phone.
- Added strict device/build guards and automatic disabling of the three older standalone module IDs.
- Updated the research notes with the new 900 kbit/s diagnostic capture. The actual encoder state was LOW_256 / 256000 bit/s; 900 kbit/s remains under investigation.
- Added bilingual documentation, the porting checklist, screenshots and custom project license.

## 1.0.0 — earlier draft

- Combined the whitelist and QTI policy changes but did not yet include the Xiaomi feature flag in the package.
- Preserved an offload property experiment that is now excluded from the normal module because it broke audio routing.
