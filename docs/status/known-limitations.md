# Known limitations

- **Never run on a device.** All Android behaviour is unverified until the Pixel test (roadmap item 1).
- **No transcription or summaries anywhere.** The only processing destination is the dev server, which verifies and stores audio and says so.
- **No Foundry sign-in.** Sync uses a manually entered endpoint and bearer token.
- **Recording continues when the microphone is taken** (e.g. a phone call): Android delivers silence. The UI and notification say so; the gap isn't marked in the recording yet.
- **One recording at a time.** By design for now.
- **Release builds refuse plain HTTP.** The dev server on a LAN only works with debug builds.
- **No microphone selection or Bluetooth headset routing.** Uses the default input.
- **Cancel is impossible once processing has started**: the v1 contract has no cancel for jobs.
- **Interruption recovery** loses at most the last ~2 seconds of audio before a sudden power loss (fsync interval); a clean process kill loses nothing written to the file.
