# Dedicated Foundry phone

Two levels. Start with the first; the second needs a factory-reset phone.

## 1. Foundry as the home screen (no reset)
Settings → Dedicated phone → turn on "Foundry as the home screen". Press Home and choose Foundry, "Always". To undo, turn it off, or pick another launcher in Android's Settings → Apps → Default apps.

## 2. Kiosk lock (device owner)
Locks the phone to Foundry with Android's lock-task mode. Android only lets an app become device owner on a phone with **no accounts added**, so do this straight after a reset (or a fresh GrapheneOS install) and before signing in to anything.

1. Finish setup without adding any account. Enable Developer options and USB debugging.
2. Install the APK: `adb install app-release.apk`
3. Make Foundry the device owner:
   ```sh
   # release build
   adb shell dpm set-device-owner uk.co.gitwork.foundry.os/.FoundryDeviceAdmin
   # debug build (package ends in .dev, class keeps the code namespace)
   adb shell dpm set-device-owner uk.co.gitwork.foundry.os.dev/uk.co.gitwork.foundry.os.FoundryDeviceAdmin
   ```
4. In Foundry: Settings → Dedicated phone → Lock to Foundry.

**To undo:** Unlock in the same place. To remove device owner entirely, use a factory reset (Settings → System → Reset). That is the recovery plan: it erases the phone, so keep recordings synced first.

Foundry never unlocks the bootloader, flashes anything or changes Verified Boot. Installing GrapheneOS is a separate, manual step; follow grapheneos.org/install and keep the bootloader locked afterwards.
