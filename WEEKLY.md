# Weekly Tern update (for the scheduled task)

1. Clone `dlegion98/tern`. Never commit `keystore/bastion.jks` (it's in .gitignore); `keystore/bastion.jks.enc` is the key, unlocked with `TERN_KEY`.
2. Install build tools if missing: `apt-get install -y aapt dalvik-exchange zipalign apksigner`.
3. Make the week's improvements. Bump versionCode/versionName in `build.sh` and `app/AndroidManifest.xml`, and the What's new items in `Panels.whatsNew`.
4. `TERN_KEY=… ./build.sh` must pass. Write `release-notes.txt` (one line per change).
5. Commit to `main` and push. Then `TERN_KEY=… ./release.sh` publishes the update branch the app reads.
