#!/bin/bash
# Screenshots der echten App auf einem virtuellen Android-Handy (läuft auf GitHub nach jedem Build)
set -x
PKG=com.gebetszeiten.app
APK=$(ls apk/*.apk | head -1)
mkdir -p shots
adb wait-for-device
adb root; sleep 4; adb wait-for-device
adb shell setprop persist.sys.timezone Europe/Vienna
adb shell settings put system time_12_24 24
adb install -r -g "$APK"
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p || true; done
# Standort: Wien-Simmering
adb emu geo fix 16.4300 48.1706
# einmal starten (legt Ordner an), dann Einrichtung als erledigt eintragen
adb shell am start -n $PKG/.MainActivity; sleep 6; adb shell am force-stop $PKG
cat > /tmp/p.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="setupDone" value="true" />
    <string name="lang">de</string>
    <string name="lat">48.1706</string>
    <string name="lng">16.43</string>
    <string name="place">Wien</string>
    <boolean name="autoLoc" value="false" />
    <boolean name="autoUpdate" value="false" />
</map>
XML
adb push /tmp/p.xml /data/data/$PKG/shared_prefs/einstellungen.xml
U=$(adb shell stat -c %u /data/data/$PKG | tr -d '\r')
adb shell chown $U:$U /data/data/$PKG/shared_prefs/einstellungen.xml
adb shell chmod 660 /data/data/$PKG/shared_prefs/einstellungen.xml
adb shell restorecon /data/data/$PKG/shared_prefs/einstellungen.xml || true

shot() { sleep "${2:-3}"; adb exec-out screencap -p > "shots/$1.png"; }
for mode in hell dunkel; do
  if [ "$mode" = dunkel ]; then adb shell cmd uimode night yes; else adb shell cmd uimode night no; fi
  sleep 2
  adb shell am force-stop $PKG; sleep 1
  adb shell am start -n $PKG/.MainActivity --ez openSettings true; shot "$mode-0-einstellungen-direkt" 6
  adb shell input keyevent 4; sleep 1
  adb shell am start -n $PKG/.MainActivity --ei openTab 0; shot "$mode-1-heute" 10
  adb shell am start -n $PKG/.MainActivity --ei openTab 1; shot "$mode-2-qibla" 4
  adb shell am start -n $PKG/.MainActivity --ei openTab 2; shot "$mode-3-karte" 30
  adb shell input swipe 540 2050 540 500 500; shot "$mode-4-liste" 4
  adb shell input tap 540 1000; shot "$mode-5-moschee" 8
  adb shell input swipe 540 1560 540 250 600; shot "$mode-6-moschee-voll" 4
  adb shell input keyevent 4; sleep 2
  adb shell dumpsys activity activities | grep -m3 -i "mResumedActivity\|topResumed" || true
  adb shell am start -n $PKG/.MainActivity --ez openSettings true; shot "$mode-7-einstellungen" 5
  adb shell input keyevent 4; sleep 1
done
ls -la shots
