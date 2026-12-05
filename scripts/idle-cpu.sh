#!/bin/zsh
D=${ANDROID_SERIAL:?set ANDROID_SERIAL}
apk=$1; secs=${2:-120}
if [ -n "$apk" ] && [ "$apk" != "-" ]; then
  adb -s $D install -r $apk >/dev/null || { echo install failed; exit 1; }
  adb -s $D shell cmd role remove-role-holder android.app.role.ASSISTANT dev.marionette 0
  adb -s $D shell cmd role add-role-holder android.app.role.ASSISTANT dev.marionette 0
  sleep 40
fi
adb -s $D shell input keyevent 223
sleep 5
P=$(adb -s $D shell pidof dev.marionette)
mic() { adb -s $D shell "for t in /proc/$P/task/*; do [ \"\$(cat \$t/comm)\" = mic ] && cat \$t/stat | cut -d')' -f2 | awk '{print \$12+\$13}'; done"; }
all() { adb -s $D shell cat /proc/$P/stat | awk '{print $14+$15}'; }
m1=$(mic); a1=$(all); sleep $secs; m2=$(mic); a2=$(all)
echo "$(basename ${apk:-current}) mic $(echo "scale=2; ($m2-$m1)/$secs" | bc)% total $(echo "scale=2; ($a2-$a1)/$secs" | bc)%"
