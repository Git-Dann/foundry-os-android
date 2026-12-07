# ADR-0004: Capability-based device abstraction

**Status:** Accepted, 2026-12-04

## Decision
Devices publish a `DeviceProfile` (class, display shape, capabilities). Features declare required capabilities (`FeatureRequirements`) and report what is missing instead of hiding or crashing. `LOCAL_INFERENCE` is only granted after a model is installed and benchmarked on the device, never from chip name.

## Consequences
- The same profile JSON can be sent by an ESP32 companion over BLE or by the Android app to Foundry at registration.
- Layouts adapt by class and shape (round displays, no display), not by model.
