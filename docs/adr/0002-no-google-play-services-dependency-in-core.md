# ADR-0002: No Google Play Services dependency in core paths

**Status:** Accepted, 2026-12-04

## Context
A Foundry system image may be de-Googled (AOSP or GrapheneOS-based). Play Services, Gemini Nano/AICore and FCM may not exist there.

## Decision
Core capture, storage, sync and UI use only AOSP/AndroidX APIs. Fonts are bundled, not fetched through the Play Services font provider. Push, sign-in and on-device Gemini are optional adapters selected at runtime by capability.

## Consequences
- Bundled fonts add about 1.1 MB.
- Push needs two adapters later: FCM where Play Services exist, and UnifiedPush or a Foundry-held WebSocket elsewhere.
- Google Sign-In (needed for Foundry staff accounts today) must have a non-Play fallback: Credential Manager where available, otherwise browser OAuth with PKCE.

## Limitations introduced
None for Environment A. Prevents a large rewrite for Environment D.
