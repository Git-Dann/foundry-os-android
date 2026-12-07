# Foundry OS architecture

## Principles

1. **Offline first.** Capture never depends on a network, a backend or a model. The device is the source of truth for anything it created until a destination confirms receipt.
2. **Capabilities, not models.** Features ask "is there a microphone?" not "is this a Pixel?".
3. **Contracts over code reuse.** Android, AOSP system services, Linux devices and microcontroller companions share data models, API contracts, design tokens and behaviour specs. They don't share a runtime.
4. **Nothing pretends.** No mock data in production paths. No state shown that hasn't happened. No control shown that doesn't work.
5. **Policy never widens.** Privacy and routing policies only narrow where data can go. No silent fallback to the cloud.

## Layers

| # | Layer | Responsibility | Today |
|---|---|---|---|
| 1 | Foundry Experience | Screens, flows, intents | `app` (Home, Capture, Recording, Inbox, Settings) |
| 2 | Foundry System UI | Launcher, tiles, notifications, lock-screen surfaces, control centre | Quick Settings tile, recording notification |
| 3 | Foundry Core | Capture, outbox, sync, settings, diagnostics | `core:audio`, `core:sync` |
| 4 | Foundry Intelligence | Routing, providers, local models | Router in `core:model`; no providers yet |
| 5 | Foundry Knowledge | Recordings, transcripts, memory, search | Room schema in `core:database` |
| 6 | Foundry Connectivity | HTTPS transport, resumable upload, events | `HttpIngestApi`, WorkManager |
| 7 | Foundry Security | Keystore secrets, network policy, backup exclusion | `SecretStore`, network security config |
| 8 | Device Abstraction | Capability profiles | `core:model` device types, `core:device` |
| 9 | Platform Integration | Android today; AOSP system services later | Android APIs only, no privileged calls |
| 10 | Hardware | Pixel 8 Pro reference; future Foundry devices | — |

## Modules and dependency direction

```
app ──► core:designsystem ──► core:model
 │ ├──► core:audio ─────────► core:database ──► core:model
 │ ├──► core:sync ──────────► core:database
 │ └──► core:device ────────► core:model
 └────► core:model
```

Rules:

- `core:model` is pure Kotlin/JVM. No Android imports. It is the contract with non-Android runtimes and the first candidate for Kotlin Multiplatform if a second Kotlin target appears (ADR-0003).
- Feature UI never touches a provider SDK, HTTP client or DAO it doesn't own. Screens observe flows and call repositories.
- New modules are created when they buy an ownership or dependency boundary, not in advance. There are no empty modules.

Planned modules, created when work starts: `core:intelligence` (provider adapters), `core:knowledge` (search, embeddings), `feature:launcher` (Environment B), `integrations:foundry` (Foundry API client), `apps/mac-host` (TypeScript remote host, likely in or beside `foundry-mac`).

## Vertical slice: capture to inbox

```
User taps Record ─► CaptureEngine.start() ─► Room: recording RECORDING
                    RecordingService (FGS microphone) shows ongoing notification
AudioRecord ─► 60 s WAV segments, fsync every ~2 s ─► Room: segment rows (path, bytes, sha256)
User taps Stop ─► Room: recording SAVED, sync LOCAL
  (process killed instead?) ─► next launch: recoverInterrupted() repairs headers, re-hashes, RECOVERED
User taps "Queue for sync" ─► OutboxRepository: outbox row QUEUED (idempotency key recording:<id>)
SyncWorker (network + battery + storage constraints) ─► OutboxProcessor.step():
   createUpload (idempotent) ─► server lists segments it already has
   putSegment × n with X-Content-SHA256 ─► each verified server-side, marked uploaded locally
   complete ─► jobId, state PROCESSING
   poll job ─► COMPLETED ─► Inbox row "job:<jobId>" (idempotent), recording COMPLETED
Failures: network/5xx/429 ─► QUEUED with full-jitter backoff; 401/403/4xx ─► FAILED with reason
```

Every arrow that changes state is persisted before the next starts, so the process can die anywhere and resume.

## Operating environments

Environments A to E (native app, launcher, dedicated device, system distribution, dedicated hardware) are covered in `docs/os/operating-environments.md`. The architecture above is the same for all of them; what changes is which layer-9 implementation sits under the core services.

## Intelligence routing

`IntelligenceRouter` is a pure function from (request, policy, context, catalogue) to a decision: Route, Queue, AskUser or Refuse, each with a user-facing reason. Rules, all tested:

- Under Automatic it prefers the most private capable destination: on-device, then your own infrastructure, then Foundry, then third parties.
- Data sensitivity is a hard ceiling per destination and per workspace locality.
- If a permitted destination is unreachable, the request queues. It never fails over to a less private one.
- Local-only never yields anything but on-device, even when that means refusing.

Provider adapters (Foundry, whisper.cpp, Anthropic, remote Mac host) implement `IntelligenceDestination` in their own modules and register a `DestinationDescriptor`. None are implemented yet.

## Remote Claude Code (designed, not built)

See ADR-0008. Summary: a host agent on the Mac (Node/TypeScript using the Claude Agent SDK) opens an **outbound** authenticated connection to a relay; the phone talks to the relay, never to the Mac directly. The host enforces a project allowlist, runs tools under the SDK's permission system, and sends every destructive or external action to the phone as an approval request with the exact command or diff. No remote shell.
