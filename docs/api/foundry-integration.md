# Gitwork Foundry integration

What Foundry OS uses on Foundry (`Git-Dann/docs-by-gitwork`). The backend side is built on two draft pull requests there (ingest, then intelligence stacked on it). **Nothing is merged or deployed**: until it is, only the dev server in `tools/dev-ingest-server` answers these calls.

## Sign in with Foundry
OAuth 2.1 authorisation code with PKCE (S256). Public client `foundry-os-android`, no secret in the app, scope `os`. Redirect: `uk.co.gitwork.foundry.os:/oauth/callback` (`…os.dev:` for debug builds). Access tokens last an hour; refresh tokens 30 days and rotate on use. Both live in the Keystore-backed `SecretStore`. Code: `core/sync/FoundryAuth.kt`.

The `os` scope reaches `/api/os/v1/*` only. It cannot call Foundry's MCP or any other API.

## Endpoints (`/api/os/v1`, bearer = the OAuth access token)
| Area | Calls | Client |
|---|---|---|
| Ingest | `POST uploads`, `PUT uploads/{id}/segments/{n}`, `POST uploads/{id}/complete`, `GET jobs/{id}` (see `foundry-os-ingest-v1.openapi.yaml`) | `HttpIngestApi` |
| Meetings | `GET meetings`, `GET meetings/{id}`, `PATCH action-items/{id}` | `OsApi` |
| Your recordings | `GET clients`, `PUT uploads/{id}/client` or `PATCH meetings/{id}` `{clientId, title}`, `PATCH uploads/{id}` `{title}`, `DELETE uploads/{id}`, `DELETE meetings/{id}` | `HttpIngestApi`, `OsApi` |
| Assistant | `POST assistant`, `POST assistant/actions/{id}`, `GET briefing` | `OsApi` |
| Memory | `GET/POST memories`, `DELETE memories/{id}` | `OsApi` |
| Agents | `POST/GET agent/hosts`, `DELETE agent/hosts/{id}`, sessions and approvals per `foundry-os-agent-v1.md` | `AgentApi`, `OsApi` |

Parsing is lenient: unknown fields are ignored, so Foundry can add fields within v1.

## What happens on Foundry
1. Segments land in Foundry's upload store. A recording becomes a private `Meeting` (source `FOUNDRY_OS`), visible only to the person who recorded it, until they file it under a client. Then everyone who can open that client in Portal can read it; the client can't unless someone shares it.
2. A worker container (no database credentials, no AI key) claims the upload, transcribes with whisper.cpp and splits speakers with pyannote, then sends the transcript back.
3. Foundry's assistant extracts summary, decisions, action items with due dates, people, dates, follow-ups and open questions, using the workspace's own Anthropic key.
4. Audio is deleted after 30 days. Transcripts and notes stay.

## The assistant
Runs on Foundry with the workspace key. It can read through the same tools Foundry's MCP offers and search your recordings. Anything that changes Foundry (create or update a task, comment) comes back as a pending action that you approve on the phone; it expires after 10 minutes and runs once. Reminders and "start recording" come back as phone actions that you confirm. Nothing on the phone holds an AI key.

## Versioning
Paths carry `/v1`. Additive fields only within v1. A breaking change ships as `/v2` alongside `/v1` with a deprecation window.
