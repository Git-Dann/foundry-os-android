# Get Foundry OS running on your Pixel

Takes about 15 minutes. Nothing here unlocks the bootloader, wipes the phone or changes system settings. It's a normal app install, and you can uninstall it at any time.

You need: the Pixel, a USB-C cable, and a Mac on the same Wi-Fi as the phone.

## 1. Install the tools on the Mac (once)
```sh
brew install node android-platform-tools
```

## 2. Get the code
```sh
git clone https://github.com/Git-Dann/foundry-os-android.git
cd foundry-os-android
git checkout claude/foundry-os-architecture-7mqmux
```

## 3. Get the app (APK)
Either:
- **Download it:** open the PR on GitHub, go to Checks → CI → the latest run → Artifacts, download `foundry-os-debug-apk` and unzip it. Or
- **Build it:** install Android Studio (it brings the SDK and Java), then run `./gradlew :app:assembleDebug`. The APK ends up in `app/build/outputs/apk/debug/`.

## 4. Turn on USB debugging on the Pixel
1. Settings → About phone → tap **Build number** seven times.
2. Settings → System → Developer options → turn on **USB debugging**.
3. Plug the phone into the Mac and tap **Allow** on the phone.
4. Check: `adb devices` should list the phone as `device`.

## 5. Run the read-only diagnostics (optional, recommended)
```sh
./scripts/device-diagnostics.sh
```
This only reads. It writes a report to `docs/status/devices/`. Send it to me and I'll update the device matrix.

## 6. Install the app
```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
(Use the path of the APK you downloaded if you didn't build it.) It installs as **Foundry** (package `uk.co.gitwork.foundry.os.dev`) and doesn't touch other apps.

## 7. Start the test server on the Mac
```sh
node tools/dev-ingest-server/server.mjs
```
It prints a **device token** and an **agent host token**. Leave it running. Find your Mac's Wi-Fi address:
```sh
ipconfig getifaddr en0      # e.g. 192.168.1.20
```
If macOS asks whether to allow incoming connections for node, click Allow.

## 8. Connect the phone
In the app: **Settings (05)**
- Endpoint: `http://<Mac address>:8787`, e.g. `http://192.168.1.20:8787`
- Access token: the **device token** from step 7
- Tap **Save**

## 9. Test recording and sync
1. **Capture (02)** → allow microphone and notifications → record 20 seconds → stop.
2. Open the recording → **Queue for sync**. You can switch Wi-Fi off first to check it waits, then switch it back on.
3. Settings → **Sync now**.
4. **Inbox (03)** shows the receipt from the test server. It's honest: transcription isn't built yet, so the receipt says the audio was received and verified, not transcribed.

Recovery test: start a recording, then swipe the app away or restart the phone. Reopen it and the recording should be there, marked as recovered.

## 10. Test remote agents
On the Mac, in a second terminal:
```sh
mkdir -p ~/.foundry
cp tools/agent-host/agent-host.example.json ~/.foundry/agent-host.json
```
Edit `~/.foundry/agent-host.json`:
- set `relay` to the same address as step 8
- set each `cwd` to a real folder, such as your Foundry repo
- remove any action you don't want

Then start the host:
```sh
FOUNDRY_AGENT_HOST_TOKEN=<agent host token> node tools/agent-host/host.mjs --config ~/.foundry/agent-host.json
```
On the phone: **Agents (04)** → Refresh → pick the Mac → pick `git-status` → **Send**. Check that the command shown is exactly what you expect, then tap **Approve**. The output appears on the card. Try **Deny** once to see that nothing runs.

## If something doesn't work
| Problem | Fix |
|---|---|
| `adb devices` shows `unauthorized` | Unplug, plug back in, tap Allow on the phone |
| Sync says relay or endpoint unreachable | Phone and Mac must be on the same Wi-Fi. Check the address. Allow node in the macOS firewall |
| 401 in the app | The token doesn't match. Restart the server with fixed tokens: `DEV_INGEST_TOKEN=abc DEV_AGENT_HOST_TOKEN=def node tools/dev-ingest-server/server.mjs` |
| No host in Agents | The host terminal shows relay errors. Check `relay` in the config and the host token |
| Recording stops when the screen is off | Tell me the phone's battery setting for the app. It should keep running as a foreground service |

## Remove it
```sh
adb uninstall uk.co.gitwork.foundry.os.dev
```
Then turn USB debugging off in Developer options.

## Limits today
- Test server only. It's for your local network, not the internet.
- No Foundry sign-in yet. Tokens are typed in by hand.
- No transcription yet.
- You only see agent approvals with the Agents screen open.
