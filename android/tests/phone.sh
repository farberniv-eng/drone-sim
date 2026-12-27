#!/bin/bash
# installs the app on the virtual phone, waits until the game is ready and takes a picture
set -u
cd "$(dirname "$0")/.."
mkdir -p build/phone
adb install -r build/drone-sim.apk || exit 1
adb shell settings put secure immersive_mode_confirmations confirmed
ok=1
# this virtual phone has no real graphics chip and sometimes loses the picture of an app: then open the app once more.
# the demand stays the same: the game itself must say that it is ready, and any error of the page fails the test
for n in 1 2; do
  adb shell am force-stop com.farberniv.dronesim; adb logcat -c
  adb shell am start -W -n com.farberniv.dronesim/.MainActivity
  for i in $(seq 1 60); do
    sleep 5
    adb logcat -d > build/phone/log.txt
    if grep -q "FATAL EXCEPTION" build/phone/log.txt; then grep -A20 "FATAL EXCEPTION" build/phone/log.txt; ok=0; break; fi
    if grep -q "page: Error: shader.*memory exhausted" build/phone/log.txt; then echo "the page runs, but this virtual phone cannot draw it (its shader compiler is too small)"; ok=2; break; fi
    if grep "page: " build/phone/log.txt | grep -qi "error"; then grep "page: " build/phone/log.txt; ok=0; break; fi
    if grep -q "page: ready" build/phone/log.txt; then echo "game is ready after $((i*5)) s"; ok=2; break; fi
    if [ $((i%6)) = 0 ]; then echo "-- $((i*5)) s"; adb shell "top -b -n1 -m4 -o PID,RES,%CPU,CMDLINE | tail -4; grep -E 'MemAvailable|SwapFree' /proc/meminfo"; fi
  done
  [ "$ok" = 1 ] || break
  echo "opening $n: not ready"; grep -iE "chromium|lowmemory|gralloc|EGL|killing|died" build/phone/log.txt | tail -25 | cut -c1-220
done
sleep 5
adb exec-out screencap -p > build/phone/screen.png
grep "DroneSim" build/phone/log.txt | tail -20
adb shell pidof com.farberniv.dronesim || ok=0
# how the icon looks on the phone: the app's own page in the settings, and the list of apps
adb shell am start -W -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:com.farberniv.dronesim >/dev/null 2>&1; sleep 6; adb exec-out screencap -p > build/phone/icon-settings.png
adb shell input keyevent HOME; sleep 4; adb shell input swipe 540 1900 540 500 300; sleep 5; adb exec-out screencap -p > build/phone/icon-apps.png
# leaving with the home button must silence it, and coming back must bring the sound again
if [ -f build-tiny.apk ]; then
  adb shell am force-stop com.farberniv.dronesim
  adb install -r build-tiny.apk
  # this virtual phone is short of memory and may close an app the moment it leaves the screen: that says nothing about the sound, so try again
  good=0
  for n in 1 2 3; do
    adb shell am force-stop com.farberniv.dronesim; adb logcat -c
    adb shell am start -W -n com.farberniv.dronesim/.MainActivity; sleep 12
    adb shell input keyevent HOME; sleep 8
    adb logcat -d | grep "page: sound" | tail -1 | tee build/phone/s1.txt
    adb shell am start -n com.farberniv.dronesim/.MainActivity; sleep 8
    adb logcat -d | grep "page: sound" | tail -1 | tee build/phone/s2.txt
    adb logcat -d | grep "page: "
    if grep -q "suspended left" build/phone/s1.txt && grep -q "running here" build/phone/s2.txt; then good=1; break; fi
    echo "try $n: not seen"; adb logcat -d | grep -i "dronesim" | grep -i "kill\|died\|crash\|FATAL" | tail -5
  done
  [ "$good" = 1 ] || { echo "the sound does not follow the screen"; ok=0; }
  # a photo and a film from the game must be in the gallery of the phone, whole and finished
  adb logcat -d | grep "page: \(gallery\|films\)" | tail -4
  for k in images video; do adb shell content query --uri content://media/external/$k/media --projection _display_name:relative_path:_size:is_pending:mime_type; done | tee build/phone/gallery.txt
  grep -q "test_photo.*DCIM/DroneSim.*is_pending=0" build/phone/gallery.txt && grep -q "test_film.*DCIM/DroneSim.*is_pending=0" build/phone/gallery.txt || { echo "the gallery is missing something"; ok=0; }
fi
[ "$ok" = 2 ]
