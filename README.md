# Tern (formerly Bastion)

Android browser on the Chromium engine (Android System WebView).

## Build (Linux)
Needs: JDK 17+, aapt, dalvik-exchange (dx), zipalign, apksigner (Ubuntu: `apt install aapt dalvik-exchange zipalign apksigner`)
and an API 34 `android.jar` at `dl/sdk34/android.jar` (from the Android SDK `platforms/android-34`).

    ./build.sh        # -> out/Bastion.apk

## Signing key
`keystore/bastion.jks` (alias `bastion`, password `bastion-release`) signed v1.0.
Keep it: Android only installs updates signed with the same key.
Change the password before publishing anywhere.

## Layout
- `app/src/.../MainActivity.java` — tabs, WebViews, Shield hooks, fold/tabletop posture, PiP, fullscreen, downloads
- `Panels.java` — all UI: bars, sidebar, Spaces, home, Command Bar, Shield panel, settings, library, extensions, Boosts, reader + Listen, Peek, tabletop controls
- `Shield.java` — ad/tracker blocking (StevenBlack hosts + EasyList ad servers), cosmetic and cookie-banner CSS
- `Ext.java` — Chrome extension packages: install from Chrome Web Store / .crx / .zip, per-extension origin (https://<id>.bastion-ext.invalid), content scripts
- `ExtRuntime.java` + `assets/ext_api.js` — extension runtime: background pages & service workers, pop-ups, options, side panels, offscreen documents, messaging & ports, tabs/scripting/storage/alarms/action/contextMenus/cookies/downloads/webNavigation, CORS-free fetch
- `Dnr.java` — declarativeNetRequest engine (block, allow, allowAllRequests, upgradeScheme, redirect)
- `Store.java` — persisted state
- `Features.java` — 1.6: tab overview grid, keyboard shortcuts, developer tools (Eruda, MIT) + view source, user scripts (GM_* API), EasyList element hiding, YouTube ad skipping, blob/data downloads + progress, screenshots, QR codes (Nayuki QR generator, MIT), install site as app, launcher shortcuts, clipboard link, most visited, home photo background, full-screen browsing, clear on exit
- `WebAppActivity.java` — installed sites running in their own window
