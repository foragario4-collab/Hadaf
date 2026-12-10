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
# Handy auf Deutsch (Österreich) stellen, wie beim Nutzer
adb shell setprop persist.sys.locale de-AT
adb shell setprop ctl.restart zygote
sleep 25; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 3; done
sleep 8
# Standort: Wien-Simmering
adb emu geo fix 16.4300 48.1706

shot() { sleep "${2:-3}"; adb exec-out screencap -p > "shots/$1.png"; }
# Auf einen Text am Bildschirm tippen (liest die Oberfläche aus; mehrere mögliche Texte mit | getrennt)
tap_text() {
  for i in 1 2 3 4 5; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
    XY=$(python3 - "$1" $2 <<'PY'
import re, sys
want = [w.lower() for w in sys.argv[1].split("|")]
xml = open("/tmp/ui.xml", encoding="utf-8", errors="ignore").read()
hits = []
for m in re.finditer(r'<node [^>]*>', xml):
    n = m.group(0)
    t = (re.search(r' text="([^"]*)"', n) or [None, ""])[1] + " " + (re.search(r'content-desc="([^"]*)"', n) or [None, ""])[1]
    t = t.replace("&#8217;", "’").lower()
    if any(w in t for w in want):
        hits.append(n)
for n in (hits[-1:] if sys.argv[2:] == ["last"] else hits[:1]):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
PY
)
    if [ -n "$XY" ]; then adb shell input tap $XY; return 0; fi
    sleep 2
  done
  echo "Nicht gefunden: $1"; return 1
}

# ---------- Erster Start: Einrichtung Schritt für Schritt ----------
adb install -r "$APK"
adb shell am start -n $PKG/.MainActivity
shot "start-0-willkommen" 8
tap_text "Los geht"; shot "start-1-sprache" 3
tap_text "Weiter"; shot "start-2-standort" 3
tap_text "GPS"; sleep 3
tap_text "Bei Nutzung|Während der|While using|Nur dieses Mal"; shot "start-2b-standort-gefunden" 8
tap_text "Weiter"; shot "start-3-berechnung" 3
tap_text "Weiter"; shot "start-4-mitteilungen" 3
tap_text "Erlauben"; sleep 3
tap_text "Zulassen|Allow"; shot "start-5-radar" 4
tap_text "Später"; shot "start-6-erlaubnisse" 4
tap_text "Erlauben" last; shot "start-6b-hinweis" 3
tap_text "Abbrechen"; sleep 1
tap_text "Weiter"; shot "start-7-fertig" 3
tap_text "App öffnen"; shot "start-8-erster-blick" 10
adb shell am force-stop $PKG
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p || true; done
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
# Widgets (interne Vorschau-Seite, Root nötig): erst die Karte laden lassen, damit Moscheen da sind
adb shell am start -n $PKG/.MainActivity --ei openTab 2; sleep 25
adb shell am start -n $PKG/.WidgetPreviewActivity --es kinds "8,9,5,4"; shot "widgets-1" 8
adb shell am start -n $PKG/.WidgetPreviewActivity --es kinds "1,2,3,7"; shot "widgets-2" 8
adb shell am start -n $PKG/.WidgetPreviewActivity --es kinds "12,13"; shot "widgets-sun" 8
adb shell am start -n $PKG/.WidgetPreviewActivity --es kinds "8,9,3" --ez stack true; shot "widgets-3" 8
# Nachtanzeige (Bildschirmschoner) starten und festhalten
adb shell settings put secure screensaver_enabled 1
adb shell settings put secure screensaver_components $PKG/.NightDream
adb shell cmd dreams start-dreaming $PKG/.NightDream 0 || adb shell am start -n com.android.systemui/.Somnambulator; shot "nacht-dream" 6
adb shell input keyevent KEYCODE_WAKEUP; adb shell input keyevent KEYCODE_MENU; sleep 2
adb shell am start -n $PKG/.WidgetPreviewActivity --ez night true; shot "nacht" 4
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell am start -n $PKG/.WidgetPreviewActivity --ez notif true; sleep 2
adb shell cmd statusbar expand-notifications; shot "mitteilung" 3
adb shell cmd statusbar collapse; sleep 1
adb shell am start -n $PKG/.WidgetPreviewActivity --ez aodtest true; sleep 4
adb shell input keyevent KEYCODE_HOME; sleep 1
adb shell input keyevent KEYCODE_SLEEP; sleep 6
adb shell dumpsys power | grep -iE "mWakefulness=|Display Power" | head -3 || true
shot "aod-aus" 1
adb shell dumpsys activity activities | grep -i "aodactivity" | head -3 || true
adb logcat -d | grep -iE "HadafAod|AodActivity|Background activity|BAL|FullScreenIntent|LiveService" | tail -40 || true
adb shell dumpsys notification --noredact | grep -iE "pkg=com.gebetszeiten|id=9[05]|fullscreen" | head -10 || true
adb shell input keyevent KEYCODE_WAKEUP; sleep 2
shot "aod-wach" 1
adb shell wm dismiss-keyguard || true; sleep 1
adb shell appwidget grantbind --package $PKG --user 0 || true
adb shell am start -n $PKG/.WidgetPreviewActivity --ez host true; shot "widgets-host" 15
adb shell input swipe 450 620 450 300 250; shot "widgets-host-a" 2
sleep 70; shot "widgets-host-b" 1
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml shots/host-ui.xml >/dev/null 2>&1 || true
for k in 2 3 4 5; do adb shell input swipe 450 620 450 300 250; shot "widgets-host$k" 2; done
(adb shell input swipe 450 640 450 380 2500 &) ; sleep 0.6; for i in 1 2 3 4 5 6; do adb exec-out screencap -p > shots/anim-$i.png; done
adb shell input swipe 450 300 450 620 250; shot "widgets-host6" 2
# schnell hintereinander wischen (Fehlerbild „buggt bei schnellem Wischen“)
for i in 1 2 3 4 5 6; do adb shell input swipe 450 620 450 300 90; done; adb exec-out screencap -p > shots/fast-0.png
sleep 0.4; adb exec-out screencap -p > shots/fast-1.png
sleep 1.5; adb exec-out screencap -p > shots/fast-2.png
for i in 1 2 3 4 5 6; do adb shell input swipe 450 300 450 620 90; done; sleep 3; adb exec-out screencap -p > shots/fast-3.png
# überlappende Wischer (Finger beginnt, bevor die Karte eingerastet ist) – schmaler Stapel liegt bei y≈1000
for i in 1 2 3 4 5 6 7 8; do (adb shell input swipe 500 1060 500 900 160 &); sleep 0.12; done; sleep 2; adb exec-out screencap -p > shots/over-1.png
for i in 1 2 3 4 5 6 7 8; do (adb shell input swipe 500 650 500 350 160 &); sleep 0.12; done; sleep 2; adb exec-out screencap -p > shots/over-2.png
sleep 70; adb exec-out screencap -p > shots/over-3.png
# Dauertest: 40 Runden mit 3–10 überlappenden Wischern (zufälliges Tempo/Richtung, beide Stapel),
# nach jeder Runde 1,5 s warten und festhalten, ob eine Karte schief hängen geblieben ist. Läuft über Minutenwechsel.
for r in $(seq 1 40); do
  n=$((3 + RANDOM % 8))
  for i in $(seq 1 $n); do
    if [ $((RANDOM % 2)) = 0 ]; then y1=650; y2=330; else y1=330; y2=650; fi
    if [ $((RANDOM % 3)) = 0 ]; then y1=$((y1+430)); y2=$((y2+430)); fi
    d=$((60 + RANDOM % 200))
    (adb shell input swipe 500 $y1 500 $y2 $d &)
    sleep 0.0$((5 + RANDOM % 5))
  done
  sleep 1.5; adb exec-out screencap -p > shots/stress-$r.png
done
adb logcat -d -v brief 2>/dev/null | grep -iE "HadafW|AppWidget|RemoteViews|InflateException|Caused by|Exception|PendingIntent|BroadcastQueue" | tail -120 > shots/widget-log.txt || true
ls -la shots
