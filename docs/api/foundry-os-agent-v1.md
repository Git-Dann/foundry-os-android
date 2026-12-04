# Foundry OS agent relay, contract v1

Base: `/api/os/v1/agent`. JSON. Bearer tokens. The relay never executes anything.

Two roles with separate tokens. A device token can't call host routes and a host token can't call device or ingest routes (403).

## Device
| Method and path | Purpose |
|---|---|
| `GET hosts` | Hosts that have checked in: `hostId`, `name`, `actions[]` (`id`, `description`, `risk`, `params[]`), `online` (seen in the last 60 s) |
| `POST sessions` | `{idempotencyKey, hostId, action, args}`. Args are strings, up to 4000 chars each. 404 unknown host, 422 action not offered. The same key returns the same session |
| `GET sessions/{id}` | State, events, `pendingApproval`, `result` |
| `POST sessions/{id}/cancel` | Cancels. A running process is stopped by the host on its next check |
| `POST approvals/{id}` | `{decision: APPROVE or DENY}`. Single use (409 after a decision). Deny cancels the session |

## Host
| Method and path | Purpose |
|---|---|
| `POST host/heartbeat` | `{hostId, name, actions[]}`. Declares what it offers |
| `GET host/next/{hostId}` | Claims the oldest queued session (200) or returns 204 |
| `POST host/sessions/{id}/events` | `APPROVAL_REQUEST {summary, detail, risk}`, `PROGRESS {message}`, `COMPLETED or FAILED {exitCode, output, truncated, message}`. 409 if the session is finished |
| `GET host/approvals/{id}` | `decision` (PENDING, APPROVED, DENIED, EXPIRED) and `sessionState` |

## States
`QUEUED → WORKING → WAITING_FOR_APPROVAL → WORKING → COMPLETED | FAILED`, and `CANCELLED` from any non-final state. Approvals expire after 10 minutes and expiry counts as deny.

## Rules the host enforces (not the relay)
- Only actions in its local config. The program is fixed, never a parameter.
- Parameters fill whole argv slots, have a length limit, no NUL, no leading `-` unless the action opts in.
- `detail` in the approval is the exact command that will run, including the working directory.
- Minimal environment (PATH, HOME, LANG). Output capped at 64 KB, last 8 KB returned.

## Production gaps
Dev relay only. Production needs Foundry-issued per-device and per-host credentials, TLS, rate limits, audit log retention and push for approvals. See ADR 0008.
