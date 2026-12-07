# ADR-0005: Segmented PCM WAV for capture v1

**Status:** Accepted, revisit when an Opus encoder is chosen

## Context
Recordings must survive process death, reboots and power loss, must not sit in memory, and must feed transcription.

## Decision
Capture 16 kHz, mono, 16-bit PCM with `AudioRecord` into 60-second WAV segments in app-private storage. Write a zero-size header on open, fsync roughly every 2 seconds of audio, patch the header on close, and repair headers from file length on recovery. Hash each closed segment (SHA-256).

## Why not the alternatives
| Option | Problem |
|---|---|
| MediaRecorder + AAC/MP4 | MP4 is unreadable without its final index; a crash loses the file. |
| MediaCodec AAC in ADTS | Recoverable, but lossy before transcription and adds a codec path to test. |
| Opus in Ogg | Best size and recoverable, but needs libopus via NDK or a vetted library; not chosen yet. |

## Consequences
- About 1.9 MB per minute, 115 MB per hour. A 3-hour meeting is about 350 MB.
- Segments upload and verify independently, which makes resume simple.
- 16 kHz is the native rate of Whisper-family models, so no resampling for local transcription.

## Limitations introduced
- **Limitation:** 8 to 10 times larger than Opus. Costs storage and upload data.
- **Affected:** 3 (capture), connectivity costs.
- **Migration path:** add a background transcode step (WAV segment to Opus) after a segment is closed and hashed; keep WAV until the Opus copy is verified; the contract already carries `format` per upload.
- **Migration cost:** low to medium.
