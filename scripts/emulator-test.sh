#!/bin/sh
# Gerätetests auf einem laufenden Emulator. Wird von der CI benutzt, geht aber auch lokal.
set -e
cd "$(dirname "$0")/.."

# Ohne Netz ist sicher, dass kein Test den echten Skoda-Server erreicht.
adb shell svc wifi disable
adb shell svc data disable

./gradlew connectedDebugAndroidTest --stacktrace

# Der Gradle-Lauf entfernt die App wieder. Für den Abbruch-Test einmal von Hand installieren.
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

for phase in 1 2; do
    result=$(adb shell am instrument -w -e phase "$phase" -e class com.skodadash.ultra.ProcessDeathTest \
        com.skodadash.ultra.test/androidx.test.runner.AndroidJUnitRunner)
    echo "$result"
    # am instrument meldet Fehler nur im Text, nicht als Rückgabewert
    echo "$result" | grep -q "^OK (" || exit 1
done
