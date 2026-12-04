# Gitwork Foundry integration plan

What Foundry OS needs from Foundry (`Git-Dann/docs-by-gitwork`), what exists, and proposed additions. **No backend changes have been made.** Everything below needs approval and would be built in docs-by-gitwork following its CLAUDE.md conventions (zod validation, `apiOk`/`apiError`, `workspaceIdForRequest`, `recordAuditEntry`, rate limiting).

## Reuse as-is
| Need | Foundry endpoint |
|---|---|
| Sign in (staff) | `POST /api/auth/mobile-callback` with a Google ID token. Needs an **Android OAuth client** in the same Google Cloud project (blocker B4). |
| Sign in (guests, other workspaces) | `POST /api/auth/mobile-password` |
| Identity on requests | Middleware verifies the mobile JWT and forwards `x-foundry-user-*` |
| Meetings list and notes | `GET /api/clients/{slug}/meetings`, `…/meetings/{id}` |
| Tasks | Existing task routes (used by foundry-mac) |

## Extend
| Change | Why | Risk |
|---|---|---|
| `DeviceToken.platform = "android"`; accept FCM or UnifiedPush tokens in `/api/devices/register` (the schema comment already anticipates this) | Push for results and approvals | Low. Additive. Current zod schema requires hex APNs tokens, so needs a discriminated union by platform. |
| `Meeting.source` (`google_meet` / `device`) and `recordingId` | Device recordings become Scribe meetings | Low. Additive, nullable. |

## New, proposed
### 1. `/api/os/v1/uploads…` and `/api/os/v1/jobs/{id}`
Exactly `foundry-os-ingest-v1.openapi.yaml`. Auth: mobile JWT (reject workspace `API_KEY`, as `/api/devices/register` already does). Storage: object storage, not the app server disk (Cloudflare R2 with signed URLs is a reasonable fit). Processing: a worker transcribes (provider chosen by workspace policy) and reuses Scribe's summariser to produce `summary`, `decisions`, `actionItems`, creating a `Meeting` row so the result also appears in Foundry.

### 2. Devices with capabilities
`POST /api/os/v1/devices` with the `DeviceProfile` JSON; `DELETE /api/os/v1/devices/{id}` (revocation); list in Foundry settings. Tokens issued per device so one lost phone can be revoked without signing the user out elsewhere.

### 3. Device event stream
`GET /api/os/v1/events` (SSE) for job completion, approvals and agent events while the app is open; push for when it isn't.

### 4. Agent sessions and approvals (later)
See ADR-0008. Probably best as its own service; Foundry stores the audit trail and device trust.

## Versioning
Paths carry `/v1`. Additive fields only within v1; clients ignore unknown fields (the Android client is configured this way). A breaking change ships as `/v2` alongside `/v1` with a deprecation window.
