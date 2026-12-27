#!/usr/bin/env bash
# Installiert App und Tests auf dem Emulator, führt sie aus und holt die Bildschirmfotos.
set -uo pipefail
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
# Hängt der Startbildschirm des Emulators, soll das keine Tests verdecken.
adb shell settings put global hide_error_dialogs 1
# Einer, der schon offen ist, verschwindet dadurch nicht.
sleep 20
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
adb shell am force-stop com.android.launcher3
sleep 5
adb shell am instrument -w com.xaytag.mail.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt | sed 's/^/RESULT /'
mkdir -p shots
adb exec-out run-as com.xaytag.mail tar c -C files shots 2>/dev/null | tar x -C . || true
adb logcat -d -s AndroidRuntime:E NFD:E > shots/log.txt
sed "s/^/RESULT LOG /" shots/log.txt | head -60
cp result.txt shots/
grep -q '^OK (' result.txt
