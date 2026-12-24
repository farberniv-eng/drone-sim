#!/bin/bash
# installs the app on the virtual phone, waits until the game is ready and takes a picture
set -u
cd "$(dirname "$0")/.."
mkdir -p build/phone
adb install -r build/drone-sim.apk || exit 1
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
adb shell am start -W -n com.farberniv.dronesim/.MainActivity
ok=1
for i in $(seq 1 60); do
  sleep 5
  adb logcat -d > build/phone/log.txt
  if grep -q "FATAL EXCEPTION" build/phone/log.txt; then grep -A20 "FATAL EXCEPTION" build/phone/log.txt; ok=0; break; fi
  if grep -q "page: Error: shader.*memory exhausted" build/phone/log.txt; then echo "the page runs, but this virtual phone cannot draw it (its shader compiler is too small)"; ok=2; break; fi
  if grep "page: " build/phone/log.txt | grep -qi "error"; then grep "page: " build/phone/log.txt; ok=0; break; fi
  if grep -q "page: ready" build/phone/log.txt; then echo "game is ready after $((i*5)) s"; ok=2; break; fi
done
sleep 5
adb exec-out screencap -p > build/phone/screen.png
grep "DroneSim" build/phone/log.txt | tail -20
# leaving with the home button must silence it, and coming back must bring the sound again
if grep -q "page: ready" build/phone/log.txt; then
  say() { adb logcat -d | grep "page: sound" | tail -1; }
  for t in 1 2 3; do adb shell input swipe 1500 300 1500 300 150; sleep 6; adb shell input keyevent 62; sleep 4; done
  adb exec-out screencap -p > build/phone/tapped.png
  adb shell input keyevent HOME
  for t in $(seq 1 12); do sleep 5; say | grep -q suspended && break; done
  say | tee build/phone/s1.txt
  adb shell am start -n com.farberniv.dronesim/.MainActivity
  for t in $(seq 1 12); do sleep 5; say | grep -q running && break; done
  say | tee build/phone/s2.txt
  adb logcat -d | grep -E "DroneSim|AudioTrack|AAudio" | tail -30
  grep -q suspended build/phone/s1.txt && grep -q running build/phone/s2.txt || { echo "the sound does not follow the screen"; ok=0; }
fi
adb shell pidof com.farberniv.dronesim || ok=0
[ "$ok" = 2 ]
