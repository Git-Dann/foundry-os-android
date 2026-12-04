# ADR-0007: Manual constructor injection instead of Hilt

**Status:** Accepted, revisit at ~25 bindings

## Context
The spec suggests Hilt "or another justified solution". The graph today is about ten objects, all process singletons. AGP 9 with built-in Kotlin is new, and Hilt adds an annotation-processing step.

## Decision
One composition root (`AppContainer`) constructs everything. Classes take dependencies through constructors only, so moving to Hilt, Koin or Metro later is a wiring change.

## Consequences
- Fewer build moving parts and faster builds.
- Scoping (per-workspace, per-session) has to be done by hand. When that need appears, adopt a DI framework.
