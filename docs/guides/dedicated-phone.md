# Dedicated Foundry phone

Two levels. Start with the first; the second needs a factory-reset phone.

## 1. Foundry as the home screen and assistant (no reset)
**Home screen:** Settings → Foundry as your phone → Make Foundry the home screen, and say yes to Android. You get your day, tasks, recordings and pinned apps, with every app behind Search or Apps. Hold an app's icon to pin it (five at most). To undo, tap "Change home app" and pick another.

**Assistant:** Settings → Choose assistant → Digital assistant app → Foundry. Then hold the power button and talk. If the power menu opens instead, change it in Android's Settings → System → Gestures → Press and hold power button. Listening needs the [on-phone speech](on-phone-speech.md) download.

These work with no signal: "record a meeting", "stop recording", "bookmark that", "open Signal", "set a timer for ten minutes", "wake me at 7:30". Anything else goes to Foundry as text. A change to Foundry always waits for you to tap Approve; saying "yes" isn't enough.

## 2. Kiosk lock (device owner)
Locks the phone to Foundry and the apps pinned to Home, with Android's lock-task mode. Android only lets an app become device owner on a phone with **no accounts added**, so do this straight after a reset (or a fresh GrapheneOS install) and before signing in to anything.

1. Finish setup without adding any account. Enable Developer options and USB debugging.
2. Install the APK: `adb install app-release.apk`
3. Make Foundry the device owner:
   ```sh
   # release build
   adb shell dpm set-device-owner uk.co.gitwork.foundry.os/.FoundryDeviceAdmin
   # debug build (package ends in .dev, class keeps the code namespace)
   adb shell dpm set-device-owner uk.co.gitwork.foundry.os.dev/uk.co.gitwork.foundry.os.FoundryDeviceAdmin
   ```
4. In Foundry: Settings → Foundry as your phone → Lock to Foundry.

**To undo:** Unlock in the same place. To remove device owner entirely, use a factory reset (Settings → System → Reset). That is the recovery plan: it erases the phone, so keep recordings synced first.

Foundry never unlocks the bootloader, flashes anything or changes Verified Boot. Installing GrapheneOS is a separate, manual step; follow grapheneos.org/install and keep the bootloader locked afterwards.
