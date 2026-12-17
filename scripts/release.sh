#!/bin/sh
# Builds the signed APK, commits and tags the version and publishes APK + icon.png as a GitHub release
# in the public repository rolfwalker71-commits/hauszentrale (the app's updater reads it there).
#   sh scripts/release.sh 2026121701 "Was ist neu …"
set -e
cd "$(dirname "$0")/.."
CODE="$1"; NOTES="${2:-}"
[ -n "$CODE" ] || { echo "Aufruf: sh scripts/release.sh <versionCode yyyymmddNN> [\"Notizen\"]"; exit 1; }
REPO=rolfwalker71-commits/hauszentrale

sh scripts/build-apk.sh "$CODE"
NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
TAG="v$NAME-$CODE"
APK="apk/Hauszentrale-$NAME-$CODE.apk"
python3 scripts/icon-png.py

git add -A
git diff --cached --quiet || git commit -m "Release $NAME ($CODE)"
git tag -a "$TAG" -m "Hauszentrale $NAME ($CODE)"
git push origin HEAD "$TAG"

[ -n "$NOTES" ] || NOTES="Hauszentrale $NAME, Build $CODE. Installation: APK herunterladen und öffnen. Bestehende Installationen aktualisieren sich in der App unter Einstellungen → Aktualisierung."
gh release create "$TAG" "$APK" icon.png -R "$REPO" --title "Hauszentrale $NAME ($CODE)" --notes "$NOTES"
echo "Release $TAG veröffentlicht."
