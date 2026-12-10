#!/bin/bash
# Records a long test session for Claude to read afterwards (2–3 hours is fine).
#   ./tools/qa/test_session.sh start     → begins: full logcat + screen video in 3-min pieces (low quality)
#   ./tools/qa/test_session.sh stop      → ends, pulls the app's own test trace + logs + videos into .claude-work/session_<time>/
# While testing: in Bhavishya's chat, type "#" + a note (e.g. "#yahan galat contact khula") → saved in the report, not sent.
set -u
cd "$(dirname "$0")/../.." || exit 1
PKG=site.bhavishya.agent
STATE=.claude-work/.session
mkdir -p .claude-work

case "${1:-}" in
start)
  [ -f "$STATE/started" ] && { echo "Already recording (run: $0 stop)"; exit 1; }
  adb get-state >/dev/null 2>&1 || { echo "Phone not connected (adb devices)"; exit 1; }
  OUT=".claude-work/session_$(date +%Y%m%d_%H%M)"
  mkdir -p "$STATE" "$OUT"
  echo "$OUT" > "$STATE/out"
  date > "$STATE/started"
  adb shell 'rm -rf /sdcard/bhv_rec; mkdir -p /sdcard/bhv_rec'
  adb logcat -c
  # 1) every log line, with time and thread
  nohup adb logcat -v threadtime > "$OUT/logcat.txt" 2>&1 &
  echo $! > "$STATE/logcat.pid"
  # 2) the screen, 3 minutes per piece (Android's limit), small and light
  nohup bash -c 'i=0; while [ -f "'"$STATE"'/started" ]; do i=$((i+1)); adb shell screenrecord --bit-rate 1500000 --size 720x1600 --time-limit 180 /sdcard/bhv_rec/part_$(printf %03d $i).mp4 >/dev/null 2>&1; done' > /dev/null 2>&1 &
  echo $! > "$STATE/rec.pid"
  echo "Recording → $OUT"
  echo "Test normally. Notes: type '#your note' in Bhavishya's chat. Finish with: $0 stop"
  ;;
stop)
  [ -f "$STATE/started" ] || { echo "Not recording"; exit 1; }
  OUT=$(cat "$STATE/out")
  rm -f "$STATE/started"
  adb shell 'pkill -INT screenrecord' >/dev/null 2>&1; sleep 3
  kill "$(cat "$STATE/rec.pid")" 2>/dev/null; kill "$(cat "$STATE/logcat.pid")" 2>/dev/null
  echo "Pulling the app's test trace and logs…"
  adb exec-out run-as $PKG sh -c 'tar -cf - files/session_trace cache/app_logs files/app_logs files/wake_samples 2>/dev/null' > "$OUT/app_files.tar"
  (cd "$OUT" && tar -xf app_files.tar 2>/dev/null && rm -f app_files.tar)
  echo "Pulling screen videos…"
  mkdir -p "$OUT/video" && adb pull /sdcard/bhv_rec/. "$OUT/video/" >/dev/null 2>&1
  adb shell dumpsys package $PKG | grep -E "versionName|lastUpdateTime" > "$OUT/app_version.txt"
  adb shell getprop ro.product.model > "$OUT/phone.txt"
  rm -rf "$STATE"
  echo "Done → $OUT"
  du -sh "$OUT"/* 2>/dev/null
  echo "Tell Claude: 'session ho gaya' — it reads this folder."
  ;;
*)
  echo "usage: $0 start | stop"; exit 1 ;;
esac
