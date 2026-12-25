# Hauszentrale (Android, Kotlin/Compose)

- Launcher für Google TV (Strong-Box, Android 14, armeabi-v7a, 1920×1080 @ 320 dpi = 960×540 dp, wenig RAM: keine Blur-Effekte) plus Handy/Tablet-Ansicht.
- Bauen: Java 21 (`export JAVA_HOME=$(/usr/libexec/java_home -v 21)`), `./gradlew assembleDebug`; Release über `scripts/release.sh <yyyymmddNN> "Notizen"` (APK `apk/Hauszentrale-<Version>-<Code>.apk`, Release mit `icon.png` im öffentlichen Repo rolfwalker71-commits/hauszentrale).
- Box per ADB: `adb connect 192.168.5.29:5555` (Mac: falls „No route to host“, `adb kill-server; adb nodaemon server` im Hintergrund).
- Secrets nie im Code, Chat oder Repo: Eingabe in der App, Speicherung AES/GCM im Android Keystore (`data/Secrets.kt`). LAN-Zertifikate per SHA-256-Pinning nach Rückfrage.
- Proxmox 192.168.5.101:8006 (API-Token), Synology https://192.168.5.5:5501 (DSM API), Wetter Altdorf UR (Open-Meteo).
- Fokus auf TV: oranger Ring (`ui/Components.kt` Focusable), Knöpfe werden orange.
- Schweizer Rechtschreibung (kein ß), Datum dd.mm.yyyy, Zeit hh:mm.
- **Fokus-Ring nie abschneiden (jede neue Ansicht):** Scroll-Bereiche (`verticalScroll`/`horizontalScroll`/`LazyColumn`/`LazyRow`) clippen den Inhalt. Darum immer Innenabstand *nach* dem Scroll-Modifier (`.verticalScroll(..).padding(horizontal = 6–8.dp, vertical = 8–10.dp)` bzw. `contentPadding`), damit Zoom und oranger Ring der äussersten Elemente ganz sichtbar bleiben. Vor dem Release auf der Box mit Fokus auf dem obersten Element prüfen.
- Einkaufsliste (Poschte!): Seite mit «Offen», «Zuletzt gekauft» (aus `/api/sync`, höchstens 50 Käufe je Liste) und «Hinzufügen». Artikelkatalog kommt vom Poschte!-Server (`/js/katalog.js`, `home/ShopCatalog.kt`), nicht kopieren. Zurücknehmen geht nur bei Artikeln, die dieses Gerät seit dem Start selbst gesetzt hat. Testen nur gegen einen lokalen Poschte!-Server (Debug-Build erlaubt `http://10.0.2.2`), nie auf der echten Liste.
- NHL (Nashville Predators, `home/Nhl.kt`): inoffizielle Schnittstelle api-web.nhle.com ohne Schlüssel, Logos von ESPN. Zum Testen liest der Debug-Build Antworten aus `<externer App-Ordner>/nhl/<Pfad mit _>.json`; `--ez debugHub true` schreibt die Hub-Bilder als PNG dorthin.
