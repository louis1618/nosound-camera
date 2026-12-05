#!/usr/bin/env bash
# Installs the debug APK on a running emulator and captures each mode and panel.
# Usage: screenshots.sh <apk> <output-dir>
set -u
APK="$1"; OUT="$2"; PKG=io.github.louis1618.nosoundcamera
mkdir -p "$OUT"
adb install -r -g "$APK" || { echo "install failed"; exit 1; }
adb shell pm grant $PKG android.permission.CAMERA || true
adb shell pm grant $PKG android.permission.RECORD_AUDIO || true
adb logcat -c || true

shot() { # name mode ui
  local name="$1" mode="$2" ui="${3:-}"
  adb shell am force-stop $PKG
  if [ -n "$ui" ]; then
    adb shell am start -W -n $PKG/.MainActivity --es mode "$mode" --es ui "$ui" >/dev/null
  else
    adb shell am start -W -n $PKG/.MainActivity --es mode "$mode" >/dev/null
  fi
  sleep 7
  adb exec-out screencap -p > "$OUT/$name.png" && echo "captured $name ($(stat -c%s "$OUT/$name.png") bytes)"
}

shot 01-photo photo
shot 02-video video
shot 03-portrait portrait
shot 04-pano pano
shot 05-slomo slomo
shot 06-timelapse timelapse
shot 07-controls photo controls
shot 08-styles photo styles
shot 09-pro photo pro
shot 10-exposure photo exposure
shot 11-settings photo settings

# Take one photo (tap the shutter at the bottom centre) and check that a file was written.
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es mode photo >/dev/null
sleep 6
read -r W H < <(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p' | tail -1)
adb shell input tap $((W / 2)) $((H * 88 / 100))
sleep 6
adb exec-out screencap -p > "$OUT/12-after-capture.png"
adb shell content query --uri content://media/external/images/media --projection _display_name:relative_path 2>/dev/null | tail -3 > "$OUT/media.txt" || true
cat "$OUT/media.txt"

adb logcat -d -b crash > "$OUT/crash.txt" || true
adb logcat -d -s AndroidRuntime:E CameraX:W SilentCamera:V > "$OUT/logcat.txt" || true
echo "== crashes =="; head -60 "$OUT/crash.txt"
exit 0
