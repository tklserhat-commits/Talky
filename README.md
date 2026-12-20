# Talky

Einfache Chat-App für Android (Kotlin + Jetpack Compose).

## APK
Jeder Push baut die APK per GitHub Actions. Download unter **Releases → latest → Talky.apk**
(oder in Termux: `gh release download latest -p Talky.apk --clobber`).

## Chatten mit anderen
Ohne Server läuft Talky im Offline-Modus (Nachrichten bleiben nur auf dem Handy).
Für echten Chat den Server starten (z. B. in Termux, Node.js nötig: `pkg install nodejs`):

    node server/server.js

Dann in der App oben rechts **Einstellungen** öffnen und die Adresse eintragen,
z. B. `192.168.0.5:3000` (IP des Handys/Rechners im selben WLAN, in Termux mit `ifconfig` herausfinden).
Für Chat über das Internet den Server auf einem Host mit öffentlicher Adresse laufen lassen.

## Passwort (ab 0.2)
Server mit Passwort starten:

    PASSWORD=meinpasswort node server/server.js

Das gleiche Passwort in der App unter Einstellungen eintragen.
Hinweis: Ohne https wird das Passwort unverschlüsselt übertragen (im Heimnetz okay).

## Server suchen (ab 0.2)
Einstellungen → "Server im WLAN suchen" findet einen laufenden Talky-Server (Port 3000) automatisch.

## Benachrichtigungen (ab 0.3)
Solange ein Server und ein Name eingetragen sind, läuft ein kleiner Hintergrunddienst
(Dauer-Benachrichtigung "Wartet auf neue Nachrichten") und meldet neue Nachrichten, wenn die App zu ist.
Beim ersten Start fragt Android nach der Erlaubnis für Benachrichtigungen.
Falls Android den Dienst beendet: Akku-Optimierung für Talky ausschalten.
