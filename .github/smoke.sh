#!/bin/bash
# Opens every layer on an emulator, keeps a screenshot of each and fails if the app crashes.
mkdir -p smoke; P=com.matan.sixthsense
[ -f arcore.apk ] && adb install -r arcore.apk
adb install SixthSense.apk || exit 1
for p in CAMERA RECORD_AUDIO ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $P android.permission.$p; done
adb shell settings put global hide_error_dialogs 1
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher
adb emu geo fix 34.83 32.08; adb logcat -G 8M; adb logcat -c
shot(){ adb exec-out screencap -p > smoke/$1.png; }
go(){ adb shell am start -n $P/.MainActivity --ei mode $1 >/dev/null; }
adb shell am start -W -n $P/.MainActivity; sleep 25; shot 0-motion
go 4; sleep 25; shot 4-sky
adb emu sensor set acceleration 0:3:-9.3; sleep 4; shot 4-sky-tilted
go 3; sleep 8; shot 3-sound
go 1; sleep 20; shot 1-magnet
for i in 1 2 3 4 5 6; do adb emu sensor set magnetic-field $((i*60)):$((i*30)):-40; sleep 1; done; shot 1-magnet-near
go 2; sleep 20; shot 2-wifi
for i in 1 2; do adb shell am force-stop $P; adb shell am start -n $P/.MainActivity --ei mode $i --ez demo true >/dev/null; sleep 10; shot 6-demo-$i; done
adb shell am force-stop $P
go 0; sleep 10; shot 0-motion-again
# Fast switching must not lose the camera
for i in 1 2 4 3 0 2 1 4; do go $i; sleep 0.7; done; sleep 12; shot 5-after-switching
adb logcat -d -v brief | grep -iE "SENSE|AndroidRuntime|^[EF]/.*(ar|tango|native)" | cut -c1-260 | tee smoke/log.txt | tail -90
if grep -q "Process: $P" smoke/log.txt; then echo "app crashed"; exit 1; fi
adb shell pidof $P || exit 1
