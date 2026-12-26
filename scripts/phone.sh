#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh

HOST=${PHONE_HOST:-$(cat build/phone-host 2>/dev/null || true)}
[ -n "$HOST" ] || { echo "set PHONE_HOST or write the address of the phone to build/phone-host" >&2; exit 2; }
FIXED=$HOST:5555

ready() { [ "$(timeout 6 adb -s "$1" get-state 2>/dev/null)" = device ]; }
open() { timeout 6 adb connect "$1" >/dev/null 2>&1 && sleep 1 && ready "$1"; }

if ready "$FIXED" || open "$FIXED"; then echo "$FIXED"; exit; fi

wireless=$(adb devices | awk -v h="$HOST:" 'index($1, h) == 1 && $2 == "device" { print $1; exit }')
if [ -z "$wireless" ]; then
  for port in $(python3 -I - "$HOST" <<'P'
import asyncio, sys
async def probe(port, slots):
    async with slots:
        try:
            _, writer = await asyncio.wait_for(asyncio.open_connection(sys.argv[1], port), 1.5)
            writer.close()
            return port
        except Exception:
            return None
async def main():
    slots = asyncio.Semaphore(600)
    print(*[p for p in await asyncio.gather(*(probe(p, slots) for p in range(30000, 50000))) if p])
asyncio.run(main())
P
  ); do
    if open "$HOST:$port"; then wireless=$HOST:$port; break; fi
  done
fi
[ -n "$wireless" ] || { echo "no debugging port open on $HOST: the phone needs Wi-Fi with wireless debugging on" >&2; exit 1; }

if [ "$(adb -s "$wireless" shell settings get global adb_enabled | tr -d '\r')" = 1 ]; then
  adb -s "$wireless" tcpip 5555 >/dev/null 2>&1 || true
  for _ in 1 2 3 4 5; do
    sleep 1
    if open "$FIXED"; then echo "$FIXED"; exit; fi
  done
  echo "port 5555 did not open: accept the debugging prompt on the phone" >&2
else
  echo "USB debugging is off: port 5555 needs it" >&2
fi
if ready "$wireless" || open "$wireless"; then echo "$wireless"; else exit 1; fi
