# Threat model (v0.2)

Scope: Environment A app, capture, local storage, sync to an ingest endpoint. Remote execution and persistent memory get their own threat model before implementation (spec §23).

## Assets
1. Recorded audio (may contain confidential client and personal data)
2. Access tokens for Foundry or an ingest endpoint
3. Metadata: titles, timestamps, workspace ids
4. Integrity of what the user sees (sync state must be true)

## Trust boundaries
Device app sandbox ▸ Android Keystore ▸ network ▸ ingest endpoint ▸ processing providers.

## Threats and controls (STRIDE)

| Threat | Example | Control in place | Gap / next |
|---|---|---|---|
| Spoofing | Rogue endpoint receives audio | User-entered endpoint; release builds HTTPS-only with system CAs | Certificate pinning for Foundry hosts once known; device pairing instead of pasted tokens |
| Tampering | Segment altered in transit or on disk | SHA-256 per segment, server verifies before ack; WAV repair re-hashes from disk | Sign manifests with a device key (Keystore) |
| Repudiation | "I never uploaded that" | Server logs create/segment/complete per upload id | Use Foundry `recordAuditEntry` when implemented there |
| Information disclosure | Lost phone, backups, logs | App-private storage (credential-encrypted on Android 10+); backup and device transfer exclude files, DB and prefs; token encrypted with AES-GCM Keystore key; no audio, transcript or token is logged | SQLCipher for the DB (TD-003); optional per-recording encryption for workspaces that require it |
| Information disclosure | Cleartext on LAN | Cleartext allowed in **debug builds only** for the dev server | — |
| Denial of service | Storage exhaustion during long meeting | Refuse to start below 200 MB free; stop cleanly below 50 MB with audio kept | Warn earlier with projected time remaining |
| Elevation | Covert recording | Microphone FGS starts only from a visible user action; ongoing notification with Stop; Android privacy indicator untouched; `START_NOT_STICKY` so capture never auto-restarts | — |
| Elevation | Another app opens the assistant to use the microphone | Listens by itself only when Foundry is the phone's chosen assistant; always visible, never over the lock screen, stops when closed; audio stays in memory; refused while recording | Android's assist intent is public, so the opener can't be checked |
| Elevation | Someone nearby says "yes" to a change | Approval needs a tap; speech is never accepted as one | — |
| Tampering | Speech model swapped at the source | Exact version and SHA-256 pinned in the app; a mismatch is deleted | — |
| Information disclosure | "Phone only" recording sent by mistake | Checked at queueing and again at sending; no server fallback for its transcript | A recording already sent can't be recalled |
| Elevation | Untrusted content steering agents | Not applicable yet (no agents) | Enforced in host design (ADR-0008) |

## Credentials
- No API keys or shared secrets in the APK or repo. Compiling a shared workspace key into a client binary is the specific pattern to avoid.
- Target state: per-device credential issued by Foundry at pairing, short-lived access token, refresh bound to device key, revocable from Foundry.

## OWASP MASVS (v2) status

| Group | Status |
|---|---|
| STORAGE | Partly met: private storage, backup exclusion, Keystore secrets. DB not separately encrypted. |
| CRYPTO | Met for what exists: AES-256-GCM via Keystore, SHA-256 integrity. |
| AUTH | Not met: no Foundry sign-in yet (blocker B4). |
| NETWORK | Partly met: TLS-only release config. No pinning. |
| PLATFORM | Met: components not exported except launcher activity and tile (system-bound permission). |
| CODE | R8 minification on release. Dependency audit and SBOM in CI: to do. |
| RESILIENCE | Out of scope for now. |
| PRIVACY | Partly met: visible recording, no analytics, processing destination shown. Consent prompts for meeting participants: to do. |
