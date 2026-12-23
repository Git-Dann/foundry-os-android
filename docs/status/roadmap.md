# Roadmap

Workstreams follow spec §36. Order within each is the intended sequence. Nothing here is dropped; later items wait on earlier ones or on blockers.

## Next (in order)
Done since the first version: Foundry sign-in, ingest, on-phone transcription, the home screen, the assistant, remote agents, signed automatic updates.

1. **Use it on the Pixel for a week**: time a one-hour meeting's transcript, watch heat and battery, try the power button, record results in `device-compatibility.md`.
2. **Foundry work on the phone**: tasks, clients and calendar as full screens, and Android widgets.
3. **Name the speakers**: let someone say who "Speaker 1" is, and carry it to Foundry.
4. **Device owner setup** on a freshly reset phone, with pinned apps in lock-task mode.
5. **A Foundry system image**: only after the above, on a second Pixel, with a recovery plan (see [operating environments](../os/operating-environments.md)).

## Workstreams
| # | Workstream | Done | Next |
|---|---|---|---|
| 1 | Foundations | Audit, architecture, ADRs, threat model v0.1, tokens, capability model, core interfaces, local schema | Threat model for remote execution and memory |
| 2 | Experience | Home as the launcher, Capture, Inbox, Assistant, Search, Settings, theme | Sound and haptics service, motion, accessibility pass on device |
| 3 | Capture and memory | Segmented capture, recovery, outbox, sync, inbox, transcripts, search | Opus transcode, trimming, export, templates, speaker names |
| 4 | Intelligence | Router and policies, on-phone speech, assistant through Foundry | On-phone answers for simple questions |
| 5 | Remote computing | Host agent, relay, approvals | Approval notifications while the app is closed |
| 6 | Operating system | Strategy, DSU and recovery analysis | Cuttlefish environment, GSI test, second Pixel, GrapheneOS-based build evaluation |
| 7 | Hardware | Capability profiles, shared contracts | Companion protocol draft (BLE GATT), Pocket prototype on a cheap Android handset |
| 8 | Ecosystem | Versioned contract | Extension model doc, multi-device sync |
