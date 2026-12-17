# Hauszentrale

Eigener Startbildschirm (Launcher) für Google TV, mit dem Zustand des eigenen Zuhauses: Proxmox, Synology, Wetter, Uhr.
Läuft auch auf Android-Handys und -Tablets (dort ohne App-Leiste).

## Funktionen (v0.1)

- Startbildschirm mit Lieblings-Apps, analoger Uhr im Stil einer Bahnhofsuhr und ausführlichem Wetter (Open-Meteo)
- Proxmox: CPU, RAM, VMs und Container, Speicher; VMs starten, herunterfahren, neu starten, hart stoppen (mit Rückfrage)
- Synology: Volumes, Disks, Hyper Backup
- Warnungen (VM gestoppt, Speicher voll, Backup fehlgeschlagen …) als Einblendung über laufenden Apps auf dem TV oder als Mitteilung auf dem Handy
- Home-Taste der Fernbedienung öffnet die Hauszentrale (Bedienungshilfe)
- Aktualisierung über GitHub-Releases direkt in der App

Geplant: Wischroboter Eufy X10 Pro Omni (v0.2), Fritzbox mit externer IP (v0.3).

## Installation auf Google TV

APK aus dem neusten [Release](https://github.com/rolfwalker71-commits/hauszentrale/releases/latest) installieren, dann per ADB:

```sh
P=ch.rolfwalker.hauszentrale
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell appops set $P GET_USAGE_STATS allow
adb shell settings put secure enabled_accessibility_services $P/$P.system.HomeButtonService
adb shell settings put secure accessibility_enabled 1
```

Zugangsdaten (Proxmox-Token, Synology-Passwort) werden nur in der App eingetragen und dort verschlüsselt im Android Keystore abgelegt.

## Bauen

```sh
sh scripts/build-apk.sh                       # signierte APK nach apk/
sh scripts/release.sh 2026121701 "Notizen"    # Release auf GitHub
```

Signierschlüssel (`keystore.properties`, `*.jks`) liegen nur lokal und werden nie eingecheckt.
