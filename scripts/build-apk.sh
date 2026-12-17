#!/bin/sh
# Builds the signed release APK into apk/ (Hauszentrale-<Version>-<Build>.apk).
#   sh scripts/build-apk.sh              → uses versionCode from app/build.gradle.kts
#   sh scripts/build-apk.sh 2026121602   → sets versionCode first
set -e
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"

if [ -n "$1" ]; then
  sed -i '' "s/versionCode = [0-9]*/versionCode = $1/" app/build.gradle.kts
fi
[ -f keystore.properties ] || { echo "keystore.properties fehlt (Signierschlüssel)"; exit 1; }

./gradlew --console=plain -q assembleRelease

NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
mkdir -p apk && rm -f apk/*.apk
OUT="apk/Hauszentrale-$NAME-$CODE.apk"
cp app/build/outputs/apk/release/app-release.apk "$OUT"
echo "APK: $(pwd)/$OUT ($(du -h "$OUT" | cut -f1))"
