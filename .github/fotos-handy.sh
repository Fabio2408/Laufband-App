#!/usr/bin/env bash
# Bildschirmfotos der Handy-App im Emulator (Demo-Zustände, ohne Band)
set -u
APK=handy/app/build/outputs/apk/release/app-release.apk
PKG=de.fabio.laufband
adb install -r "$APK"
for p in BLUETOOTH_SCAN BLUETOOTH_CONNECT POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p || true; done
mkdir -p bilder
shot() {   # Name, Wartezeit, Dateiname
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity --es demo "$1" > /dev/null
  sleep "${2:-5}"
  adb exec-out screencap -p > "bilder/${3:-$1}.png"
}
shot start 6
shot verbunden 4
shot countdown 3
shot laeuft 4
shot pause 4
shot programm 4
shot auswahl 4
adb shell input swipe 540 1800 540 700 400; sleep 2
adb exec-out screencap -p > bilder/auswahl2.png
shot video 5
shot verlauf 4
adb shell input swipe 540 1800 540 600 400; sleep 2
adb exec-out screencap -p > bilder/verlauf2.png
shot profil 4
adb shell input swipe 540 1800 540 500 400; sleep 2
adb exec-out screencap -p > bilder/profil2.png
adb shell input swipe 540 1800 540 500 400; sleep 2
adb exec-out screencap -p > bilder/profil3.png
shot videolink 20
adb logcat -d -s HG6:D > bilder/protokoll.txt || true
adb shell ping -c 1 -W 5 www.youtube.com >> bilder/protokoll.txt 2>&1 || true
shot vollbild 15
shot video3 25
shot video4 25
adb logcat -d -s HG6:D > bilder/protokoll.txt || true
adb shell wm size; adb shell wm density
ls -la bilder
