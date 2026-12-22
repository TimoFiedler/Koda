# Arbeitsablauf für SkodaDash

Private Android-App (Kotlin, XML-Views) von Timo. Antworten, Commits, PRs und Texte in der App auf Deutsch.

## So kommt eine Änderung in die Releases

1. Vom aktuellen `main` ausgehen und auf einem eigenen Branch arbeiten. Nie direkt auf `main` pushen, kein
   Force-Push. Mergen macht Timo.
2. Für einen neuen Release `versionCode` und `versionName` in `app/build.gradle.kts` erhöhen und oben im
   `CHANGELOG.md` einen Abschnitt `## <versionName> (Code <n>)` ergänzen. Daraus entsteht der Release-Text.
3. Lokal prüfen: `./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest`
4. Bilder aus `ScreensTest` unter `app/build/screens` ansehen, wenn sich die Oberfläche geändert hat.
5. Diff auf API-Keys, FINs, Keystores und `local.properties` prüfen. Das Repo ist öffentlich.
6. Pushen, CI abwarten (Unit-Tests, Lint, APK, Emulator mit Android 10 und 14), dann den PR öffnen.
7. Nach dem Merge läuft die CI auf `main` und legt den Release `v<versionName>` mit `SkodaDash-<versionName>.apk`
   selbst an (Job `release`, Text aus `scripts/release-notes.sh`). Gibt es die Version schon, passiert nichts.
8. Prüfen, dass der Release da ist, und Timo den Link schicken.

Releases direkt über die GitHub-API anzulegen, ist in Claude-Cloud-Sitzungen gesperrt (403). Der Weg über die CI
ist der richtige. Logs der CI gibt es über `gh api repos/TimoFiedler/Koda/actions/jobs/<id>/logs`.

## Regeln

- **Daten überleben jedes Update.** Wer das Speicherformat ändert, schreibt eine Migration und einen Test dafür.
- **Nie der echte Skoda-Server in Tests.** `VehicleRepository.transport` ersetzen, nur erfundene Daten.
- Logik von Android trennen, damit sie ohne Gerät testbar ist (Muster: `TripRecorder` und `TripService`).
- Zu jedem behobenen Fehler ein Test, der vorher rot war. Tests nie abschalten oder aufweichen.
- Keine leeren `catch`-Blöcke für echte Fehler, keine unnötigen Bibliotheken, kein Compose.
- Unbekannte Werte als „--“ oder „Unbekannt“ zeigen, nie als 0 oder geraten.

## Umgebung

JDK 17 und Android SDK 34. Der Emulator braucht KVM und läuft deshalb nur in der CI (`scripts/emulator-test.sh`).
