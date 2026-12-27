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

Einstellungen → Geräte & Dienste → Integration hinzufügen → «Hauszentrale». Später ändern: dort ⋮ → «Neu konfigurieren», danach «Schichtplan», «Hockey» oder die übrigen Quellen wählen.

Link und Anmeldungen speichert Home Assistant unverschlüsselt in seiner eigenen Konfiguration (und damit auch in Backups). Die Hockey-PIN wird nicht gespeichert.

## Dashboard

Die Integration bringt eigene Karten und ein fertiges Dashboard mit, weitere Karten aus HACS braucht es nicht. Einrichten: [`dashboard.yaml`](dashboard.yaml) in den Raw-Konfigurationseditor eines neuen Dashboards kopieren. Es zeigt nur, was eingerichtet ist, und passt sich Handy, Tablet und Dunkelmodus an.

Einzelne Karten für eigene Dashboards (auch in der Kartenauswahl unter «Hauszentrale»):

| Karte | Inhalt | Optionen |
|---|---|---|
| `custom:hauszentrale-panorama` | Uhr, Wetter, Pässe, aktuelle Hinweise | `weather` |
| `custom:hauszentrale-abfuhr` | nächste Abfuhr und weitere Termine | `rows` |
| `custom:hauszentrale-schicht` | heute, morgen und die Woche | `title` |
| `custom:hauszentrale-warnungen` | MeteoSchweiz und Alertswiss | |
| `custom:hauszentrale-abfahrten` | eine Haltestelle | `entity`, `rows` |
| `custom:hauszentrale-hockey` | Spiel, Rang, Tabelle, nächste Spiele | `games` |
| `custom:hauszentrale-lampen` | alle Lampen schalten und dimmen | `entities` |
| `custom:hauszentrale-termine` | alle Kalender zusammen | `entities`, `days`, `rows` |
| `custom:hauszentrale-handys` | Personen und Akkus der Handys | |
| `custom:hauszentrale-proxmox` | Server, Speicher, VMs und Container | |
| `custom:hauszentrale-synology` | Auslastung, Volumes, Platten, Updates | |
| `custom:hauszentrale-internet` | FRITZ!Box: Durchsatz und Verbindung | |

Lampen, Termine, Handys, Proxmox, Synology und Internet kommen aus den Integrationen von Home Assistant selbst (Proxmox VE, Synology DSM, FRITZ!Box Tools, CalDAV usw.) und erscheinen, sobald diese eingerichtet sind. Karten weglassen: `hide: [handys, internet]` unter `strategy`.
