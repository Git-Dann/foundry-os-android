# Known limitations

- **Little device testing.** Install, sign-in and updates are confirmed on the Pixel 8 Pro. On-phone speech, the home screen, the assistant and the kiosk haven't been tried on a phone.
- **On-phone speech is English only**, needs about 800 MB of storage and roughly 1 GB of memory while working. Its speed, heat and battery use on the Pixel are unknown.
- **Speakers are numbered until you name them**, and short interjections can go to the wrong person.
- **The assistant can't be woken by voice.** Hold the power button or tap Talk. It can't listen while a recording is running.
- **Any app can open the assistant panel** once Foundry is the phone's assistant, because Android starts it with a public intent. It listens visibly, never over the lock screen, and changes still need a tap.
- **No widgets from other apps** on the home screen, no folders and no notification dots.
- **A renewal answer lost at the wrong moment signs the phone out.** Foundry cancels the old sign-in as it issues the new one, so if that one answer never arrives you sign in again. Recordings wait and then carry on. Fixing it means a short overlap on Foundry's side.
- **Files shared from other apps** go through Android's own decoders, which haven't been tried on a phone.
- **Foundry's server-side transcription isn't running yet.** Recordings sent without a phone transcript wait for it.
- **Recording continues when the microphone is taken** (e.g. a phone call): Android delivers silence. The UI and notification say so; the gap isn't marked in the recording yet.
- **One recording at a time.** By design for now.
- **Release builds refuse plain HTTP.** The dev server on a LAN only works with debug builds.
- **No microphone selection or Bluetooth headset routing.** Uses the default input.
- **Cancel is impossible once processing has started**: the v1 contract has no cancel for jobs.
- **Interruption recovery** loses at most the last ~2 seconds of audio before a sudden power loss (fsync interval); a clean process kill loses nothing written to the file.
