#!/usr/bin/env bash
# Non-destructive Pixel / Android diagnostics for Foundry OS (spec §02, §06).
#
# READ-ONLY. It runs `getprop`, `dumpsys`, `pm`, `settings get` and `df` queries
# over ADB. No fastboot. It never reboots, unlocks, flashes, wipes or changes settings.
#
#   ./scripts/device-diagnostics.sh            # writes docs/status/devices/<model>-<date>.md
#   ./scripts/device-diagnostics.sh -s SERIAL  # choose a device
#
# Review the output before committing: it includes the build fingerprint, not the serial.
set -euo pipefail

ADB=(adb)
if [[ "${1:-}" == "-s" && -n "${2:-}" ]]; then ADB=(adb -s "$2"); fi
command -v adb >/dev/null || { echo "adb not found. Install Android platform-tools."; exit 1; }
state=$("${ADB[@]}" get-state 2>/dev/null || true)
[[ "$state" == "device" ]] || { echo "No authorised device (state: ${state:-none}). Enable USB debugging and accept the prompt."; exit 1; }

p() { "${ADB[@]}" shell getprop "$1" 2>/dev/null | tr -d '\r'; }
sh() { "${ADB[@]}" shell "$@" 2>/dev/null | tr -d '\r'; }

model=$(p ro.product.model | tr ' ' '-')
out="docs/status/devices/${model:-device}-$(date +%Y-%m-%d).md"
mkdir -p "$(dirname "$out")"

{
echo "# Device report: $(p ro.product.manufacturer) $(p ro.product.model)"
echo
echo "Generated $(date -u +%Y-%m-%dT%H:%MZ) by scripts/device-diagnostics.sh (read-only)."
echo
echo "## Identity and OS"
echo "| Property | Value |"; echo "|---|---|"
for k in ro.product.device ro.product.name ro.hardware ro.soc.manufacturer ro.soc.model \
         ro.build.version.release ro.build.version.sdk ro.build.version.security_patch \
         ro.build.fingerprint ro.build.type ro.product.cpu.abilist; do
  echo "| \`$k\` | $(p $k) |"
done
echo
echo "## Boot and verified boot"
echo "| Property | Value | Meaning |"; echo "|---|---|---|"
echo "| \`ro.boot.verifiedbootstate\` | $(p ro.boot.verifiedbootstate) | green = locked, stock-signed |"
echo "| \`ro.boot.flash.locked\` | $(p ro.boot.flash.locked) | 1 = bootloader locked |"
echo "| \`ro.boot.vbmeta.device_state\` | $(p ro.boot.vbmeta.device_state) | |"
echo "| \`sys.oem_unlock_allowed\` | $(p sys.oem_unlock_allowed) | 1 = OEM unlocking toggle on (does not unlock) |"
echo "| \`ro.boot.slot_suffix\` | $(p ro.boot.slot_suffix) | Active A/B slot (A/B is for updates, not dual boot) |"
echo "| \`ro.boot.dynamic_partitions\` | $(p ro.boot.dynamic_partitions) | |"
echo "| \`ro.treble.enabled\` | $(p ro.treble.enabled) | Required for GSI |"
echo "| \`ro.vndk.version\` | $(p ro.vndk.version) | |"
echo "| DSU feature (\`settings_dynamic_system\`) | $(sh settings get global settings_dynamic_system) | |"
echo
echo "## Memory, storage, display"
echo '```'
sh cat /proc/meminfo | head -3
sh df -h /data | tail -1
sh wm size; sh wm density
sh dumpsys display | grep -m3 -E "supportedModes|mActiveModeId|refreshRate" | cut -c1-200
echo '```'
echo
echo "## Hardware features relevant to Foundry capabilities"
echo '```'
sh pm list features | grep -E "microphone|audio.output|touchscreen|camera.any|location.gps|telephony$|bluetooth$|wifi$|hardware_keystore|strongbox|fingerprint|face|vulkan|nnapi" | sort
echo '```'
echo
echo "## Audio"
echo '```'
sh dumpsys media.audio_policy | grep -m12 -iE "Input devices|- Device|AUDIO_DEVICE_IN" | cut -c1-160
echo '```'
echo
echo "## Thermal and battery (snapshot)"
echo '```'
sh dumpsys thermalservice | grep -m6 -E "Thermal Status|mTemperature|Temperature\{" | cut -c1-200
sh dumpsys battery | grep -E "level|temperature|health|status"
echo '```'
echo
echo "## Foundry OS install"
echo '```'
sh pm list packages | grep -E "uk.co.gitwork.foundry" || echo "Foundry OS not installed"
echo '```'
} > "$out"

echo "Wrote $out"
