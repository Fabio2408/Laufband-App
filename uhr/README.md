# HG6 Puls (Uhr-App)

Wear-OS-App für die Galaxy Watch: liest den Puls und sendet ihn wie ein Bluetooth-Brustgurt
(Heart Rate Service 0x180D). Die Laufband-App verbindet sich damit wie mit jedem Pulsgurt.

- Läuft als Vordergrunddienst mit Wake-Lock, damit die Uhr nicht einschläft.
- Sendet einmal pro Sekunde; ohne Hautkontakt sendet sie 0, damit die Verbindung bleibt.
- Baut Bluetooth neu auf, wenn es aus- und wieder eingeschaltet wurde.

## Download

Unter https://github.com/Fabio2408/Laufband-App/releases die neueste Version „HG6 Puls für die Uhr“ wählen
(Tag `uhr-<Nummer>`, Datei `hg6-puls.apk`).

GitHub baut die APK bei jeder Änderung in `uhr/` neu (`.github/workflows/uhr.yml`).
Signiert wird mit einem festen Schlüssel aus dem Actions-Secret `UHR_KEYSTORE` (Base64 einer PKCS12-Datei),
damit Updates ohne Deinstallation gehen. Fehlt das Secret, entsteht nur ein Testbau ohne Download.

## Installation ohne PC

1. Uhr: Einstellungen → Info zur Uhr → Software → mehrmals auf „Softwareversion“ tippen.
2. Uhr: Entwickleroptionen → ADB-Debugging und Wireless-Debugging einschalten.
3. Handy und Uhr ins selbe WLAN.
4. Handy: „Bugjaeger Mobile ADB“ installieren, APK herunterladen, mit der Uhr koppeln
   (Wireless-Debugging → Neues Gerät koppeln) und die APK installieren.
