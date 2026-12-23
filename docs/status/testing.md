# Testing

```bash
./gradlew test                         # all JVM + Robolectric unit tests
node --test tools/dev-ingest-server/server.test.mjs
node scripts/generate-tokens.mjs --check

# End-to-end against the live dev server (optional)
DEV_INGEST_TOKEN=t node tools/dev-ingest-server/server.mjs --port 8787 &
DEV_INGEST_URL=http://127.0.0.1:8787 DEV_INGEST_TOKEN=t ./gradlew :core:sync:testDebugUnitTest
```

Against a real Foundry, running locally with throwaway data (never production: it makes, moves and deletes recordings):

```bash
FOUNDRY_E2E_URL=http://127.0.0.1:3100 FOUNDRY_E2E_REFRESH=<refresh token for its phone client> \
  ./gradlew :app:testDebugUnitTest --rerun --tests '*RealFoundryTest*'
```

It checks the notes too, so that Foundry needs an AI, or a stand-in for one. Set `FOUNDRY_E2E_BAD_URL` to a proxy in front of the same Foundry that cuts calls off, loses answers and says 502, and it also sends eight notes through that. Each refresh token works for one run.

Pictures of the screens: `FOUNDRY_SCREENS=/tmp/screens ./gradlew :app:testDebugUnitTest --tests '*ScreensTest*'`. Real speech models: [on-phone speech](../guides/on-phone-speech.md).

| Suite | Tests | Covers |
|---|---|---|
| core:model | 15 | Sync transitions, backoff, routing policy invariants, capability gaps |
| core:designsystem | 3 | AA contrast for painted pairs (light, dark), widget label |
| core:audio | 5 | WAV header, crash repair, hashing, recovery on real Room |
| core:sync | 11 (+1 env-gated) | Outbox state machine, resume, idempotency, give-up, auth, HTTP contract, real Room lifecycle, live server |
| app | 50+ (+4 env-gated) | Transcript bookkeeping on real Room, chunking, speaker linking, voice commands, downloads, app search, every main screen drawn |
| dev server | 2 | Auth, resume, idempotency, hash verification, honest result |

Failure scenarios from spec §33 covered so far: intermittent network, backend errors, invalid auth, process terminated mid-recording, missing files, duplicate uploads, failed sync. Not yet: real low battery, overheating, storage exhaustion on device, permission revoked mid-recording, multi-hour sessions, real device restart.
