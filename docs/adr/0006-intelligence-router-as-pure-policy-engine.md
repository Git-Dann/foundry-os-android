# ADR-0006: Intelligence router as a pure policy engine

**Status:** Accepted, 2026-12-04

## Decision
Routing is a pure function in `core:model` over a catalogue of `DestinationDescriptor`s and a `RoutingContext`. It returns Route, Queue, AskUser or Refuse with a user-facing reason. Adapters do I/O; the router never does.

## Consequences
- Every privacy rule is unit-tested and identical on every runtime.
- The UI can always show where data will go and why, before it goes.
- Cost and latency are not yet inputs; add them as descriptor fields when real providers exist.
