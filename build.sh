#!/usr/bin/env bash
# Builds Bastion without Gradle: aapt -> javac -> dx -> zipalign -> apksigner
set -euo pipefail
cd "$(dirname "$0")"
SDK=dl/sdk34/android.jar
# the Android 14 platform library to compile against (only fetched once)
if [ ! -f "$SDK" ]; then
  mkdir -p dl/sdk34
  curl -sSfL -o "$SDK" https://raw.githubusercontent.com/Sable/android-platforms/master/android-34/android.jar
fi
# the signing key lives in the repo encrypted; TERN_KEY unlocks it. Updates only install if the key matches.
if [ ! -f keystore/bastion.jks ] && [ -f keystore/bastion.jks.enc ]; then
  : "${TERN_KEY:?set TERN_KEY to unlock keystore/bastion.jks.enc}"
  openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -in keystore/bastion.jks.enc -out keystore/bastion.jks -pass env:TERN_KEY
fi
OUT=out
rm -rf "$OUT" && mkdir -p "$OUT/gen" "$OUT/classes"

aapt package -f -m -M app/AndroidManifest.xml -S app/res -A app/assets -I "$SDK" \
  -J "$OUT/gen" -F "$OUT/bastion.unsigned.apk" --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 90 --version-name 5.6.1

if ! javac --release 8 -proc:none -nowarn -encoding UTF-8 -Xlint:-options -cp "$SDK" -d "$OUT/classes" \
  $(find app/src "$OUT/gen" -name '*.java') > "$OUT/javac.log" 2>&1; then
  grep -v "^Picked up" "$OUT/javac.log"; echo "BUILD FAILED"; exit 1
fi
test -f "$OUT/classes/com/bastion/browser/MainActivity.class"

dalvik-exchange --dex --min-sdk-version=26 --output="$OUT/classes.dex" "$OUT/classes" 2>&1 | grep -v "^Picked up" || true
(cd "$OUT" && aapt add bastion.unsigned.apk classes.dex >/dev/null)
zipalign -f -p 4 "$OUT/bastion.unsigned.apk" "$OUT/bastion.aligned.apk"

if [ ! -f keystore/bastion.jks ]; then
  echo "No signing key: a new one would stop updates installing over the current app. Stopping."; exit 1
fi
apksigner sign --ks keystore/bastion.jks --ks-pass pass:bastion-release --ks-key-alias bastion \
  --out "$OUT/Bastion.apk" "$OUT/bastion.aligned.apk"
apksigner verify "$OUT/Bastion.apk" && ls -la "$OUT/Bastion.apk"
