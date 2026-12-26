#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh

EMU=${EMU:-1}
case "$EMU" in
  1) AVD=marionette SUFFIX="" ;;
  2) AVD=marionette-2 SUFFIX=-2 ;;
  *) echo "EMU is 1 or 2" >&2; exit 2 ;;
esac
PORT=$((5552 + 2 * EMU))
SERIAL=emulator-$PORT
LEASE=build/emu-lease$SUFFIX
ENFORCER=build/emu-enforce$SUFFIX.pid
MIN_FREE_MB=5000
DEFAULT_MINUTES=15
MAX_MINUTES=60
GRACE_SECONDS=${EMU_GRACE_SECONDS:-300}

pid() { pgrep -f "qemu-system-[^ ]* -avd $AVD " | head -1; }
running() { [ -n "$(pid)" ]; }

clone() {
  if pgrep -f "qemu-system-[^ ]* -avd marionette " >/dev/null; then
    echo "stop emulator 1 once to create $AVD" >&2
    return 1
  fi
  local dir=$HOME/.android/avd
  mkdir -p "$dir/$AVD.avd"
  (cd "$dir/marionette.avd" && tar --exclude=snapshots --exclude='*.lock' --exclude=tmpAdbCmds -cf - .) | tar -xf - -C "$dir/$AVD.avd"
  sed -i "s#avd/marionette\.avd#avd/$AVD.avd#g; s#^AvdId=.*#AvdId=$AVD#; s#^avd.ini.displayname=.*#avd.ini.displayname=$AVD#" "$dir/$AVD.avd/config.ini"
  find "$dir/$AVD.avd" -maxdepth 1 -name 'hardware-qemu.ini' -delete
  for f in "$dir/$AVD.avd"/*.qcow2; do
    [ -e "$f" ] || continue
    local base=${f%.qcow2}
    [ -e "$base" ] && qemu-img rebase -u -F raw -b "$base" "$f"
  done
  sed "s#avd/marionette\.avd#avd/$AVD.avd#g" "$dir/marionette.ini" > "$dir/$AVD.ini"
}

lease() {
  mkdir -p build
  local minutes=${1:-$DEFAULT_MINUTES}
  [ "$minutes" -gt "$MAX_MINUTES" ] && minutes=$MAX_MINUTES
  echo $(( $(date +%s) + minutes * 60 )) > "$LEASE"
  echo "lease until $(date -d "@$(cat "$LEASE")" +%H:%M:%S), stops by itself $((GRACE_SECONDS / 60)) min later"
}

boot() {
  local seconds=$1
  shift
  DISPLAY=${DISPLAY:-:0} nohup emulator -avd "$AVD" -port "$PORT" -gpu "${EMU_GPU:-host}" -no-boot-anim -no-window -allow-host-audio "$@" > "build/emu$SUFFIX.log" 2>&1 &
  for n in $(seq "$seconds"); do
    sleep 1
    [ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return
    [ "$n" -lt 6 ] || running || return 1
  done
  return 1
}

stop() {
  adb -s "$SERIAL" emu kill >/dev/null 2>&1 || true
  for _ in $(seq 1 25); do running || break; sleep 1; done
  if running; then kill "$(pid)" || true; sleep 3; fi
  if running; then kill -9 "$(pid)" || true; sleep 1; fi
  /bin/rm -f "$LEASE"
  running && { echo "still running"; return 1; }
  echo stopped
}

case "${1:-}" in
  start)
    if ! running; then
      free=$(awk '/MemAvailable/ {print int($2 / 1024)}' /proc/meminfo)
      [ "$free" -ge "$MIN_FREE_MB" ] || { echo "only $free MB of memory free, not starting $AVD" >&2; exit 1; }
      [ -f "$HOME/.android/avd/$AVD.ini" ] || clone
      lease "${2:-}" >/dev/null
      boot 45 || { echo "boot from the snapshot failed, cold boot"; stop; lease "${2:-}" >/dev/null; boot 120 -no-snapshot-load; } || {
        tail -5 "build/emu$SUFFIX.log" >&2
        echo "$AVD did not boot" >&2
        exit 1
      }
      echo booted
    fi
    lease "${2:-}"
    if ! { [ -f "$ENFORCER" ] && kill -0 "$(cat "$ENFORCER")" 2>/dev/null; }; then
      EMU=$EMU nohup scripts/emu.sh enforce > "build/emu-enforce$SUFFIX.log" 2>&1 &
      echo $! > "$ENFORCER"
    fi
    ;;
  extend)
    running || { echo "not running"; exit 1; }
    lease "${2:-}"
    ;;
  stop)
    stop
    ;;
  enforce)
    while running; do
      if [ ! -f "$LEASE" ] || [ "$(date +%s)" -ge $(( $(cat "$LEASE") + GRACE_SECONDS )) ]; then
        echo "$(date +%T) lease over, stopping"
        stop
        /bin/rm -f "$ENFORCER"
        exit 0
      fi
      sleep 20
    done
    /bin/rm -f "$ENFORCER"
    ;;
  watch)
    warned=""
    while running; do
      if [ -f "$LEASE" ] && [ "$(date +%s)" -ge "$(cat "$LEASE")" ] && [ "$warned" != "$(cat "$LEASE")" ]; then
        warned=$(cat "$LEASE")
        echo "emulator lease expired: it stops by itself in $((GRACE_SECONDS / 60)) min; run scripts/emu.sh extend [minutes] only if emulator work is still running"
      fi
      sleep 10
    done
    echo "emulator stopped"
    ;;
  status)
    if running; then
      [ -f "$LEASE" ] && echo "running, lease until $(date -d "@$(cat "$LEASE")" +%H:%M:%S)" || echo "running, no lease"
    else
      echo stopped
    fi
    ;;
  serial)
    echo "$SERIAL"
    ;;
  *)
    echo "usage: [EMU=1|2] scripts/emu.sh start|extend [minutes] | stop | watch | status | serial" >&2
    exit 2
    ;;
esac
