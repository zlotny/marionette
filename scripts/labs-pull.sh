#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
PKG=${PKG:-dev.marionette}
OUT=build/labs/$(date +%Y%m%d-%H%M%S)
mkdir -p "$OUT"
adb pull "/sdcard/Android/data/$PKG/files/labs/." "$OUT/" >/dev/null
adb pull "/sdcard/Android/data/$PKG/files/wake-hits/." "$OUT/wake-hits/" >/dev/null 2>&1 || true
if [ -d "$OUT/audio" ]; then
  for f in "$OUT"/audio/*.pcm; do
    [ -e "$f" ] || continue
    ffmpeg -loglevel error -y -f s16le -ar 16000 -ac 1 -i "$f" "${f%.pcm}.wav" && rm "$f"
  done
fi
[ -f "$OUT/markers.jsonl" ] && cat "$OUT/markers.jsonl"
du -sh "$OUT"
echo "$OUT"
