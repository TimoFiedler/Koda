# Changelog

## 7.1.0 (Code 17)

### Erkennung
- Bremsen, Beschleunigen und Kurven kommen jetzt aus Beschleunigungssensor, Gyroskop und GPS zusammen. Die App
  lernt während der Fahrt, wie das Handy im Auto steckt, und zählt jedes Manöver genau einmal.
- Keine Fehlfahrten mehr: Eine automatische Fahrt beginnt erst, wenn das Auto wirklich vom Fleck kommt, und
  zählt ab 300 m, eine von Hand gestartete ab 100 m. Alte Fehlfahrten verschwinden aus Liste und Statistik.
- Die Fahrt beginnt dort, wo du losfährst, und nicht erst ein paar Sekunden später.
- Höhe und Steigung mit dem Luftdrucksensor, falls das Handy einen hat.
- Liegt das Handy still, misst die Automatik seltener und wird vom Bewegungssensor geweckt. Das spart Akku.

### Karte
- Drehen mit zwei Fingern, Vollbild, größere Schrift, Kompass- und Übersichtsknopf.
- Im Cockpit frei verschiebbar, auf Knopfdruck folgt sie wieder. Auf Wunsch dreht sie sich in Fahrtrichtung.
- Bremsen, Gas und Kurven mit eigenen Symbolen, Antippen zeigt Stärke und Tempo.

### Cockpit und Statistik
- Cockpit mit G-Anzeige, Tempoverlauf, Höhe, Steigung, Zählern und Querformat.
- Statistik mit Tempostufen, Wochentag und Uhrzeit, Rekorden, Kategorien und umschaltbarem Diagramm.
- Tempo und Höhe in getrennten Kurven.

### Fahrtentracker ohne Skoda
- Ohne API-Key ist die App ein reiner Fahrtentracker, auch das Widget zeigt dann Fahrten.

### Entfernt
- Automatische Namen wie „Abendfahrt, Kurzstrecke“, Erfolge, Punkte und erklärende Texte.

## 7.0.0 (Code 16)

### Genauere Ortung
- Positionen werden geglättet, Ausreißer verworfen, und im Stand wandert die Route nicht mehr.
- Die Strecke kommt aus dem Tempo statt aus dem Abstand wackelnder Punkte, Tunnel zählen mit.
- Ab Android 12 helfen die Bewegungssensoren mit, abschaltbar über „Nur Satelliten-GPS“.
- Bremsen, Beschleunigen und Kurven stimmen, egal wie das Handy in der Halterung steckt.
- Auto-Fahrten enden beim Einparken und nicht erst zwei Minuten später.

### Neue Oberfläche
- Fünf Bereiche mit Navigation unten: Start, Cockpit, Fahrten, Statistik, Profil.
- Cockpit mit Live-Karte, Tacho, Signalstärke und Werten, der Bildschirm bleibt dabei an.
- Route nach Tempo gefärbt, dazu eine Kurve für Tempo und Höhe zum Entlangfahren.
- Dunkle Karte, helle Karte oder Satellit, fünf Akzentfarben, eigenes App-Symbol.

### Neue Funktionen
- Fahrt startet und endet mit der Bluetooth-Verbindung zum Auto.
- „Hier steht dein Auto“ mit Navigation zum Parkplatz.
- Kategorien Privat, Arbeitsweg und Geschäftlich, dazu Suche und Filter.
- Statistik für Woche, Monat, Jahr und gesamt, mit Vergleich zum Zeitraum davor.
- Eigene Verbrauchswerte und Preise, Export als CSV für Excel.
- Fahrten als Datei sichern und wieder einlesen, auch für den Wechsel auf ein neues Handy.
- Fahrten aufzeichnen geht auch ohne API-Key.

### Entfernt
- „Spurwechsel“, denn der Wert zählte nur Kurven.
- Hintergrundfarbe der App und Eckenradius des Widgets, beide Einstellungen hatten keine Wirkung.

## 6.3.0 (Code 15)

### Datenverlust behoben
- Fahrten liegen in einzelnen Dateien. Ein beschädigter Eintrag löscht nicht mehr alle anderen.
- Laufende Fahrten werden alle 10 Sekunden gesichert und nach einem Abbruch fortgesetzt oder gerettet.
- Die Route wird gleichmäßig ausgedünnt (höchstens 1000 Punkte), statt nur das Ende zu behalten.
- Ab der 101. Fahrt wird nicht mehr stillschweigend die älteste gelöscht.
- Löschen und Abmelden fragen nach. Beim Abmelden können die Fahrten bleiben.
- Alte Fahrten, Einstellungen und API-Key werden automatisch übernommen.

### Anzeige korrigiert
- Unbekannter Türstatus heißt „Unbekannt“ statt „Offen“.
- Fehlende Werte erscheinen als „--“ statt „0 km“ oder „0%“.
- Tank und Akku werden nicht mehr verwechselt, Standard-Antrieb ist Verbrenner.
- Widget lädt wieder, aktualisiert sich nach jedem Abruf und beachtet die eigene Hintergrundfarbe.
- Standzeit und Stopps sind gemessen. Vorher waren es 20 % der Fahrzeit und die Zahl der Bremsungen.
- Höchstwerte bei Bremsen und Beschleunigen, Wochensumme und Tagesgrenzen stimmen.

### API-Limit
- Daten werden 15 Minuten zwischengespeichert, jede Anfrage zählt, 429 sperrt bis zur genannten Zeit.

### Auto-Erkennung
- Nur noch GPS. Die App zu öffnen, unterbricht die Erkennung nicht mehr.
- Stop-and-go beendet die Fahrt nicht mehr.
- Start nach Neustart und Update, mit Hinweis, falls die Freigabe „Immer zulassen“ fehlt.

### Sicherheit
- API-Key und FIN sind verschlüsselt, das Backup enthält nur noch Fahrten.

### Sonstiges
- Keine Abstürze mehr bei fehlender Standortfreigabe oder beim Umschalten von GPS.
- GPX-Export folgt dem Standard 1.1.
- Unit-Tests, Emulator-Tests, Lint in der CI, Gradle-Wrapper, README zusammengeführt.

## 6.2.0 (Code 14)
- Dunkles Design mit Icons, Modell Scala als Vorgabe, Profilbild, Kartenansicht mit Satellit, Replay,
  Kosten und Erfolge.

## 4.1.0 (Code 9), README v9
- Tracking nur noch mit GPS und Filtern für Genauigkeit und Sprünge.
- Karte vereinfacht, Widget-Reiter entfernt, freie Farben werden angewendet.
- Auto-Erkennung: drei Messungen zum Start, zwei Minuten bis zum Ende, Start nach Neustart.

## 4.0.0 (Code 8), README v8
- Sport-Score, interaktive Karte mit Ereignissen, GPX-Export, einzelne Fahrten löschen.

## 3.0.0 (Code 7), README v7
- Freie Farbwahl, Fahrten als Kacheln mit Detailansicht, Punktesystem, API-Limit, FIN und Key editierbar.

## 2.0.0, README v6
- Automatische Fahrterkennung, Widget-Editor, Antriebsarten, Farbschemata.

## 1.1, README v5
- Creme-Design, konfigurierbares Widget, korrigiertes Einlesen der API-Daten.
