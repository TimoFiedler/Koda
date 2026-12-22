#!/bin/sh
# Gerätetests auf einem laufenden Emulator. Wird von der CI benutzt, geht aber auch lokal.
set -e
cd "$(dirname "$0")/.."
PACKAGE=com.skodadash.ultra
BACKUP=/data/local/tmp/skodadash.tar

install_apks() {
    adb install -r -t app/build/outputs/apk/debug/app-debug.apk
    adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
}

# run_phase <Testklasse> <Phase>: ein eigener Testlauf, danach beendet Android den Prozess
run_phase() {
    result=$(adb shell am instrument -w -e phase "$2" -e class "$PACKAGE.$1" \
        "$PACKAGE.test/androidx.test.runner.AndroidJUnitRunner")
    echo "$result"
    # am instrument meldet Fehler nur im Text, nicht als Rückgabewert
    echo "$result" | grep -q "^OK (" || exit 1
}

# Ohne Netz ist sicher, dass kein Test den echten Skoda-Server erreicht.
adb shell svc wifi disable
adb shell svc data disable

./gradlew connectedDebugAndroidTest --stacktrace

# Der Gradle-Lauf entfernt die App wieder
install_apks
echo "== Abbruch mitten in der Fahrt"
run_phase ProcessDeathTest 1
run_phase ProcessDeathTest 2

echo "== Umstieg von der alten Version, Befehle wie im README"
run_phase UpdateTest 3
adb shell "run-as $PACKAGE tar cf - shared_prefs files > $BACKUP"
adb uninstall "$PACKAGE"
install_apks
adb shell "cat $BACKUP | run-as $PACKAGE tar xof -"
adb shell rm "$BACKUP"
run_phase UpdateTest 4
