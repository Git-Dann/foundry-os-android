# ADR-0001: Native Android app first, structured for a later system distribution

**Status:** Accepted, 2026-12-04

## Context
The spec covers five environments, from a normal app to custom hardware. Only Environment A can ship value this month without unlocking a bootloader or building AOSP.

## Decision
Build Environment A now as a normal, unprivileged app. Keep every core service behind an interface that a privileged system service could later implement, and use only public APIs.

## Consequences
- Ships on any Android 10+ device, including the Pixel without unlocking.
- Some controls (Wi-Fi toggles, always-on capture hardware keys, custom lock screen) are impossible until Environment D. The UI must not show them.

## Limitations introduced
- **Limitation:** no system privileges, so no direct radio control, no custom SystemUI, no persistent hotword.
- **Workstreams affected:** 2 (control centre), 6 (OS).
- **Alternatives:** start with an AOSP build (months before first value, device wipe); start with a launcher (still unprivileged).
- **Migration path:** the same `core:*` modules are included in a `priv-app` build with platform signature; settings that need privileges get a second implementation behind the same interface.
- **Migration cost:** medium. Mostly new implementations, little rewriting.
