#!/usr/bin/env bash
# Publishes the APK in out/ as Tern's in-app update.
#  - builds first (./build.sh)
#  - writes latest.json (versionCode, versionName, apk URL, sha256, notes) and Tern.apk
#  - force-pushes them as the single commit of the "updates" branch (so the repo doesn't grow every week)
# Notes come from release-notes.txt, one line per item.
set -euo pipefail
cd "$(dirname "$0")"
REPO=dlegion98/tern
./build.sh >/dev/null
APK=out/Bastion.apk
VC=$(aapt dump badging "$APK" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p")
VN=$(aapt dump badging "$APK" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p")
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
W=$(mktemp -d)
cp "$APK" "$W/Tern.apk"
python3 - "$VC" "$VN" "$SHA" "$REPO" > "$W/latest.json" <<'PY'
import json, sys, os
vc, vn, sha, repo = sys.argv[1:5]
notes = [l.strip() for l in open("release-notes.txt")] if os.path.exists("release-notes.txt") else []
print(json.dumps({"versionCode": int(vc), "versionName": vn, "sha256": sha,
                  "apk": f"https://raw.githubusercontent.com/{repo}/updates/Tern.apk",
                  "notes": [n for n in notes if n]}, indent=2))
PY
cat > "$W/README.md" <<MD
# Tern updates
Tern $VN, checked by the app itself. Download the APK directly: [Tern.apk](Tern.apk)
MD
REMOTE=$(git remote get-url origin)
( cd "$W" && git init -q -b updates && git add . && git -c user.name="Tern release" -c user.email="noreply@users.noreply.github.com" commit -qm "Tern $VN" \
  && git push -qf "$REMOTE" updates )
rm -rf "$W"
echo "Published Tern $VN ($VC) sha256 $SHA"
