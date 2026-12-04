# Aufgaben – ToDo-App für Android

Kleine ToDo-App mit Umschalter **Privat / Arbeit**, Deadlines, Prioritäten, Kategorien, Aufwand und
Erinnerungen als Benachrichtigung.

## Installieren (Android)

1. Auf dem Handy die neueste APK laden:
   **https://github.com/Fabio2408/Laufband-App/releases/latest/download/Aufgaben.apk**
2. Die Datei öffnen. Beim ersten Mal fragt Android, ob der Browser Apps installieren darf → erlauben.
3. Die App „Aufgaben“ öffnen. Beim ersten Speichern einer Aufgabe mit Erinnerung nach der Erlaubnis für
   Benachrichtigungen gefragt → erlauben.

Updates: einfach die neue APK über die alte installieren, die Aufgaben bleiben erhalten.
Jede Änderung unter `todo-app/` baut über GitHub Actions automatisch eine neue Version
(Workflow `.github/workflows/todo-apk.yml`). Von Hand starten: GitHub → **Actions** →
„Aufgaben-App (Android-APK)“ → **Run workflow** (geht, sobald der Workflow auf `main` liegt).

## Funktionen

| Bereich | Was es gibt |
|---|---|
| Privat / Arbeit | Umschalter oben, je Bereich eigene Farbe (grün/blau), eigene Kategorien, Zähler mit rotem Punkt bei Überfälligem |
| Deadline | Datum + optionale Uhrzeit, Schnellwahl (Heute, Morgen, Wochenende, nächste Woche, in 1 Monat) |
| Priorität | Dringend (rot), Hoch (orange), Mittel (gelb), Niedrig (grau): farbiger Rand und Haken-Kreis |
| Kategorien | Frei anlegen, umbenennen, einfärben und löschen (Einstellungen), Filter-Chips über der Liste |
| Farbliche Hervorhebung | Überfällig = rote Karte, Heute = orange, Morgen = gelb, Kategorie-Farbe, Prioritäts-Farbe |
| Aufwand | 5 Min bis 1 Tag oder frei in Minuten. Summe je Gruppe und gesamt, Filter „≤ 15 Min“ für schnelle Aufgaben |
| Erinnerung | Zur Deadline, 15 Min / 1 Std / 3 Std / 1 Tag vorher oder eigener Zeitpunkt |
| Benachrichtigung | Kommt auch bei geschlossener App und nach einem Neustart, mit Knöpfen „Erledigt“ und „1 Std später“ |
| Wiederholung | Täglich, werktags, wöchentlich, alle 2 Wochen, monatlich, jährlich: beim Erledigen entsteht die nächste Aufgabe |
| Außerdem | Unteraufgaben, Notizen, Suche, Sortierung (Fälligkeit/Priorität/Aufwand/Kategorie), Rückgängig, Hell/Dunkel, Backup als Datei |

## Aufbau

```
todo-app/
├── web/        Oberfläche (index.html, app.css, app.js), läuft auch im Browser als Vorschau
└── android/    Android-Projekt: WebView + AlarmManager-Erinnerungen (Java, ohne Zusatzbibliotheken)
```

- Die Aufgaben liegen nur auf dem Gerät (WebView-Speicher). Über **Einstellungen → Backup speichern**
  lässt sich eine JSON-Datei sichern und später wiederherstellen.
- Erinnerungen plant `Reminders.java` mit `setExactAndAllowWhileIdle`. Nach einem Neustart plant
  `BootReceiver` sie neu ein, verpasste Erinnerungen kommen kurz nach dem Hochfahren.

## Selbst bauen

Mit Android Studio den Ordner `todo-app/android` öffnen, oder:

```bash
cd todo-app/android
./gradlew assembleRelease     # → app/build/outputs/apk/release/app-release.apk
```

Die APK wird mit `keystore/aufgaben.jks` signiert (Passwort `aufgaben`). Der Schlüssel liegt bewusst im
Repository, damit jede neue Version, egal wo gebaut, als Update über die alte passt. Er schützt also nicht
vor Nachbauten. Wer das nicht möchte, ersetzt ihn durch einen eigenen Schlüssel als GitHub-Secret. Dann muss
die App einmal neu installiert werden (vorher Backup speichern).
