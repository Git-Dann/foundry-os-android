# Foundry OS

An AI-native operating environment for Gitwork Foundry, starting as a native Android app on a Pixel 8 Pro and built to grow into a launcher, a dedicated-device mode, a Foundry system image and purpose-built hardware.

**Status:** installed on a Pixel 8 Pro and updating itself. The newest parts (on-phone speech, home screen, voice assistant) are tested off-device only. See [implementation status](docs/status/implementation-status.md).

**Try it on a phone:** see [docs/guides/phone-setup.md](docs/guides/phone-setup.md).

## What works today
- Record on the device with no network: voice notes, meetings and other modes, with pause, bookmarks and a microphone foreground service.
- Recordings are written in 60-second, hashed WAV segments and survive app kills and reboots.
- [Transcripts made on the phone](docs/guides/on-phone-speech.md), with speakers, offline. A recording can be kept on the phone only.
- [Foundry as the home screen and assistant](docs/guides/dedicated-phone.md): your day, tasks, recordings and apps, and hold the power button to talk.
- Queue a recording; it uploads resumably and idempotently to an ingest endpoint, which verifies every segment.
- The processing result lands in the Foundry inbox. Every state (on device, queued, uploading, processing, processed, failed, cancelled) is shown as it really is.
- Foundry's design system (tokens, fonts, widget cards) generated from the Foundry web source.

Recordings sync to Foundry after signing in. The bundled **dev server** is for testing: it stores and verifies audio but does not transcribe.

## Build
Requirements: JDK 21, Android SDK with platform 37.1, Node 22.

```bash
./gradlew :app:assembleDebug          # APK: app/build/outputs/apk/debug/
./gradlew test                        # unit + Robolectric tests
node scripts/generate-tokens.mjs      # after editing design/tokens/foundry.tokens.json
```

## Try the vertical slice
```bash
DEV_INGEST_TOKEN=pick-a-token node tools/dev-ingest-server/server.mjs --port 8787
adb install app/build/outputs/apk/debug/app-debug.apk
```
In the app: Settings → endpoint `http://<your-laptop-LAN-IP>:8787`, token as above → Save. Record, stop, open the recording, Queue for sync. The receipt appears in Inbox. Debug builds only (release builds refuse plain HTTP).

Pixel diagnostics (read-only): `./scripts/device-diagnostics.sh`.

## Layout
```
app/                 Screens, navigation, composition root, Quick Settings tile
core/model/          Platform-independent domain: sync, outbox, routing, capabilities
core/designsystem/   Foundry tokens (generated), fonts, components
core/database/       Room schema (exported in schemas/)
core/audio/          Capture engine, WAV segments, recovery, foreground service
core/sync/           Outbox processor, ingest client, WorkManager, secret store
core/device/         Capability detection
design/tokens/       foundry.tokens.json, the design source of truth
tools/dev-ingest-server/  Reference ingest server (test only)
docs/                Audit, architecture, ADRs, security, OS strategy, API, status
```

## Documentation
| | |
|---|---|
| [Audit (2026-12-04)](docs/audit/2026-12-04-audit.md) | What exists in Foundry, what's reusable, blockers |
| [Architecture](docs/architecture/overview.md) · [Data model](docs/architecture/data-model.md) | Layers, modules, flows, ownership |
| [ADRs](docs/adr/README.md) | Decisions and the limits they introduce |
| [Operating environments](docs/os/operating-environments.md) | Launcher, dedicated device, system image, DSU and dual boot on the Pixel |
| [Design system](docs/design/design-system.md) | Token mapping, OS extensions, drift found in Foundry |
| [Threat model](docs/security/threat-model.md) | STRIDE, MASVS status |
| [API contract](docs/api/foundry-os-ingest-v1.openapi.yaml) · [Foundry integration](docs/api/foundry-integration.md) | Ingest v1, proposed Foundry changes |
| [Roadmap](docs/status/roadmap.md) · [Risks](docs/status/risk-register.md) · [Tech debt](docs/status/tech-debt.md) · [Limitations](docs/status/known-limitations.md) · [Testing](docs/status/testing.md) · [Dependencies](docs/status/dependencies.md) · [Devices](docs/status/device-compatibility.md) | Status |

## Rules this codebase holds to
No mock data in production paths. No control that doesn't work. No state shown that hasn't happened. No silent cloud fallback. No secrets in the repo or APK. No destructive device operations without explicit approval.
