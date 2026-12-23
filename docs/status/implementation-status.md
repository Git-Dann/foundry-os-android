# Implementation status

Updated 2026-12-23. "Verified" means a test exercised it. "Untested on device" means it compiles and is covered by JVM/Robolectric tests but has **not run on a phone** (no device or emulator was available, audit B1/B2).

## Production-track (built, needs device validation)
| Capability | State | Evidence |
|---|---|---|
| Domain: sync states, outbox, backoff, routing, capabilities | Verified | 15 JVM tests |
| Design tokens from Foundry, theme, components | Verified (compile + contrast) | 3 tests; UI never rendered |
| WAV segment writer, crash repair, hashing | Verified | 4 tests |
| Crash/kill recovery against real Room schema | Verified | Robolectric test |
| Live capture with AudioRecord, FGS, notification | **Untested on device** | Compiles; logic reviewed |
| Storage guard, system-silencing detection | **Untested on device** | — |
| Outbox: idempotent enqueue, resumable upload, backoff, give-up, auth failure | Verified | 7 tests with fakes + 1 on real Room |
| HTTP client contract | Verified | 3 MockWebServer tests |
| Kotlin client ↔ dev server end to end | Verified (manually run, env-gated) | `DevServerEndToEndTest` passed 2026-12-04 |
| Dev ingest server | Verified | 2 Node contract tests |
| Keystore-encrypted token storage | **Untested on device** | Robolectric can't exercise AndroidKeyStore |
| WorkManager scheduling | **Untested on device** | — |
| Screens: Home, Capture, Recording, Inbox, Settings/diagnostics | **Untested on device** | Compiles |
| Quick Settings capture tile | **Untested on device** | — |
| Playback of recordings | **Untested on device** | — |

## Vertical slice (spec §40 step 8)
| Step | State |
|---|---|
| Launch Foundry | Built, untested on device |
| Start an offline recording | Built, untested on device |
| Stop and save | Built, untested on device |
| Recover after restart | Built; recovery verified in Robolectric |
| Display local status | Built |
| Queue for sync | Built; verified |
| Sync through an authorised test endpoint | Built; verified end to end against the dev server |
| Receive a processing result | Verified (receipt only; no transcription anywhere yet) |
| Show it in the inbox | Built; inbox write verified |

## Experimental / not started
System distribution (D), hardware (E), Agent SDK streaming with per-tool approvals, sound pack, trimming/export/sharing, capture templates, microphone selection, Bluetooth input handling, telemetry, release signing, baseline profiles and benchmarks.

## Remote agents, step one (2026-12-04)
| Item | Status | Evidence |
|---|---|---|
| Agent relay (dev) | Done | `tools/dev-ingest-server/agent-relay.mjs`, `host.test.mjs` |
| Agent host with allowlisted actions and approvals | Done | `tools/agent-host/host.mjs`, 6 end-to-end tests |
| Agents screen on device | Built, not yet run on a device | `app/.../ui/AgentsScreen.kt`, `AgentApiTest` |
| Agent sessions persisted on device | Not done | Sessions live in memory; reopen the screen and they're gone (relay keeps them) |
| Approval notifications when app is closed | Not done | Needs push or a foreground poller |

## Foundry connection and assistant (2026-12-07)
Built and unit-tested; not yet run on a device or against a deployed Foundry (backend PRs are drafts).

| Item | Status | Evidence |
|---|---|---|
| Sign in with Foundry (OAuth PKCE, refresh, revoke); a Foundry outage never signs out | Built | `FoundryAuth.kt`, `FoundryAuthTest` |
| Tasks (tick off, with Undo) and Calendar (a fortnight) screens | Rendered; tasks tested against a real Foundry | `PlanScreens.kt`, `ScreensTest`, `RealFoundryTest` |
| Sending survives dropped calls, lost answers and signing in again | Tested off-device against a real Foundry | `Outbox.kt`, `OutboxProcessorTest`, `RealFoundryTest` |
| Meetings from Foundry: summary, decisions, action items (tick off), people, dates, follow-ups, open questions, transcript with speakers | Built | `MeetingScreen.kt`, `InboxScreen.kt`, `OsApi.kt` |
| Assistant chat with approve/decline and phone actions | Built | `AssistantScreen.kt` |
| Memory (view, add, forget) | Built | Settings → Assistant |
| Morning briefing, opt-in | Built | `BriefingWorker.kt`, `BriefingScheduleTest` |
| Consent prompt for Meeting and Interview modes | Built | `CaptureScreen.kt` |
| Launcher mode and kiosk (device owner) | Built | `DedicatedPhone.kt`, `docs/guides/dedicated-phone.md` |
| Foundry-issued agent host tokens | Built | Agents → Add a machine; `tools/agent-host` reads `FOUNDRY_AGENT_HOST_ID` |
| Lint | Not run | lint-gradle isn't in the offline cache here; CI runs it |

## Push, signing, benchmark (2026-12-08)
| Item | Status | Evidence |
|---|---|---|
| Notifications without Google (UnifiedPush) | Built; needs Foundry PR #997 deployed and a distributor app such as ntfy | `FoundryPush.kt`, `FoundryPushTest` |
| Agent sessions kept across screens and restarts | Built | `RecentSessions` in `AgentsScreen.kt`, `RecentSessionsTest` |
| Release signing from your own key; CI release workflow | Built; needs your key | `app/build.gradle.kts`, `.github/workflows/release.yml`, `docs/guides/release-signing.md` |
| On-phone transcription benchmark | Removed 2026-12-23, replaced by real transcription (below) | |

## The app as the phone (2026-12-23)
Tested off-device only. "Rendered" means the real screen was drawn in Robolectric and looked at.

| Item | Status | Evidence |
|---|---|---|
| On-phone transcripts with speakers: resumable, offline | Built; real models tested on x86, not on a phone | `speech/`, `RealSpeechTest`, `TranscriberTest`, `SpeechLogicTest` |
| Speech download: resumable, hash-checked | Built | `PackStore.kt`, `PackStoreTest` |
| "Only on this phone" recordings | Built | Checked at queueing and sending: `OutboxProcessorTest` |
| Transcript sent to Foundry with the audio | Built; needs Foundry's §443 routes | `Outbox.kt`, `OutboxProcessorTest` |
| Home screen: today, tasks, action items, agents, recordings, pinned apps | Built, rendered; today's card needs Foundry's §443 routes | `HomeScreen.kt`, `DayFeedTest`, `ScreensTest` |
| Search over apps, recordings and what was said | Built, rendered | `SearchScreen.kt`, `LauncherTest`, `ScreensTest` |
| Voice assistant on the power button | Built, panel rendered; microphone and power button untested | `AssistActivity.kt`, `Conversation.kt`, `ScreensTest` |
| Spoken answers | Built; real voice tested on x86 (transcribed back word for word) | `VoiceOutput.kt`, `RealSpeechTest` |
| Kiosk that allows pinned apps | Built, untested on a device | `DedicatedPhone.kt` |

## Easier to use (2026-12-23)
| Item | Status | Evidence |
|---|---|---|
| Back at the top of every sub-screen, icons, motion | Built, rendered | `TopBar.kt`, `Motion.kt`, `ScreensTest` |
| Says why there's no transcript, with the button that helps | Built | `TranscriptNotice.kt`, `TranscriptNoticeTest` |
| Player: seek, 15 s back and forward, up to 2× speed, tap a line or a bookmark to hear it | Built; **sound untested on a device** | `Player.kt`, `TranscriptNoticeTest` |
| All recordings: search, filters, slide to delete | Built, rendered | `RecordingsScreen.kt`, `ScreensTest` |
| Rename and delete, here and in Foundry | Verified against a real Foundry run locally | `RealFoundryTest`, `ScreensTest` |
| Name the speakers, here and in Foundry | Verified against a real Foundry run locally | `RealFoundryTest`, `OutboxProcessorTest`, `RenameDialogTest` |
| File under a client, before or after sending | Verified against a real Foundry run locally | `RealFoundryTest`, `OutboxProcessorTest` |
| Record, and be reminded you're recording, from any screen | Built, rendered | `FoundryRoot.kt`, `ScreensTest` |

Filing, renaming and deleting in Foundry need its §449 routes, and naming speakers its §452 ones. Against an older Foundry the phone says so, and changes nothing.
