# Risk register

| ID | Risk | Likelihood | Impact | Mitigation | Owner |
|---|---|---|---|---|---|
| R1 | Capture code fails on real hardware (FGS rules, OEM audio quirks) | Medium | High | Run on Pixel first; device test matrix; recovery means audio is still kept | Eng |
| R2 | Foundry backend work not prioritised; OS stays on dev server | Medium | High | Contract is small and additive; dev server proves it | Owner |
| R3 | Pixel bootloader unlock wipes the primary phone | Low (gated) | High | Never without written approval; use a second device; recovery plan in OS doc | Owner |
| R4 | WAV storage costs (115 MB/hour) annoy users on long meetings | High | Medium | Opus transcode (ADR-0005 migration path); storage warnings | Eng |
| R5 | Recording consent and UK GDPR obligations for meetings | Medium | High | Consent prompt per meeting mode, workspace policy, retention controls. Legal review before client use | Owner |
| R6 | Google Pixel AOSP sources less public than before | High | Medium | Base Environment D on a maintained distribution (GrapheneOS) after licence review | Eng |
| R7 | Dependency on AGP 9 / Kotlin 2.5 early in their lifecycle | Low | Low | Versions pinned in catalogue; CI builds | Eng |
| R8 | Remote agent host becomes an unrestricted shell by accident | Low | Critical | Allowlist, SDK permission gates, approvals with exact commands, default deny | Eng |
| R9 | Local model licences (Gemma, Whisper variants) restrict commercial use | Medium | Medium | Licence check per model before shipping a download | Eng |
| R10 | Design drift between Foundry web and OS | Medium | Low | Single token file; generator check in CI; drift list in design doc | Design |
