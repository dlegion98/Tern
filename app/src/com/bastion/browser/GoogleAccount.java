package com.bastion.browser;

import android.accounts.AccountManager;
import android.accounts.AccountManagerCallback;
import android.accounts.AccountManagerFuture;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sign in with a Google account on the phone, and "Tern Sync": favourites, bookmarks, history, Spaces,
 * site settings, Boosts, extensions and open tabs, kept in the user's own Google Drive app-data folder.
 */
final class GoogleAccount {
    static final String TYPE = "com.google";
    static final String SCOPE = "oauth2:https://www.googleapis.com/auth/drive.appdata";
    static final String FILE = "bastion-sync.json";

    final MainActivity a;
    final SharedPreferences p;
    String email, lastError, deviceId;
    long lastSync;
    boolean needsSetup, busy;
    JSONObject devices = new JSONObject();          // other devices' open tabs, from the last sync
    JSONArray remoteExtensions = new JSONArray();   // extensions installed on other devices

    GoogleAccount(MainActivity a) {
        this.a = a;
        p = a.getSharedPreferences("account", 0);
        email = p.getString("email", null);
        lastSync = p.getLong("lastSync", 0);
        deviceId = p.getString("device", null);
        if (deviceId == null) { deviceId = UUID.randomUUID().toString(); p.edit().putString("device", deviceId).apply(); }
        try { devices = new JSONObject(p.getString("devices", "{}")); } catch (Exception ignored) {}
        try { remoteExtensions = new JSONArray(p.getString("remoteExt", "[]")); } catch (Exception ignored) {}
    }

    boolean signedIn() { return email != null; }

    void choose() {
        Intent i = AccountManager.newChooseAccountIntent(null, null, new String[]{TYPE}, null, null, null, null);
        a.suppressLock = true;
        a.startActivityForResult(i, MainActivity.REQ_ACCOUNT);
    }

    void onChosen(Intent data) {
        String name = data == null ? null : data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
        if (name == null) return;
        email = name;
        needsSetup = false;
        lastError = null;
        p.edit().putString("email", email).apply();
        a.toast("Signed in as " + email);
        sync(true);
        a.panels.onAccountChanged();
    }

    void signOut() {
        if (email != null) {
            try {
                AccountManager am = AccountManager.get(a);
                String tok = p.getString("token", null);
                if (tok != null) am.invalidateAuthToken(TYPE, tok);
            } catch (Exception ignored) {}
        }
        email = null;
        lastSync = 0;
        devices = new JSONObject();
        remoteExtensions = new JSONArray();
        p.edit().remove("email").remove("lastSync").remove("token").remove("devices").remove("remoteExt").apply();
        a.panels.onAccountChanged();
    }

    /** The URL that signs the user into Google websites (Gmail, YouTube…) inside Bastion. */
    String webSignInUrl() {
        return "https://accounts.google.com/AccountChooser?Email=" + android.net.Uri.encode(email == null ? "" : email)
                + "&continue=" + android.net.Uri.encode("https://myaccount.google.com/");
    }

    /** SHA-1 of the app's signing certificate, needed for the one-time Google Cloud setup. */
    String sha1() {
        try {
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                sigs = pi.signingInfo.getApkContentsSigners();
            } else {
                sigs = a.getPackageManager().getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
            }
            byte[] d = MessageDigest.getInstance("SHA-1").digest(sigs[0].toByteArray());
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < d.length; i++) { if (i > 0) b.append(':'); b.append(String.format("%02X", d[i])); }
            return b.toString();
        } catch (Exception e) {
            return "unknown";
        }
    }

    /** "Send to your devices": queued and delivered on the next sync. */
    void send(String toDevice, String url, String title) {
        try {
            JSONArray out = new JSONArray(p.getString("outbox", "[]"));
            out.put(new JSONObject().put("to", toDevice).put("url", url).put("title", title)
                    .put("from", Build.MANUFACTURER + " " + Build.MODEL).put("t", System.currentTimeMillis()));
            p.edit().putString("outbox", out.toString()).apply();
            a.toast("Sending…");
            sync(true);
        } catch (Exception ignored) {}
    }

    private JSONArray received = new JSONArray();
    private int sentCount;

    void maybeSync() {
        if (signedIn() && !needsSetup && System.currentTimeMillis() - lastSync > 120000) sync(false);
    }

    /** Fetches a Drive token (asking for consent if needed) and runs a sync. */
    void sync(final boolean interactive) {
        if (!signedIn() || busy) return;
        busy = true;
        final AccountManager am = AccountManager.get(a);
        android.accounts.Account acc = new android.accounts.Account(email, TYPE);
        AccountManagerCallback<Bundle> cb = new AccountManagerCallback<Bundle>() {
            public void run(AccountManagerFuture<Bundle> f) {
                try {
                    Bundle b = f.getResult();
                    if (b.containsKey(AccountManager.KEY_INTENT) && !interactive) {
                        busy = false;
                        lastError = "Tap Sync now to finish signing in";
                        a.panels.onAccountChanged();
                        return;
                    }
                    String token = b.getString(AccountManager.KEY_AUTHTOKEN);
                    if (token == null) { fail("Google didn't return access for sync", false); return; }
                    p.edit().putString("token", token).apply();
                    runSync(token, am, true);
                } catch (Exception e) {
                    String m = String.valueOf(e.getMessage());
                    String k = m.toLowerCase(java.util.Locale.ROOT).replace("_", "");
                    boolean setup = k.contains("unregistered") || k.contains("invalidclient") || k.contains("invalidaudience")
                            || k.contains("badauthentication") || k.contains("servicedisabled") || k.contains("apiconsole");
                    fail(setup ? "Sync needs a one-time Google Cloud setup" : "Couldn't sign in: " + m, setup);
                    if (setup && interactive) a.panels.syncSetup();
                }
            }
        };
        if (interactive) am.getAuthToken(acc, SCOPE, null, a, cb, a.ui);
        else am.getAuthToken(acc, SCOPE, null, false, cb, a.ui);
    }

    private void fail(String msg, boolean setup) {
        busy = false;
        lastError = msg;
        needsSetup = setup;
        a.panels.onAccountChanged();
    }

    private void runSync(final String token, final AccountManager am, final boolean retry) {
        final JSONObject local = snapshot();
        new Thread(new Runnable() {
            public void run() {
                try {
                    String[] found = find(token);
                    JSONObject remote = found == null ? new JSONObject() : new JSONObject(download(token, found[0]));
                    final JSONObject merged = merge(remote, local);
                    final String fileId = found == null ? null : found[0];
                    a.ui.post(new Runnable() {
                        public void run() {
                            apply(merged);
                            new Thread(new Runnable() {
                                public void run() {
                                    try {
                                        upload(token, fileId, merged.toString());
                                        a.ui.post(new Runnable() {
                                            public void run() {
                                                busy = false;
                                                lastError = null;
                                                needsSetup = false;
                                                lastSync = System.currentTimeMillis();
                                                if (sentCount > 0) {
                                                    try {
                                                        JSONArray ob = new JSONArray(p.getString("outbox", "[]")), keep = new JSONArray();
                                                        for (int i = sentCount; i < ob.length(); i++) keep.put(ob.get(i));
                                                        p.edit().putString("outbox", keep.toString()).apply();
                                                    } catch (Exception ignored) {}
                                                    a.toast("Sent");
                                                    sentCount = 0;
                                                }
                                                p.edit().putLong("lastSync", lastSync).apply();
                                                a.panels.onAccountChanged();
                                                a.refreshChrome();
                                            }
                                        });
                                    } catch (Exception e) { post(e, token, am, retry); }
                                }
                            }).start();
                        }
                    });
                } catch (Exception e) {
                    post(e, token, am, retry);
                }
            }
        }).start();
    }

    private void post(final Exception e, final String token, final AccountManager am, final boolean retry) {
        a.ui.post(new Runnable() {
            public void run() {
                String m = String.valueOf(e.getMessage());
                if (m.startsWith("401") && retry) {
                    am.invalidateAuthToken(TYPE, token);
                    busy = false;
                    sync(false);
                    return;
                }
                boolean setup = m.startsWith("403") && (m.contains("accessNotConfigured") || m.contains("SERVICE_DISABLED") || m.contains("has not been used"));
                fail(setup ? "Turn on the Google Drive API in your Cloud project" : "Sync failed: " + (m.length() > 120 ? m.substring(0, 120) : m), setup);
            }
        });
    }

    // ------------------------------------------------------------------ Drive

    private static String http(String method, String url, String token, String contentType, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        if (method.equals("PATCH")) {
            c.setRequestMethod("POST");
            c.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        } else c.setRequestMethod(method);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", contentType);
            OutputStream o = c.getOutputStream();
            o.write(body.getBytes("UTF-8"));
            o.close();
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String res = in == null ? "" : new String(Ext.readAll(in), "UTF-8");
        if (code >= 400) throw new Exception(code + " " + res);
        return res;
    }

    private static String[] find(String token) throws Exception {
        String q = android.net.Uri.encode("name='" + FILE + "'");
        JSONObject r = new JSONObject(http("GET", "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&fields=files(id,modifiedTime)&q=" + q, token, null, null));
        JSONArray files = r.optJSONArray("files");
        if (files == null || files.length() == 0) return null;
        return new String[]{files.getJSONObject(0).getString("id")};
    }

    private static String download(String token, String id) throws Exception {
        return http("GET", "https://www.googleapis.com/drive/v3/files/" + id + "?alt=media", token, null, null);
    }

    private static void upload(String token, String id, String json) throws Exception {
        if (id != null) {
            http("PATCH", "https://www.googleapis.com/upload/drive/v3/files/" + id + "?uploadType=media", token, "application/json", json);
            return;
        }
        String boundary = "bastion" + System.nanoTime();
        String meta = new JSONObject().put("name", FILE).put("parents", new JSONArray().put("appDataFolder")).toString();
        String body = "--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" + meta + "\r\n--" + boundary
                + "\r\nContent-Type: application/json\r\n\r\n" + json + "\r\n--" + boundary + "--";
        http("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart", token, "multipart/related; boundary=" + boundary, body);
    }

    // ------------------------------------------------------------------ data

    private static JSONArray items(List<Store.Item> l, int max) throws Exception {
        JSONArray a = new JSONArray();
        for (int i = 0; i < Math.min(max, l.size()); i++) {
            Store.Item it = l.get(i);
            a.put(new JSONObject().put("title", it.title).put("url", it.url).put("t", it.time));
        }
        return a;
    }

    /** Everything this device contributes to sync. */
    JSONObject snapshot() {
        JSONObject o = new JSONObject();
        try {
            Store s = a.store;
            JSONArray spaces = new JSONArray(), tabs = new JSONArray();
            for (Store.Space sp : s.spaces) {
                if (sp.isPrivate) continue;
                JSONArray favs = new JSONArray();
                for (Store.Fav f : sp.favs) favs.put(new JSONObject().put("title", f.title).put("url", f.url));
                spaces.put(new JSONObject().put("name", sp.name).put("color", sp.color).put("favs", favs));
                for (Store.Tab t : sp.tabs) if (!Store.HOME.equals(t.url) && !t.url.startsWith("file:"))
                    tabs.put(new JSONObject().put("title", Ui.prettyName(t.title, t.url)).put("url", t.url).put("space", sp.name).put("t", t.lastActive));
            }
            JSONArray exts = new JSONArray();
            for (Ext.Extension e : a.ext.list) if (e.id.matches("[a-p]{32}")) exts.put(new JSONObject().put("id", e.id).put("name", e.name));
            JSONArray allow = new JSONArray();
            for (String h : s.shieldAllow) allow.put(h);
            o.put("spaces", spaces).put("history", items(s.history, 1000)).put("bookmarks", items(s.bookmarks, 5000))
                    .put("boosts", s.boosts).put("sites", s.sites).put("allow", allow).put("extensions", exts)
                    .put("device", new JSONObject().put("name", Build.MANUFACTURER + " " + Build.MODEL).put("t", System.currentTimeMillis()).put("tabs", tabs));
        } catch (Exception ignored) {}
        return o;
    }

    private static JSONArray unionItems(JSONArray a, JSONArray b, int max) throws Exception {
        Map<String, JSONObject> m = new HashMap<>();
        JSONArray[] both = {a, b};
        for (JSONArray arr : both) if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            JSONObject old = m.get(o.optString("url"));
            if (old == null || o.optLong("t") > old.optLong("t")) m.put(o.optString("url"), o);
        }
        List<JSONObject> l = new java.util.ArrayList<>(m.values());
        java.util.Collections.sort(l, new java.util.Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) { return Long.compare(y.optLong("t"), x.optLong("t")); }
        });
        JSONArray out = new JSONArray();
        for (int i = 0; i < Math.min(max, l.size()); i++) out.put(l.get(i));
        return out;
    }

    private static JSONObject unionKeys(JSONObject remote, JSONObject local) throws Exception {
        JSONObject out = remote == null ? new JSONObject() : new JSONObject(remote.toString());
        if (local != null) { Iterator<String> it = local.keys(); while (it.hasNext()) { String k = it.next(); out.put(k, local.get(k)); } }
        return out;
    }

    /** Combines what's in Drive with this device: lists are merged, nothing is lost. */
    JSONObject merge(JSONObject r, JSONObject l) throws Exception {
        JSONObject m = new JSONObject().put("version", 1).put("updated", System.currentTimeMillis());
        m.put("history", unionItems(r.optJSONArray("history"), l.optJSONArray("history"), 1500));
        m.put("bookmarks", unionItems(r.optJSONArray("bookmarks"), l.optJSONArray("bookmarks"), 5000));
        m.put("boosts", unionKeys(r.optJSONObject("boosts"), l.optJSONObject("boosts")));
        m.put("sites", unionKeys(r.optJSONObject("sites"), l.optJSONObject("sites")));
        JSONArray allow = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        JSONArray[] al = {r.optJSONArray("allow"), l.optJSONArray("allow")};
        for (JSONArray x : al) if (x != null) for (int i = 0; i < x.length(); i++) if (seen.add(x.getString(i))) allow.put(x.getString(i));
        m.put("allow", allow);
        // Spaces & favourites: union by Space name, then by URL
        Map<String, JSONObject> spaces = new java.util.LinkedHashMap<>();
        JSONArray[] sp = {r.optJSONArray("spaces"), l.optJSONArray("spaces")};
        for (JSONArray x : sp) if (x != null) for (int i = 0; i < x.length(); i++) {
            JSONObject s = x.getJSONObject(i);
            JSONObject have = spaces.get(s.optString("name"));
            if (have == null) { spaces.put(s.optString("name"), new JSONObject(s.toString())); continue; }
            JSONArray hf = have.getJSONArray("favs");
            java.util.Set<String> urls = new java.util.HashSet<>();
            for (int k = 0; k < hf.length(); k++) urls.add(hf.getJSONObject(k).optString("url"));
            JSONArray nf = s.optJSONArray("favs");
            if (nf != null) for (int k = 0; k < nf.length(); k++) if (urls.add(nf.getJSONObject(k).optString("url"))) hf.put(nf.getJSONObject(k));
        }
        JSONArray spOut = new JSONArray();
        for (JSONObject s : spaces.values()) spOut.put(s);
        m.put("spaces", spOut);
        // extensions
        Map<String, JSONObject> ex = new java.util.LinkedHashMap<>();
        JSONArray[] ea = {r.optJSONArray("extensions"), l.optJSONArray("extensions")};
        for (JSONArray x : ea) if (x != null) for (int i = 0; i < x.length(); i++) ex.put(x.getJSONObject(i).optString("id"), x.getJSONObject(i));
        JSONArray exOut = new JSONArray();
        for (JSONObject e : ex.values()) exOut.put(e);
        m.put("extensions", exOut);
        // devices: replace ours, drop ones not seen for 60 days
        JSONObject devs = r.optJSONObject("devices") == null ? new JSONObject() : r.optJSONObject("devices");
        JSONObject outDevs = new JSONObject();
        long cutoff = System.currentTimeMillis() - 60L * 86400000L;
        Iterator<String> it = devs.keys();
        while (it.hasNext()) {
            String k = it.next();
            JSONObject d = devs.optJSONObject(k);
            if (d != null && !k.equals(deviceId) && d.optLong("t") > cutoff) outDevs.put(k, d);
        }
        outDevs.put(deviceId, l.optJSONObject("device"));
        m.put("devices", outDevs);
        // tabs sent between devices
        JSONObject inbox = r.optJSONObject("inbox") == null ? new JSONObject() : new JSONObject(r.optJSONObject("inbox").toString());
        JSONArray outbox = new JSONArray(p.getString("outbox", "[]"));
        sentCount = outbox.length();
        for (int i = 0; i < outbox.length(); i++) {
            JSONObject sent = outbox.getJSONObject(i);
            JSONArray q = inbox.optJSONArray(sent.optString("to"));
            if (q == null) { q = new JSONArray(); inbox.put(sent.optString("to"), q); }
            q.put(sent);
        }
        received = inbox.optJSONArray(deviceId) == null ? new JSONArray() : inbox.optJSONArray(deviceId);
        inbox.remove(deviceId);
        m.put("inbox", inbox);
        return m;
    }

    /** Brings merged data into this device. */
    void apply(JSONObject m) {
        try {
            Store s = a.store;
            s.history.clear();
            JSONArray h = m.optJSONArray("history");
            if (h != null) for (int i = 0; i < h.length(); i++) {
                JSONObject o = h.getJSONObject(i);
                s.history.add(new Store.Item(o.optString("title"), o.optString("url"), null, o.optLong("t")));
            }
            s.bookmarks.clear();
            JSONArray b = m.optJSONArray("bookmarks");
            if (b != null) for (int i = 0; i < b.length(); i++) {
                JSONObject o = b.getJSONObject(i);
                s.bookmarks.add(new Store.Item(o.optString("title"), o.optString("url"), null, o.optLong("t")));
            }
            s.boosts = m.optJSONObject("boosts") == null ? s.boosts : m.optJSONObject("boosts");
            s.sites = m.optJSONObject("sites") == null ? s.sites : m.optJSONObject("sites");
            JSONArray al = m.optJSONArray("allow");
            if (al != null) for (int i = 0; i < al.length(); i++) s.shieldAllow.add(al.getString(i));
            JSONArray sp = m.optJSONArray("spaces");
            if (sp != null) for (int i = 0; i < sp.length(); i++) {
                JSONObject rs = sp.getJSONObject(i);
                Store.Space local = null;
                for (Store.Space x : s.spaces) if (x.name.equals(rs.optString("name"))) local = x;
                if (local == null) {
                    local = new Store.Space();
                    local.name = rs.optString("name");
                    local.color = rs.optInt("color", Ui.SPACE_COLORS[s.spaces.size() % Ui.SPACE_COLORS.length]);
                    s.newTab(local, Store.HOME);
                    s.spaces.add(s.spaces.size() > 0 && s.spaces.get(s.spaces.size() - 1).isPrivate ? s.spaces.size() - 1 : s.spaces.size(), local);
                }
                java.util.Set<String> have = new java.util.HashSet<>();
                for (Store.Fav f : local.favs) have.add(f.url);
                JSONArray favs = rs.optJSONArray("favs");
                if (favs != null) for (int k = 0; k < favs.length(); k++) {
                    JSONObject f = favs.getJSONObject(k);
                    if (have.add(f.optString("url"))) local.favs.add(new Store.Fav(f.optString("title"), f.optString("url")));
                }
            }
            for (int i = 0; i < received.length(); i++) {
                JSONObject it = received.getJSONObject(i);
                a.openTab(it.optString("url"), true);
                a.toast("Tab from " + it.optString("from") + ": " + it.optString("title"));
            }
            received = new JSONArray();
            devices = m.optJSONObject("devices") == null ? new JSONObject() : new JSONObject(m.optJSONObject("devices").toString());
            devices.remove(deviceId);
            remoteExtensions = new JSONArray();
            JSONArray ex = m.optJSONArray("extensions");
            if (ex != null) for (int i = 0; i < ex.length(); i++) if (a.ext.find(ex.getJSONObject(i).optString("id")) == null) remoteExtensions.put(ex.get(i));
            p.edit().putString("devices", devices.toString()).putString("remoteExt", remoteExtensions.toString()).apply();
            s.save();
        } catch (Exception ignored) {}
    }
}
