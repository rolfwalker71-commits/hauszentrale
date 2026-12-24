# Hauszentrale für Home Assistant

Zeigt in Home Assistant dieselben Daten wie die Hauszentrale-App. Home Assistant holt sie selbst bei der Quelle, die App muss dafür nicht laufen.

| Modul | Einträge |
|---|---|
| Abfuhr (ZAKU, Kanton Uri) | Kalender, nächster Termin, Abfuhr morgen |
| Unwetter (MeteoSchweiz) | Warnstufe, Warnung ab Stufe 3 |
| Alertswiss | Meldung für die gewählten Kantone |
| Pässe (TCS) | Gotthard, Furka, Susten, Klausen, Oberalp |
| Abfahrten (transport.opendata.ch) | nächste Abfahrt und Liste je Haltestelle |
| Schichtplan (Schichtklar) | Kalender, Schicht heute und morgen |
| Hockey (eigene Hockey-App) | Spiel, Spielstand, nächstes Spiel, Rang, Punkte |

## Installieren

**Mit HACS:** HACS → ⋮ → Benutzerdefinierte Repositories → `https://github.com/rolfwalker71-commits/hauszentrale`, Typ «Integration». Danach «Hauszentrale» herunterladen und Home Assistant neu starten.

**Ohne HACS:** `hauszentrale-homeassistant.zip` vom neusten Release entpacken, sodass der Ordner `/config/custom_components/hauszentrale` entsteht, und Home Assistant neu starten.

## Einrichten

Einstellungen → Geräte & Dienste → Integration hinzufügen → «Hauszentrale». Später ändern: dort ⋮ → «Neu konfigurieren».

Link und Anmeldungen speichert Home Assistant unverschlüsselt in seiner eigenen Konfiguration (und damit auch in Backups). Die Hockey-PIN wird nicht gespeichert.

Ein fertiges Dashboard steht in [`dashboard.yaml`](dashboard.yaml).
