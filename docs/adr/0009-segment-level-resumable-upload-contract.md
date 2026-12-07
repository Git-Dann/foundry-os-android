# ADR-0009: Segment-level resumable upload contract

**Status:** Accepted, 2026-12-04

## Decision
Uploads are a session created with a full manifest (index, bytes, SHA-256 per segment) and an idempotency key. Each segment is PUT separately with its hash in `X-Content-SHA256`; the server verifies before acknowledging. Creating the session again with the same key returns the same session and the list of segments already held.

## Why not tus or byte ranges
Segments are already the unit of recovery and hashing (ADR-0005). Resuming at 60-second granularity wastes at most about 1.9 MB. tus would add a protocol and library for little gain at this size.

## Consequences
- Simple to implement in Next.js (Foundry) or a Worker.
- Very large single segments (if segment length grows) would need byte-range resume. Revisit if segments exceed about 10 MB.
