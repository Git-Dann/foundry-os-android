# Data model and ownership

Schema: `core/database/schemas/…/1.json` (Room v1, exported and committed).

| Entity | Owner (source of truth) | Conflict policy | Deletion |
|---|---|---|---|
| Recording | **Device** until a destination acknowledges; then both hold it, device keeps the original audio | Device edits title/mode; remote never overwrites local audio | Deleting locally removes audio and segments (cascade). Remote deletion propagation: not built (TD-005) |
| Audio segment | **Device** | Immutable once closed (hash fixed) | Cascades with recording |
| Bookmark | **Device** | Append-only | Cascades |
| Outbox operation | **Device** | Single writer (the processor) | Kept for history; pruning not built (TD-006) |
| Inbox item | **Remote** (result of processing) copied locally | Insert-ignore on deterministic id (`job:<jobId>`) | Local only today |
| Settings | **Device** | Single writer | — |
| Secrets | **Device**, Keystore-encrypted | — | Overwritten on change |

Planned entities (from spec §28) not yet in the schema, added with their features and a migration each: transcripts and transcript segments, speakers, notes, tasks, conversations, messages, agents, agent sessions and events, approvals, providers, models, memories, notifications, audit events, workspaces, devices.

Rules for future entities:

- Client-generated UUIDs so offline creation never collides.
- Every entity records which side owns it. Remotely authoritative data (projects, tasks from Foundry) is cached read-mostly; local edits go through the outbox as operations, not row overwrites.
- No generic last-write-wins for user text. Notes and transcripts corrections use field-level merge or keep both versions for the user to resolve.
- No `fallbackToDestructiveMigration`. Each version bump ships a `Migration` and a migration test.
