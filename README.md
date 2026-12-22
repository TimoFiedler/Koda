# SkodaDash

Fahrtentracker für Android mit Cockpit, Karte und Statistik. Mit einem Skoda und API-Key kommen Tank,
Reichweite und Verriegelung dazu. Privates Projekt, keine offizielle App von Škoda.

- **Start:** heutige Fahrten, Woche und Parkplatz, mit Skoda auch Tank oder Akku, Reichweite und Türen
- **Cockpit:** drehbare Live-Karte, Tacho, G-Anzeige, Höhe und Steigung
- **Fahrten:** Suche, Kategorien, nach Tempo gefärbte Route, Tempo- und Höhenkurve, GPX und CSV
- **Statistik:** Woche, Monat, Jahr und gesamt, mit Tempostufen, Rekorden, Fahrstil und Kosten
- **Automatik:** Start per GPS ab 10, 15 oder 25 km/h oder per Bluetooth-Verbindung zum Auto
- **Widget:** Inhalte, Schriftgröße und Farben einstellbar, pro Widget getrennt

Änderungen stehen im [CHANGELOG](CHANGELOG.md).

## Einrichten

1. APK installieren: neueste Version unter [Releases](https://github.com/TimoFiedler/Koda/releases/latest).
   Beim Umstieg von einer älteren Version zuerst „Updates und Signatur“ lesen.
2. In der MySkoda App unter Profil → Einstellungen → Drittanbieter-Zugriff einen API-Key erstellen.
3. In SkodaDash unter **Profil → Skoda verbinden** API-Key und FIN eingeben. Ohne geht alles außer den
   Fahrzeugdaten.
4. Standort **genau** freigeben. Für die Auto-Erkennung nach einem Handy-Neustart zusätzlich
   „Immer zulassen“, die App fragt beim Einschalten danach.

## Gut zu wissen

- **API-Limit:** höchstens 20 Anfragen pro Stunde. Die App ruft nur ab, wenn die Daten älter als
  15 Minuten sind oder du oben rechts aktualisierst. Jede Anfrage zählt, auch eine fehlgeschlagene.
- **Auto-Erkennung:** Start, sobald das Auto über der Schwelle wirklich 40 m weiter ist, Ende nach 2 Minuten
  Stillstand. Automatische Fahrten unter 300 m und manuelle unter 100 m werden nicht gespeichert.
- **Bremsen, Gas, Kurven:** Das Handy darf stecken, wie es will. Nach drei bis vier normalen Brems- oder
  Anfahrvorgängen kennt die App seine Lage, bis dahin genügt das GPS.
- **Abbruch:** Eine laufende Fahrt wird alle 10 Sekunden zwischengespeichert. Beendet Android die App,
  läuft die Fahrt weiter oder wird beim nächsten Öffnen gesichert.
- **Messung:** Ein Kalman-Filter glättet die Positionen, die Strecke kommt aus Tempo mal Zeit. Messungen mit
  mehr als 50 m Ungenauigkeit zählen nicht, am Anfang wartet die App bis zu 30 Sekunden auf unter 20 m.
- **Kosten** sind Schätzungen. Verbrauch und Preise trägst du im Profil ein.
- **Sicherung:** Unter Profil → Daten lassen sich alle Fahrten als Datei sichern und wieder einlesen.

## Datenschutz

API-Key und FIN liegen verschlüsselt auf dem Gerät, der Schlüssel dazu im Android Keystore. Das
Google-Backup enthält nur die Fahrten, keine Zugangsdaten. Fahrten verlassen das Handy sonst nur, wenn
du sie teilst. Kartenbilder kommen von Esri und OpenStreetMap.

## Updates und Signatur

Android installiert ein Update nur, wenn es mit demselben Schlüssel signiert ist wie die alte App. Ohne
festen Schlüssel erzeugt GitHub Actions für jeden Lauf einen neuen. Dann hilft nur Deinstallieren, und
dabei löscht Android alle Fahrten.

### Einmalig: festen Schlüssel hinterlegen

Den Schlüssel gut aufheben und **nie** ins Repo legen. `keytool` gehört zum JDK. In PowerShell:

```powershell
keytool -genkeypair -keystore skodadash.keystore -storetype PKCS12 -alias skodadash -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=SkodaDash"
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\skodadash.keystore")) | Set-Clipboard
```

Dann im Repo unter Settings → Secrets and variables → Actions anlegen:

| Secret | Inhalt |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | Zwischenablage aus dem zweiten Befehl |
| `SIGNING_STORE_PASSWORD` | vergebenes Passwort |
| `SIGNING_KEY_PASSWORD` | dasselbe Passwort |
| `SIGNING_KEY_ALIAS` | `skodadash` |

### Einmalig: Daten beim Wechsel der Signatur mitnehmen

Ab Version 7.0 geht das in der App: vorher **Sicherung erstellen**, nach der Neuinstallation **Sicherung
einlesen**, API-Key und FIN neu eingeben. Der Weg über USB ist nur für ältere Versionen nötig:

Die bisherigen APKs sind Debug-Versionen, deshalb kommt man per USB-Debugging an ihre Daten. **Vor** dem
Deinstallieren sichern:

```powershell
adb shell "run-as com.skodadash.ultra tar cf - shared_prefs files > /data/local/tmp/skodadash.tar"
adb pull /data/local/tmp/skodadash.tar
tar tf skodadash.tar
```

Der letzte Befehl muss `shared_prefs/trips.xml` und `files/datastore/settings.preferences_pb` auflisten.
Erst dann weitermachen:

```powershell
adb uninstall com.skodadash.ultra
adb install app-debug.apk
adb shell "cat /data/local/tmp/skodadash.tar | run-as com.skodadash.ultra tar xof -"
adb shell rm /data/local/tmp/skodadash.tar
```

Danach die App öffnen, sie übernimmt Fahrten, Einstellungen und API-Key. Die Datei `skodadash.tar` auf
dem PC enthält den API-Key im Klartext und gehört danach gelöscht.

Das geht so nur für den Umstieg von Version 6.2 oder älter. Ab 6.3 sind API-Key und FIN an das Gerät
gebunden und müssten neu eingegeben werden, die Fahrten lassen sich weiter so mitnehmen.

### Neue Version veröffentlichen

`versionCode` und `versionName` in `app/build.gradle.kts` erhöhen, den Abschnitt im CHANGELOG ergänzen und
nach `main` mergen. Sind alle Tests grün, legt die CI den Release mit APK an. Gibt es die Version schon,
passiert nichts.

## Entwickeln

Nötig sind JDK 17 und das Android SDK 34.

```bash
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # Unit-Tests
./gradlew lintDebug            # Lint
sh scripts/emulator-test.sh    # Tests auf einem laufenden Emulator, schaltet dessen Netz ab
```

| Bereich | Dateien |
|---|---|
| API | `SkodaApi`, `VehicleParser`, `RateLimiter`, `VehicleRepository`, `VehicleCache` |
| Fahrt aufzeichnen | `TripService` (Android), `TripRecorder` (Rechnen), `PositionFilter`, `MotionFusion`, `AltitudeEstimator`, `LocationSource` |
| Zwischenstand | `ActiveTripStore` |
| Automatik | `AutoTripService`, `AutoTripDetector`, `BluetoothReceiver`, `BluetoothTrigger`, `BootReceiver` |
| Fahrten speichern | `TripStorage` (auch Sicherung), `TripJson` |
| Auswertung | `TripStats`, `StatsPeriod`, `CostCalculator`, `CsvWriter`, `GpxWriter` |
| Oberfläche | `MainActivity`, `*Fragment`, `TripDetailActivity`, `Charts`, `TripMap` |
| Einstellungen | `SettingsRepository`, `SecretSettings`, `SecretCipher`, `Accent` |

`ScreensTest` baut jeden Bildschirm ohne Emulator auf und legt Bilder unter `app/build/screens` ab.

Die Tests benutzen nur erfundene Daten und rufen nie den Skoda-Server auf.
