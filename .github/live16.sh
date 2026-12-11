#!/bin/bash
# Test der Live-Mitteilung auf Android 16 (Pille, Sperrbildschirm, dunkler Bildschirm)
set -x
PKG=com.gebetszeiten.app
APK=$(ls apk/*.apk | head -1)
mkdir -p shots16
adb wait-for-device
adb root; sleep 4; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 3; done
adb shell setprop persist.sys.timezone Europe/Vienna
adb shell settings put system time_12_24 24
sleep 5
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "shots16/$1.png"; }
notif() { adb shell dumpsys notification --noredact | grep -A40 "pkg=$PKG" | grep -iE "NotificationRecord|flags=|promot|shortCritical|contentView|android.title|chronometer" | head -30 || true; }
adb install -r "$APK"
adb shell am start -n $PKG/.MainActivity; sleep 6; adb shell am force-stop $PKG
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p || true; done
adb shell appops set $PKG POST_PROMOTED_NOTIFICATIONS allow || true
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
# PIN setzen, damit es einen echten Sperrbildschirm gibt
adb shell locksettings set-pin 1234 || true
# Live-Updates (Pille) einschalten wie auf neueren Pixel-Versionen
adb shell aflags list 2>/dev/null | grep -iE "rich_ongoing|promot|status_bar_chip|notif_chip|live_update" | head -20 || true
for f in android.app.api_rich_ongoing android.app.ui_rich_ongoing com.android.systemui.status_bar_notification_chips com.android.systemui.promote_notifications_automatically android.app.api_rich_ongoing_permission; do adb shell aflags enable $f 2>&1 | head -2; done
adb shell aflags list 2>/dev/null | grep -iE "rich_ongoing|notification_chips" | head -10 || true
adb reboot; sleep 20; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 3; done
sleep 10; adb root; sleep 4; adb wait-for-device
adb shell aflags list 2>/dev/null | grep -iE "rich_ongoing|notification_chips" | head -10 || true
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk

adb shell am start -n $PKG/.WidgetPreviewActivity --ez aodtest true; sleep 5
adb shell input keyevent KEYCODE_HOME; sleep 3
echo "=== ENTSPERRT ==="; notif
shot "1-entsperrt-home" 2
adb shell cmd statusbar expand-notifications; shot "2-entsperrt-leiste" 3
adb shell cmd statusbar collapse; sleep 1

adb shell input keyevent KEYCODE_SLEEP; sleep 6
echo "=== DUNKEL ==="; notif
adb shell dumpsys activity activities | grep -i "aodactivity" | head -3 || true
shot "3-dunkel" 1
adb logcat -d | grep -iE "HadafAod|FullScreen|FSI|VisualInterruption|AodActivity|BAL_|Background activity" | tail -40 || true
# Antippen → Sperrbildschirm
adb shell input tap 540 1200; sleep 3
echo "=== SPERRBILDSCHIRM ==="; notif
shot "4-sperrbildschirm" 1
# Entsperren
adb shell input keyevent KEYCODE_MENU; sleep 1
adb shell input text 1234; adb shell input keyevent KEYCODE_ENTER; sleep 4
echo "=== WIEDER ENTSPERRT ==="; notif
shot "5-wieder-entsperrt" 1
adb shell cmd statusbar expand-notifications; shot "6-wieder-leiste" 3
adb shell cmd statusbar collapse
adb logcat -d | grep -iE "HadafAod|AndroidRuntime|FATAL" | tail -30 || true

# Zweiter Durchgang mit Erlaubnis „Über anderen Apps“
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow || true
adb logcat -c
adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell input keyevent KEYCODE_SLEEP; sleep 6
adb shell dumpsys activity activities | grep -i "aodactivity" | head -3 || true
shot "7-dunkel-overlay" 1
adb logcat -d | grep -iE "HadafAod|FullScreen|FSI|AodActivity|BAL_" | tail -30 || true
