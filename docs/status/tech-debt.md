# Technical debt

| ID | Item | Why it exists | Fix |
|---|---|---|---|
| TD-001 | No UI tests or screenshot tests | No device/emulator in this session | Compose UI tests + Roborazzi screenshots in CI |
| TD-002 | WAV only, no compression | ADR-0005 | Opus transcode after close |
| TD-003 | Room DB not separately encrypted | Relies on Android file-based encryption | SQLCipher, key in Keystore |
| TD-004 | `AppContainer` manual DI | ADR-0007 | Adopt a DI framework at ~25 bindings |
| TD-005 | No remote deletion propagation | No remote store yet | Delete operation in outbox + server endpoint |
| TD-006 | Outbox history never pruned | Small volumes today | Prune completed ops after N days |
| TD-007 | Sync endpoint and token entered by hand | No pairing flow | Foundry device pairing (QR) |
| TD-008 | Settings screen reads device profile on composition | Simplicity | Move to a ViewModel, compute off main thread |
| TD-009 | Notification uses a platform drawable as small icon | No Foundry monochrome notification icon yet | Add a proper 24dp icon from the F mark |
| TD-010 | Inbox expand/collapse state is not saved across process death | Simplicity | `rememberSaveable` |
