#!/usr/bin/env bash
# Installs the debug APK on a running emulator and captures each mode and panel.
# Usage: screenshots.sh <apk> <output-dir>
set -u
APK="$1"; OUT="$2"; PKG=io.github.louis1618.nosoundcamera
mkdir -p "$OUT"
# The emulator is slow under software rendering; keep system "isn't responding" dialogs
# (usually the launcher's) from covering and dimming the screenshots.
adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put secure anr_show_background 0 || true
adb shell input keyevent KEYCODE_HOME || true
sleep 15
dismiss_dialogs() {
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
  if adb shell dumpsys window windows 2>/dev/null | grep -qiE "Application Not Responding|isn't responding"; then
    echo "dismissing ANR dialog"; adb shell input keyevent KEYCODE_ESCAPE || true
  fi
}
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
  sleep "${WAIT:-10}"
  dismiss_dialogs
  sleep 1
  adb exec-out screencap -p > "$OUT/$name.png" && echo "captured $name ($(stat -c%s "$OUT/$name.png") bytes)"
}

WAIT=18 shot 01-photo photo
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

# Take a photo and record a short video with the on-screen shutter (bottom centre), then
# check that MediaStore received both.
read -r W H < <(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p' | tail -1)
SX=$((W / 2)); SY=$((H * 91 / 100))
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es mode photo >/dev/null
sleep 12; dismiss_dialogs
adb shell input tap $SX $SY
sleep 8
adb exec-out screencap -p > "$OUT/12-after-photo.png"
# Same again with the silent frame engine (what KR/JP devices use).
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es mode photo --es engine frame >/dev/null
sleep 12; dismiss_dialogs
adb shell input tap $SX $SY
sleep 10
adb exec-out screencap -p > "$OUT/12b-after-frame-photo.png"
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es mode video --es engine auto >/dev/null
sleep 12; dismiss_dialogs
adb shell input tap $SX $SY
sleep 5
adb exec-out screencap -p > "$OUT/13-recording.png"
adb shell input tap $SX $SY
sleep 6
adb exec-out screencap -p > "$OUT/14-after-video.png"
{
  echo "== images"; adb shell content query --uri content://media/external/images/media --projection _display_name:relative_path:width:height 2>&1 | tail -4
  echo "== videos"; adb shell content query --uri content://media/external/video/media --projection _display_name:relative_path:duration 2>&1 | tail -3
  echo "== files"; adb shell ls -l /sdcard/DCIM/Camera 2>&1
} > "$OUT/media.txt"
cat "$OUT/media.txt"
# The in-app Photos: the camera thumbnail opens the viewer, then the library and collections.
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es mode photo >/dev/null
sleep 12; dismiss_dialogs
adb shell input tap $((W * 12 / 100)) $SY
sleep 8
adb exec-out screencap -p > "$OUT/15-viewer.png" && echo "captured 15-viewer"
gshot() { # name extra-args...
  local name="$1"; shift
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.gallery.GalleryActivity "$@" >/dev/null
  sleep 9; dismiss_dialogs
  adb exec-out screencap -p > "$OUT/$name.png" && echo "captured $name"
}
gshot 16-library
gshot 17-collections --ei tab 1
FIRST=$(adb shell content query --uri content://media/external/images/media --projection _id 2>/dev/null | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | tail -1)
if [ -n "$FIRST" ]; then
  gshot 18-viewer-info -d "content://media/external/images/media/$FIRST" --es ui info
fi
# Pinch-free check of the grid: tap the first tile of the library.
gshot 19-library-again
adb shell input tap $((W / 6)) $((H * 22 / 100))
sleep 5
adb exec-out screencap -p > "$OUT/20-viewer-from-grid.png" && echo "captured 20-viewer-from-grid"

# The editor: photo (Adjust, Filters), video (Trim, Canvas), then sample edits exported end to end.
VID=$(adb shell content query --uri content://media/external/video/media --projection _id 2>/dev/null | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | tail -1)
if [ -n "$FIRST" ]; then
  gshot 21-edit-photo -d "content://media/external/images/media/$FIRST" --es ui edit
  gshot 22-edit-photo-filters -d "content://media/external/images/media/$FIRST" --es ui edit --es tool FILTERS
fi
if [ -n "$VID" ]; then
  gshot 23-edit-video -d "content://media/external/video/media/$VID" --es ui edit
  gshot 24-edit-video-canvas -d "content://media/external/video/media/$VID" --es ui edit --es tool CANVAS
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.gallery.GalleryActivity -d "content://media/external/video/media/$VID" --es ui edit --ez demo true >/dev/null
  sleep 8
  adb exec-out screencap -p > "$OUT/25-exporting.png" && echo "captured 25-exporting"
  for i in $(seq 1 30); do
    adb shell content query --uri content://media/external/video/media --projection _display_name 2>/dev/null | grep -q "VID_E" && break
    sleep 3
  done
fi
# The glass action button (GlassAction logs each phase): count its successes so far.
successes() { adb logcat -d -s GlassAction:I 2>/dev/null | grep -c "phase success" || true; }
# Waits for the button to reach a phase ($1) once more than $2 times, then captures $3.
await_phase() {
  for i in $(seq 1 90); do
    [ "$(adb logcat -d -s GlassAction:I 2>/dev/null | grep -c "phase $1" || true)" -gt "$2" ] && break
    sleep 1
  done
  sleep "${4:-0.6}"
  adb exec-out screencap -p > "$OUT/$3.png" && echo "captured $3"
}
if [ -n "$FIRST" ]; then
  adb shell am force-stop $PKG
  IDLE=$(adb logcat -d -s GlassAction:I 2>/dev/null | grep -c "phase idle" || true)
  PENDING=$(adb logcat -d -s GlassAction:I 2>/dev/null | grep -c "phase pending" || true)
  DONE=$(successes)
  adb shell am start -W -n $PKG/.gallery.GalleryActivity -d "content://media/external/images/media/$FIRST" --es ui edit --ez demo true >/dev/null
  # Before the press the droplet is apart (the hook presses Save 4 s after the editor shows).
  await_phase idle "$IDLE" 25b-edit-save-idle 1.5
  await_phase pending "$PENDING" 25c-edit-saving 1.2
  await_phase success "$DONE" 25d-edit-saved 0.9
  sleep 5
fi
{
  echo "== images"; adb shell content query --uri content://media/external/images/media --projection _display_name:relative_path:width:height 2>/dev/null
  echo "== videos"; adb shell content query --uri content://media/external/video/media --projection _display_name:relative_path:width:height:duration 2>/dev/null
} > "$OUT/media-after-edit.txt" || true
gshot 26-library-after-edit

# Live Text on a rendered sign (checks the on-device text model), then the scanner.
WAIT=20 shot 32-live-text photo livetext-demo
# Document scanner: live mode, then a synthetic page through corner editing, review and saving
# (PDF to Documents/Silent Camera, pages to Pictures/Scans).
WAIT=12 shot 27-scan scan
WAIT=30 shot 28-scan-adjust scan scan-adjust
# The hook opens the review once both sample pages are processed (slow on an emulator CPU).
WAIT=75 shot 29-scan-review scan scan-review
adb shell am force-stop $PKG
PENDING_SCAN=$(adb logcat -d -s GlassAction:I 2>/dev/null | grep -c "phase pending" || true)
DONE_SCAN=$(successes)
adb shell am start -W -n $PKG/.MainActivity --es mode scan --es ui scan-save >/dev/null
# The hook logs a marker once both pages are processed and the save sheet is up.
for i in $(seq 1 60); do
  adb logcat -d -s Scanner:I 2>/dev/null | grep -q "save sheet shown" && break
  sleep 2
done
sleep 2
adb exec-out screencap -p > "$OUT/30-scan-save.png" && echo "captured 30-scan-save"
# Then the hook saves the pages to Photos and presses Save as PDF: pending, then success.
await_phase pending "$PENDING_SCAN" 30b-scan-pdf-pending 1.2
await_phase success "$DONE_SCAN" 31-scan-saved 0.9
for i in $(seq 1 30); do
  adb shell ls "/sdcard/Documents/Silent\ Camera" 2>/dev/null | grep -q pdf && break
  sleep 3
done
mkdir -p "$OUT/scans"
adb pull "/sdcard/Documents/Silent Camera/." "$OUT/scans" >/dev/null 2>&1 || adb pull "/sdcard/Download/Silent Camera/." "$OUT/scans" >/dev/null 2>&1 || true
adb pull /sdcard/Pictures/Scans/. "$OUT/scans" >/dev/null 2>&1 || true
adb shell content query --uri content://media/external/file --projection _display_name:relative_path:mime_type --where "mime_type='application/pdf'" > "$OUT/scans/pdf-query.txt" 2>&1 || true
ls -l "$OUT/scans" || true

mkdir -p "$OUT/dcim"; adb pull /sdcard/DCIM/Camera/. "$OUT/dcim" >/dev/null 2>&1 || true

adb logcat -d -b crash > "$OUT/crash.txt" || true
adb logcat -d -v brief 2>/dev/null | grep -E "^[EW]/" | grep -E "nosoundcamera|CameraController|CameraViewModel|CameraX|Camera2CameraImpl|AndroidRuntime|Recorder|VideoCapture|ImageCapture|Gallery|Coil|ExoPlayer|MediaCodec|Editor|Transformer|VideoFrameProcessor|ExportException|Scanner|MlKit|TextRecognizer|ViewfinderReader" | tail -150 > "$OUT/logcat.txt" || true
echo "== crashes =="; head -60 "$OUT/crash.txt"
exit 0
