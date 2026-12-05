#!/bin/bash
# Boots a simulator, installs the simulator build and captures UI states driven by
# launch arguments (the simulator has no camera; SimulatedCamera supplies frames).
# usage: tools/screenshots.sh <derivedDataPath> <outputDir>
set -u
DD=${1:-build/sim}
OUT=${2:-build/shots}
BUNDLE=io.github.louis1618.nosoundcamera
mkdir -p "$OUT"

APP=$(find "$DD/Build/Products" -maxdepth 2 -name "SilentCamera.app" -path "*iphonesimulator*" | head -1)
if [ -z "$APP" ]; then echo "No simulator app found"; exit 0; fi

UDID=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
data = json.load(sys.stdin)["devices"]
best = None
for runtime, devices in data.items():
    if "iOS" not in runtime:
        continue
    for d in devices:
        name = d["name"]
        if not name.startswith("iPhone"):
            continue
        # Single-display phones first: simctl needs --display for multi-display devices.
        single = not any(k in name for k in ("Duo", "Fold", "Flip"))
        score = (single, runtime, "Pro" in name and "Max" not in name, name)
        if best is None or score > best[0]:
            best = (score, d["udid"], name)
print(best[1] if best else "")
')
if [ -z "$UDID" ]; then echo "No iPhone simulator available"; exit 0; fi
echo "Using simulator $UDID"

xcrun simctl boot "$UDID" 2>/dev/null || true
echo "$(date +%T) waiting for boot"
xcrun simctl bootstatus "$UDID" -b
echo "$(date +%T) booted"
xcrun simctl install "$UDID" "$APP"
for service in camera microphone photos photos-add location; do
  xcrun simctl privacy "$UDID" grant "$service" "$BUNDLE" 2>/dev/null || true
done
xcrun simctl status_bar "$UDID" override --time "9:41" --batteryState charged --batteryLevel 100 \
  --cellularBars 4 --wifiBars 3 2>/dev/null || true

shot() {
  local name=$1; shift
  xcrun simctl terminate "$UDID" "$BUNDLE" 2>/dev/null || true
  xcrun simctl launch "$UDID" "$BUNDLE" "$@" >/dev/null
  sleep "${WAIT:-6}"
  if xcrun simctl io "$UDID" screenshot --type=png "$OUT/$name.png" 2>"$OUT/.err"; then
    # A nearly empty PNG means the app had not drawn yet (slow simulator launch): retake.
    if [ "$(stat -f%z "$OUT/$name.png" 2>/dev/null || echo 999999)" -lt 200000 ]; then
      sleep 5; xcrun simctl io "$UDID" screenshot --type=png "$OUT/$name.png" 2>/dev/null
    fi
    echo "captured $name"
  elif D=$(grep -o -- '--display=[0-9]*  *LCD (primary)' "$OUT/.err" | head -1 | cut -d' ' -f1) && [ -n "$D" ] &&
       xcrun simctl io "$UDID" screenshot --type=png "$D" "$OUT/$name.png" 2>"$OUT/.err"; then
    echo "captured $name ($D)"
  else
    echo "screenshot $name failed: $(tail -3 "$OUT/.err")"
  fi
}

WAIT=10 shot 01-photo -mode photo
shot 02-video -mode video
shot 03-portrait -mode portrait
shot 04-pano -mode pano
shot 05-controls -mode photo -ui controls
shot 06-styles -mode photo -ui styles
shot 07-pro -mode photo -ui pro
shot 08-exposure -mode photo -ui exposure
shot 09-focus -mode photo -ui focus
shot 10-recording -mode video -recording
shot 11-cinematic -mode cinematic
shot 12-slomo -mode slomo
shot 13-timelapse -mode timelapse
shot 14-settings -mode photo -ui settings
xcrun simctl spawn "$UDID" log show --last 8m --predicate 'process == "SilentCamera"' --style compact 2>/dev/null \
  | grep -iE "runtime error|fault|crash" | grep -v 'compose failure' | head -40 || true
rm -f "$OUT/.err"
ls -la "$OUT"
