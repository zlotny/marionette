#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh

usage() {
  echo "usage: [EMU=1|2] scripts/emu-app.sh [--no-build] [--no-install] [--access] [--mock] [--minutes N]" >&2
  exit 2
}

export EMU=${EMU:-1}
build=1 install=1 access="" mock="" minutes=20
while [ $# -gt 0 ]; do
  case "$1" in
    --no-build) build="" ;;
    --no-install) build="" install="" ;;
    --access) access=1 ;;
    --mock) mock=1 ;;
    --minutes) minutes=${2:?}; shift ;;
    *) usage ;;
  esac
  shift
done

export ANDROID_SERIAL=$(scripts/emu.sh serial)
PKG=dev.marionette.debug
APK=app/build/outputs/apk/debug/app-debug.apk
mkdir -p build

scripts/emu.sh start "$minutes" &
boot=$!
if [ -n "$build" ]; then ./gradlew :app:assembleDebug -q; fi
wait "$boot"

adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell svc power stayon true
if [ -n "$install" ]; then adb install -r -g "$APK" | tail -1; fi
adb shell pm grant $PKG android.permission.ACCESS_LOCAL_NETWORK
adb shell cmd role add-role-holder android.app.role.ASSISTANT $PKG 0
adb shell settings put secure show_ime_with_hard_keyboard 1
if [ -n "$access" ]; then
  adb shell cmd notification allow_listener $PKG/dev.marionette.notifications.MarionetteNotificationListener
  adb shell cmd notification allow_dnd $PKG
  adb shell settings put secure enabled_accessibility_services $PKG/dev.marionette.screen.MarionetteAccessibilityService
  adb shell appops set $PKG WRITE_SETTINGS allow
fi
adb shell am start -W -n $PKG/dev.marionette.ui.MainActivity >/dev/null

if [ -n "$mock" ]; then
  port=$((8780 + EMU))
  pidfile=build/mock-$EMU.pid
  if [ -f "$pidfile" ] && grep -qs ux_test.py "/proc/$(cat "$pidfile")/cmdline"; then kill "$(cat "$pidfile")"; sleep 0.5; fi
  nohup timeout 3600 python3 -I tools/ux_test.py --serve --configure --port "$port" > "build/mock-$EMU.log" 2>&1 &
  echo $! > "$pidfile"
  for _ in $(seq 50); do grep -q "mock on" "build/mock-$EMU.log" && break; sleep 0.1; done
  cat "build/mock-$EMU.log"
fi
echo "ready: ANDROID_SERIAL=$ANDROID_SERIAL"
