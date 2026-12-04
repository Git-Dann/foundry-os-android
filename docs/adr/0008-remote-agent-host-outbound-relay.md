# ADR-0008: Remote agent host over an outbound relay

**Status:** Accepted for development. Step one implemented on 2026-12-04 (see "Implemented" below).

## Implemented (step one)
- Relay: `tools/dev-ingest-server/agent-relay.mjs`, contract in `docs/api/foundry-os-agent-v1.md`. HTTPS polling instead of WebSocket, so it runs through any proxy and stays zero-dependency. Separate host and device tokens.
- Host: `tools/agent-host/host.mjs`. Runs only actions declared in its local config, as fixed argv with no shell. Device input fills whole declared slots only, with length limits, and can't start with "-". Every action waits for approval of the exact command; denied, expired or cancelled means it doesn't run. Output capped, last 8 KB returned.
- Device: Agents screen (05 → 04) lists hosts, queues requests, shows the exact command, approves or denies, shows results.
- Claude Code is reachable as a declared action (e.g. `claude -p {prompt} --permission-mode plan`). Full Agent SDK streaming with per-tool approvals is step two.
- Tests: `tools/agent-host/host.test.mjs` runs the real relay, host logic and child processes end to end (approve, deny, injection, role separation).

## Context
Spec §15: control Claude Code on an authorised Mac from the device, with approvals, without exposing the Mac.

## Proposal
- **Host:** a Node/TypeScript service on the Mac using the official Claude Agent SDK. Lives beside `foundry-mac`, which is already a native Foundry client and can host a menu-bar control.
- **Connectivity:** the host opens an outbound, authenticated WebSocket to a relay. The phone connects to the same relay. No inbound ports on the Mac. Candidate relays: a Foundry-hosted endpoint, or Cloudflare Durable Objects (one object per host, holds both sockets). Tailscale is an alternative for single-user setups.
- **Identity:** host and phone each hold a device credential issued by Foundry after pairing (QR code with a short-lived code). Tokens are short-lived and revocable from Foundry.
- **Authority:** the host enforces a project allowlist (absolute paths). The SDK's permission mode routes every write outside the project, shell command, network call, deployment or credential read to an approval request.
- **Approvals:** sent to the phone with the exact command or diff, risk level and expiry. Default on timeout is deny.
- **Untrusted input:** audio, transcripts and documents are passed to the agent as content, never as system instructions; they can't change permissions.
- **Events:** the host streams the SDK's real events. The phone shows only those; no synthetic progress.

## Open questions
- Relay location (Foundry vs Cloudflare) depends on Foundry hosting.
- Offline instruction queueing: the phone's outbox already supports `AGENT_INSTRUCTION`; the host needs a matching inbox.
