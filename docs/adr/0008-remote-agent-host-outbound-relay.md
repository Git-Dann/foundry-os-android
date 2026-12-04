# ADR-0008: Remote agent host over an outbound relay

**Status:** Proposed. Not implemented.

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
