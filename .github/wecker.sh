#!/bin/bash
# Gebetswecker wirklich im Hintergrund nachstellen: dunkel, gesperrt, Tiefschlaf, App beendet, Energiesparmodus, Neustart
PKG=com.gebetszeiten.app
APK=$(ls apk/*.apk | head -1)
adb wait-for-device; adb root; sleep 4; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 3; done
echo "SDK $(adb shell getprop ro.build.version.sdk)"
adb shell setprop persist.sys.timezone Europe/Vienna
adb shell settings put global auto_time 0
adb install -r "$APK"
adb shell am start -n $PKG/.MainActivity; sleep 6; adb shell am force-stop $PKG
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p; done
cat > /tmp/p.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="setupDone" value="true" />
    <string name="lang">de</string>
    <string name="lat">48.1706</string>
    <string name="lng">16.43</string>
    <boolean name="autoLoc" value="false" />
    <boolean name="bigAod" value="false" />
    <boolean name="live" value="false" />
    <boolean name="autoUpdate" value="false" />
    <boolean name="wk_on_FAJR" value="true" />
    <string name="wk_list_FAJR">1:20</string>
    <int name="wk_step_FAJR" value="5" />
</map>
XML
adb push /tmp/p.xml /data/data/$PKG/shared_prefs/einstellungen.xml
U=$(adb shell stat -c %u /data/data/$PKG | tr -d '\r')
adb shell "chown $U:$U /data/data/$PKG/shared_prefs/einstellungen.xml; chmod 660 /data/data/$PKG/shared_prefs/einstellungen.xml; restorecon /data/data/$PKG/shared_prefs/einstellungen.xml"
adb shell locksettings set-pin 1234
# streng wie im schlimmsten Fall: Android 17 schaltet Ton aus dem Hintergrund wirklich stumm
if [ "$STRENG" = 1 ]; then adb shell cmd audio set-enable-hardening enable; fi
settime() { adb shell "date $1" ; adb shell am broadcast -a android.intent.action.TIME_SET -p $PKG >/dev/null 2>&1; }
alarms() { adb shell dumpsys alarm | grep -A6 "$PKG" | grep -iE "WECKER|type=|origWhen|Alarm clock" | head -12; }
state() {
  echo "--- $1  $(adb shell date | tr -d '\r')"
  adb shell dumpsys activity services $PKG | grep -E "\* ServiceRecord.*Wecker" | head -3
  adb shell dumpsys activity activities | grep -E "topResumedActivity|mCurrentFocus" | head -2
  adb shell dumpsys audio > /tmp/a.txt
  grep -E "AudioPlaybackConfiguration" /tmp/a.txt | grep -E "ALARM|state:started" | cut -c1-330
  grep -iE "AudioHardening|would be muted|playback muted|is muted for|hardening" /tmp/a.txt | tail -12 | cut -c1-220
  grep -A12 "^- STREAM_ALARM" /tmp/a.txt | grep -iE "Muted:|streamVolume|Current" | head -4 | cut -c1-200
  adb shell dumpsys media.audio_flinger | grep -iE "$U|Muted" | head -6 | cut -c1-200
  adb shell dumpsys notification --noredact | grep -A30 "pkg=$PKG.*id=6" | grep -iE "NotificationRecord|mSound|sound=" | head -4 | cut -c1-220
  adb shell "grep -E 'wk_log' /data/data/$PKG/shared_prefs/einstellungen.xml"
  adb logcat -d -v time | grep -iE "FATAL|AndroidRuntime|AudioHardening|would be muted|volume.*$PKG" | tail -12 | cut -c1-260
  adb shell dumpsys notification --noredact | grep -E "NotificationRecord.*pkg=$PKG" | grep -oE "id=[0-9]+|channel=[a-z_]+|flags=[A-Z_|]+" | tr "\n" " "; echo
  adb logcat -c
}
# 1. Gesperrt, dunkel, Tiefschlaf. Fajr 02.01. in Wien ca. 06:1x, Läuten 20 Min danach
settime 010206002027.00
adb shell am start -n $PKG/.MainActivity; sleep 8
adb shell "grep -E 'wk_' /data/data/$PKG/shared_prefs/einstellungen.xml"
echo "== gestellt"; alarms
NEXT=$(adb shell dumpsys alarm | grep -iE "triggerTime=|Next alarm clock" -A3 | head -8); echo "$NEXT"
adb shell input keyevent KEYCODE_HOME; adb logcat -c
W=$(adb shell settings get system next_alarm_formatted); echo "naechster Wecker: $W"
HM=$(adb shell dumpsys alarm | grep -A4 -i "next alarm clock information" | grep -oE "[0-9]{2}:[0-9]{2}" | head -1); echo "HM=$HM"
[ -z "$HM" ] && HM=06:30
M0=$(date -d "2027-01-02 $HM -25 seconds" +%m%d%H%M%Y.%S)
adb shell input keyevent KEYCODE_SLEEP; sleep 5
adb shell dumpsys battery unplug; adb shell dumpsys deviceidle force-idle
adb shell "date $M0"; sleep 45; state "1 dunkel + Tiefschlaf"
adb exec-out screencap -p > /tmp/1.png
sleep 30; state "1b nach 75 s (muss noch laeuten)"
adb shell input keyevent KEYCODE_SLEEP; sleep 8; state "1c Ein-/Aus-Taste beim Laeuten"
# 2. nächste Läut-Zeit, App-Prozess vorher beendet
adb shell am broadcast -n $PKG/.AlarmReceiver -a com.gebetszeiten.app.WECKER_SNOOZE >/dev/null; sleep 3
adb shell am kill $PKG; adb shell "kill -9 \$(pidof $PKG)"; sleep 2
M1=$(date -d "2027-01-02 $HM +5 minutes -25 seconds" +%m%d%H%M%Y.%S)
adb shell "date $M1"; sleep 45; state "2 Prozess beendet"
# 3. Energiesparmodus
adb shell am broadcast -n $PKG/.AlarmReceiver -a com.gebetszeiten.app.WECKER_SNOOZE >/dev/null; sleep 3
adb shell settings put global low_power 1; adb shell input keyevent KEYCODE_SLEEP; sleep 3
M2=$(date -d "2027-01-02 $HM +10 minutes -25 seconds" +%m%d%H%M%Y.%S)
adb shell "date $M2"; sleep 45; state "3 Energiesparmodus"
adb shell settings put global low_power 0
# 4. Handy entsperrt und in Benutzung
adb shell am broadcast -n $PKG/.AlarmReceiver -a com.gebetszeiten.app.WECKER_SNOOZE >/dev/null; sleep 3
adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell input keyevent KEYCODE_MENU; sleep 1; adb shell input text 1234; adb shell input keyevent KEYCODE_ENTER; sleep 3
adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 2
adb shell "date $(date -d "2027-01-02 $HM +15 minutes -25 seconds" +%m%d%H%M%Y.%S)"; sleep 45; state "4 entsperrt, andere App offen"
# 5. Neustart, noch nicht entsperrt
adb shell am broadcast -n $PKG/.AlarmReceiver -a com.gebetszeiten.app.WECKER_SNOOZE >/dev/null; sleep 3
adb reboot; sleep 20; adb wait-for-device; adb root; sleep 4; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 3; done; sleep 15
[ "$STRENG" = 1 ] && adb shell cmd audio set-enable-hardening enable
echo "nach Neustart: $(adb shell date)"; adb shell dumpsys user | grep -iE "state: |RUNNING" | head -3
adb shell dumpsys alarm | grep -iE "WECKER" | head -5
M3=$(date -d "2027-01-02 $HM +25 minutes -25 seconds" +%m%d%H%M%Y.%S)
adb shell "date $M3"; sleep 45
adb shell dumpsys activity services $PKG | grep -E "ServiceRecord|isForeground" | head; state "5 nach Neustart"
adb logcat -d -v time | grep -iE "AndroidRuntime|FATAL|WECKER|LockedWecker|ForegroundService" | tail -40
echo FERTIG
