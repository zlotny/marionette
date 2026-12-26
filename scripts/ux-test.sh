#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh

PKG=dev.marionette.debug
OUT=build/ux
SPLIT_FROM=6
mkdir -p $OUT

names=$(python3 -I tools/ux_test.py --list "$@")
count=$(wc -l <<< "$names")

exec 9> build/ux.lock
flock -w 900 9 || { echo "another harness run holds build/ux.lock" >&2; exit 3; }

emus=${EMU:-1}
other=$((3 - emus))
if [ "$count" -ge $SPLIT_FROM ] && [ "${JOBS:-2}" -gt 1 ] && [ "$(EMU=$other scripts/emu.sh status)" = stopped ]; then
  emus="$emus $other"
fi
jobs=$(wc -w <<< "$emus")

busy=$(vmstat 2 2 | tail -1 | awk '{print 100 - $15}')
if [ "$busy" -ge 60 ] && [ -z "${UX_FORCE:-}" ]; then
  echo "host CPU ${busy}% busy: results would be unreliable. Wait, or set UX_FORCE=1." >&2
  exit 3
fi

if [ ! -f $OUT/ux_speech.wav ]; then
  espeak-ng -v es -w $OUT/speech.raw.wav "Pon un temporizador de cinco minutos, por favor."
  ffmpeg -loglevel error -y -i $OUT/speech.raw.wav -f lavfi -t 1.2 -i anullsrc=r=16000:cl=mono \
    -filter_complex "[0:a]aresample=16000,aformat=channel_layouts=mono[a];[a][1:a]concat=n=2:v=0:a=1" \
    -ar 16000 -ac 1 -c:a pcm_s16le -map_metadata -1 -fflags +bitexact -flags:a +bitexact $OUT/ux_speech.wav
fi
if [ ! -f $OUT/ux_talking.wav ]; then
  espeak-ng -v es -s 150 -w $OUT/talking.raw.wav "Entonces le dije a mi hermano que el coche nuevo gasta mucho menos que el viejo y que si vamos el sábado a casa de los abuelos podemos llevar también a los niños y comer todos juntos en el pueblo"
  ffmpeg -loglevel error -y -i $OUT/talking.raw.wav -ar 16000 -ac 1 -c:a pcm_s16le -map_metadata -1 -fflags +bitexact -flags:a +bitexact $OUT/ux_talking.wav
fi
READING=$(ls build/wakefp/samples/speech-*.wav 2>/dev/null | head -1 || true)
if [ -n "$READING" ]; then
  ffmpeg -loglevel error -y -ss 20 -t 7 -i "$READING" -i $OUT/ux_talking.wav -filter_complex "[0:a][1:a]concat=n=2:v=0:a=1" \
    -ar 16000 -ac 1 -c:a pcm_s16le -map_metadata -1 -fflags +bitexact -flags:a +bitexact $OUT/ux_me_then_others.wav
fi

started=""
for i in $emus; do
  if [ "$(EMU=$i scripts/emu.sh status)" = stopped ]; then started="$started $i"; fi
done
restore() {
  for i in $emus; do
    local serial
    serial=$(EMU=$i scripts/emu.sh serial)
    adb -s "$serial" shell cmd role add-role-holder android.app.role.ASSISTANT dev.marionette 0 >/dev/null 2>&1 || true
    adb -s "$serial" shell svc power stayon false >/dev/null 2>&1 || true
    adb -s "$serial" shell pm clear com.google.android.deskclock >/dev/null 2>&1 || true
  done
  if [ -z "${KEEP_EMU:-}" ]; then
    local stops=""
    for i in $started; do EMU=$i scripts/emu.sh stop 9>&- & stops="$stops $!"; done
    wait $stops
  fi
}
trap restore EXIT

[ -n "${SKIP_INSTALL:-}" ] || ./gradlew :app:assembleDebug -q

shard() {
  local i=$1 slot=$2 only
  only=$(awk -v n="$jobs" -v s="$slot" 'NR % n == s % n' <<< "$names" | paste -sd,)
  EMU=$i scripts/emu-app.sh ${SKIP_INSTALL:+--no-install} --no-build || return 1
  export ANDROID_SERIAL=$(EMU=$i scripts/emu.sh serial)
  for f in ux_speech ux_talking ux_me_then_others; do
    if [ -f $OUT/$f.wav ]; then adb push -q $OUT/$f.wav /sdcard/Android/data/$PKG/files/$f.wav; fi
  done
  if [ -n "$READING" ]; then adb push -q "$READING" /data/local/tmp/ux_speech_profile.wav; fi
  sleep 2
  python3 -I tools/ux_test.py --port $((8790 + i)) --out $OUT --only "$only"
}

pids=""
slot=0
for i in $emus; do
  slot=$((slot + 1))
  shard "$i" "$slot" > >(exec sed -u "s/^/[$i] /" 9>&-) 2>&1 9>&- &
  pids="$pids $!"
done
status=0
for p in $pids; do wait "$p" || status=1; done
exit $status
