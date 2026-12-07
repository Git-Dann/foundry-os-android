# Operating environments, dual boot and the Pixel 8 Pro

Status of each environment and what it takes to reach the next. Items marked **verify on device** are believed correct but were not checked, because the Pixel was not reachable from this session (audit blocker B1).

## Environment A: native app (built)
Unprivileged app, Android 10+. This repo.

## Environment B: Foundry launcher (designed)
- Add an activity with `CATEGORY_HOME` and `CATEGORY_DEFAULT`, shipped **disabled** (`activity-alias`, `enabled=false`). A setting enables it with `PackageManager.setComponentEnabledSetting`; Android then offers it as a home app. Disabling it returns the user to their previous launcher; the system home settings page can always switch back.
- Needs: app list (requires `<queries>` for launcher intents, or `QUERY_ALL_PACKAGES` with justification), widgets host, search.
- Not built yet, so no launcher toggle is shown in the app.

## Environment C: dedicated device (researched)
- **Lock task mode** pins the app; only a Device Owner can whitelist it without user confirmation.
- **Device Owner** can only be set on a freshly reset device (QR or `adb shell dpm set-device-owner` with no accounts present). That means wiping. **Will not be done on the personal Pixel without explicit approval.**
- Recovery: Device Owner can be removed by the DPC itself or by factory reset. Plan a "release device" action in the DPC before provisioning anything.
- Good fit for a second, inexpensive Android handset as a "Foundry Pocket" prototype.

## Environment D: Foundry system distribution (research)

| Option | Pros | Cons | Verdict |
|---|---|---|---|
| AOSP for Pixel | Full control; Pixels are AOSP reference-adjacent | Pixel 8 Pro needs Google vendor blobs and kernel; Google moved Pixel device trees out of public AOSP in 2025, so building a working Pixel AOSP image now depends on GrapheneOS/LineageOS-style maintained trees **(verify current state)** | Not alone |
| GrapheneOS as a base | Pixel 8 Pro supported; strong security model; supports relocking the bootloader with a custom AVB key | License and attribution obligations; tracking upstream monthly | **Best base for a Pixel-based Foundry build**, subject to licence review |
| LineageOS | Broad device support | Usually ships with bootloader unlocked; weaker verified boot story | Use for non-Pixel prototypes |
| GSI (Generic System Image) | Runs on many Treble devices | Generic; no device-specific tuning | Good for testing a Foundry system app layer |
| Linux mobile (postmarketOS etc.) | No Android baggage | Poor Pixel 8 Pro hardware support (modem, camera, GPU) | Right for custom hardware later, not the Pixel |

Pixel facts relevant to this:
- Pixels support **user-settable AVB keys**: you can flash a self-signed OS and relock the bootloader, keeping verified boot. This is how a signed Foundry image could run with a locked bootloader.
- **Unlocking the bootloader wipes all user data.** Carrier-locked units may not allow unlocking at all (verify on device: `fastboot flashing get_unlock_ability`).

## Dual boot and side-by-side options

| Approach | What it really is | Keeps current OS | Data loss | Needs unlock |
|---|---|---|---|---|
| Switch launcher | Different home screen, same OS | Yes | No | No |
| Separate Android user | Second user profile, same OS | Yes | No | No |
| DSU (Dynamic System Updates) | Temporarily boots a GSI from a file on `/data`; reboot returns to the normal OS | Yes | No (the GSI gets its own userdata) | **No for Google-signed GSIs; yes for a custom Foundry GSI** (verify on device) |
| A/B slots | Two copies of the **same** OS for seamless updates | — | — | **Not dual boot.** Flashing one slot with a different OS breaks updates and is unsupported. |
| True dual boot | Two independent OSes chosen at boot | — | — | Not supported by Pixel's bootloader. Not recommended. |
| Emulator / Cuttlefish | Virtual Android on a Linux or Mac host | Yes | No | No |

**Recommended development path, in order:**
1. Environment A and B on the Pixel as-is. No risk.
2. Foundry system app layer tested on **Cuttlefish** and an emulator GSI on a Linux machine with KVM.
3. DSU on the Pixel with a Google-signed GSI to learn the flow (no unlock needed, **verify on device**).
4. A second Pixel (8-series or newer) for unlocked work: custom GSI via DSU, then a GrapheneOS-derived Foundry build with a custom AVB key and relocked bootloader.
5. Only then consider the primary Pixel, with a verified backup and recovery plan.

## Recovery plan required before any destructive step
1. Full backup verified by restoring to another device.
2. Factory image for the exact build downloaded and checksum-verified; Android Flash Tool tested.
3. Confirm `get_unlock_ability` and OEM unlocking state.
4. Written list of what is lost (eSIM profiles, banking app device binding, Titan M2-bound keys).
5. Explicit written approval from the product owner for that specific step.

**Not done and not to be done without authorisation:** bootloader unlock, wipe, flashing, disabling verified boot, Device Owner provisioning.

## Environment E: dedicated hardware
See `docs/status/roadmap.md` Workstream 7. Shared foundations already in place: capability profile, token file (can emit C headers for embedded displays), ingest contract (a companion can upload segments directly or via the phone).
