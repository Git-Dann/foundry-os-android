# ADR-0003: Platform-independent domain module; defer Kotlin Multiplatform

**Status:** Accepted, 2026-12-04

## Context
Future targets include Linux devices and microcontroller companions. The spec asks for KMP only where it brings measurable value.

## Decision
Put domain rules (sync state machine, outbox, backoff, routing, capabilities) in `core:model`, a pure Kotlin/JVM module with no Android imports. Do not adopt KMP yet. Microcontrollers share the JSON contracts and behaviour specs, not code.

## Consequences
- Domain logic is tested on the JVM in milliseconds.
- Converting `core:model` to a KMP module later is mechanical: it already has no platform dependencies (`java.util.UUID` is the only JVM API, swappable).

## Revisit when
A second Kotlin target is committed (desktop host in Kotlin, Linux device running Kotlin/Native, or iOS sharing logic).
