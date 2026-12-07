# Roadmap

Workstreams follow spec §36. Order within each is the intended sequence. Nothing here is dropped; later items wait on earlier ones or on blockers.

## Next (in order)
1. **Run on the Pixel** (B1/B2): install debug build, walk the vertical slice, run `scripts/device-diagnostics.sh`, fix what breaks. Record results in `device-compatibility.md`.
2. **Foundry sign-in** (B4): Credential Manager + Google ID token → `/api/auth/mobile-callback`; email/password path; token in `SecretStore`; sign-out and revoke.
3. **Foundry ingest endpoints** (B3): implement the v1 contract in docs-by-gitwork behind a feature flag; point the app at it; device recordings become Scribe meetings.
4. **Transcription**: whisper.cpp adapter on device (benchmark tiny/base/small on Tensor G3 for speed, RAM, heat, battery) and a Foundry-side transcriber; route via `IntelligenceRouter` with a local-only option.
5. **Launcher (Environment B)**: disabled-by-default HOME alias, app list, search, return-to-previous-launcher.
6. **Approvals inbox and remote host prototype** (ADR-0008) on the Mac.

## Workstreams
| # | Workstream | Done | Next |
|---|---|---|---|
| 1 | Foundations | Audit, architecture, ADRs, threat model v0.1, tokens, capability model, core interfaces, local schema | Threat model for remote execution and memory |
| 2 | Experience | Home, Capture, Inbox, Settings, theme | Launcher, navigation for more surfaces, sound and haptics service, motion, accessibility pass on device |
| 3 | Capture and memory | Segmented capture, recovery, outbox, sync, inbox | Opus transcode, trimming, export, templates, transcripts model, search |
| 4 | Intelligence | Router and policies | Providers (Foundry, local whisper.cpp, Anthropic), conversations, context |
| 5 | Remote computing | Design (ADR-0008) | Host agent, relay, pairing, approvals |
| 6 | Operating system | Strategy, DSU and recovery analysis | Cuttlefish environment, GSI test, second Pixel, GrapheneOS-based build evaluation |
| 7 | Hardware | Capability profiles, shared contracts | Companion protocol draft (BLE GATT), Pocket prototype on a cheap Android handset |
| 8 | Ecosystem | Versioned contract | Extension model doc, multi-device sync |
