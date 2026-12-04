# Implementation status

Updated 2026-12-04. "Verified" means a test exercised it. "Untested on device" means it compiles and is covered by JVM/Robolectric tests but has **not run on a phone** (no device or emulator was available, audit B1/B2).

## Production-track (built, needs device validation)
| Capability | State | Evidence |
|---|---|---|
| Domain: sync states, outbox, backoff, routing, capabilities | Verified | 15 JVM tests |
| Design tokens from Foundry, theme, components | Verified (compile + contrast) | 3 tests; UI never rendered |
| WAV segment writer, crash repair, hashing | Verified | 4 tests |
| Crash/kill recovery against real Room schema | Verified | Robolectric test |
| Live capture with AudioRecord, FGS, notification | **Untested on device** | Compiles; logic reviewed |
| Storage guard, system-silencing detection | **Untested on device** | — |
| Outbox: idempotent enqueue, resumable upload, backoff, give-up, auth failure | Verified | 7 tests with fakes + 1 on real Room |
| HTTP client contract | Verified | 3 MockWebServer tests |
| Kotlin client ↔ dev server end to end | Verified (manually run, env-gated) | `DevServerEndToEndTest` passed 2026-12-04 |
| Dev ingest server | Verified | 2 Node contract tests |
| Keystore-encrypted token storage | **Untested on device** | Robolectric can't exercise AndroidKeyStore |
| WorkManager scheduling | **Untested on device** | — |
| Screens: Home, Capture, Recording, Inbox, Settings/diagnostics | **Untested on device** | Compiles |
| Quick Settings capture tile | **Untested on device** | — |
| Playback of recordings | **Untested on device** | — |

## Vertical slice (spec §40 step 8)
| Step | State |
|---|---|
| Launch Foundry | Built, untested on device |
| Start an offline recording | Built, untested on device |
| Stop and save | Built, untested on device |
| Recover after restart | Built; recovery verified in Robolectric |
| Display local status | Built |
| Queue for sync | Built; verified |
| Sync through an authorised test endpoint | Built; verified end to end against the dev server |
| Receive a processing result | Verified (receipt only; no transcription anywhere yet) |
| Show it in the inbox | Built; inbox write verified |

## Experimental / not started
Launcher (B), dedicated device (C), system distribution (D), hardware (E), Foundry sign-in, Foundry ingest endpoints, local transcription, intelligence providers, Agent SDK streaming with per-tool approvals, Foundry-issued agent credentials, memory and search, sound pack, trimming/export/sharing, capture templates, microphone selection, Bluetooth input handling, consent workflow, telemetry, release signing, baseline profiles and benchmarks.

## Remote agents, step one (2026-12-04)
| Item | Status | Evidence |
|---|---|---|
| Agent relay (dev) | Done | `tools/dev-ingest-server/agent-relay.mjs`, `host.test.mjs` |
| Agent host with allowlisted actions and approvals | Done | `tools/agent-host/host.mjs`, 6 end-to-end tests |
| Agents screen on device | Built, not yet run on a device | `app/.../ui/AgentsScreen.kt`, `AgentApiTest` |
| Agent sessions persisted on device | Not done | Sessions live in memory; reopen the screen and they're gone (relay keeps them) |
| Approval notifications when app is closed | Not done | Needs push or a foreground poller |
