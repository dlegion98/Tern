package com.bastion.browser;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sync between your devices, with no Tern account and no Tern server: everything lives in one encrypted file
 * that you keep in your own cloud storage (Google Drive, OneDrive, Dropbox… any app that shows up in Android's
 * file picker). Each device reads the file, merges it with what it has, and writes it back.
 *
 * Synced: bookmarks, favourites, reading list, history and open tabs (shown as "tabs on your other devices").
 * The file is locked with a passphrase you choose (AES-256-GCM, key from PBKDF2), so the cloud only sees noise.
 */
final class Sync {
    final MainActivity a;
    private SharedPreferences prefs;
    private volatile boolean running;
    private long lastRun;

    Sync(MainActivity a) { this.a = a; }

    SharedPreferences p() { if (prefs == null) prefs = a.getSharedPreferences("sync", 0); return prefs; }

    boolean on() { return !p().getString("uri", "").isEmpty() && !p().getString("pass", "").isEmpty(); }

    boolean want(String what) { return p().getBoolean("do_" + what, true); }

    String deviceId() {
        String id = p().getString("device", "");
        if (id.isEmpty()) { id = java.util.UUID.randomUUID().toString(); p().edit().putString("device", id).apply(); }
        return id;
    }

    String deviceName() {
        String n = p().getString("deviceName", "");
        if (n.isEmpty()) {
            n = Build.MANUFACTURER == null ? Build.MODEL : (Build.MODEL.toLowerCase().startsWith(Build.MANUFACTURER.toLowerCase()) ? Build.MODEL : Build.MANUFACTURER + " " + Build.MODEL);
            if (n.length() > 1) n = Character.toUpperCase(n.charAt(0)) + n.substring(1);
        }
        return n;
    }

    String status() {
        if (!on()) return "Off";
        long t = p().getLong("last", 0);
        String err = p().getString("err", "");
        if (!err.isEmpty()) return "Problem: " + err;
        return t == 0 ? "Not synced yet" : "Synced " + android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS);
    }

    // ------------------------------------------------------------------ setup

    static final int REQ_NEW = 31, REQ_OPEN = 32;

    void startSetup(final boolean newFile) {
        a.panels.prompt(newFile ? "Choose a sync passphrase" : "Passphrase from your other device", "", "At least 8 characters",
                new Panels.TextHandler() {
                    public void done(String text) {
                        if (text.trim().length() < 8) { a.toast("Use at least 8 characters"); return; }
                        p().edit().putString("pending", text.trim()).apply();
                        a.toast(newFile ? "Now choose where to keep the sync file, e.g. a Google Drive folder" : "Now pick the Tern sync file from your other device");
                        Intent i = new Intent(newFile ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType(newFile ? "application/octet-stream" : "*/*");
                        if (newFile) i.putExtra(Intent.EXTRA_TITLE, "Tern sync.tern");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        a.suppressLock = true;
                        a.startActivityForResult(i, newFile ? REQ_NEW : REQ_OPEN);
                    }
                });
    }

    /** The file picker came back. */
    void onPicked(int req, Intent data) {
        if (data == null || data.getData() == null) return;
        Uri u = data.getData();
        try {
            a.getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            a.toast("That location can't be kept for syncing. Try a Google Drive or other cloud folder");
            return;
        }
        p().edit().putString("uri", u.toString()).putString("pass", p().getString("pending", "")).remove("pending")
                .remove("base").remove("err").putLong("last", 0).apply();
        a.toast(req == REQ_NEW ? "Sync is on" : "Sync is on. Bringing in your other device's things…");
        syncNow(true);
    }

    void turnOff() {
        p().edit().remove("uri").remove("pass").remove("base").remove("err").remove("last").apply();
        a.toast("Sync is off on this device. The sync file and your other devices aren't changed");
    }

    // ------------------------------------------------------------------ running

    /** At most every couple of minutes (on open / leaving the app). */
    void auto() {
        if (!on() || running || System.currentTimeMillis() - lastRun < 120000) return;
        syncNow(false);
    }

    void syncNow(final boolean announce) {
        if (!on() || running) return;
        running = true;
        lastRun = System.currentTimeMillis();
        final JSONObject local;
        try { local = snapshot(); } catch (Exception e) { running = false; return; }
        final String uri = p().getString("uri", ""), pass = p().getString("pass", "");
        final String base = p().getString("base", "{}");
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                JSONObject merged = null;
                try {
                    JSONObject remote = read(Uri.parse(uri), pass);
                    merged = merge(local, remote == null ? new JSONObject() : remote, new JSONObject(base));
                    write(Uri.parse(uri), pass, merged);
                } catch (javax.crypto.AEADBadTagException e) {
                    err = "wrong passphrase";
                } catch (SecurityException e) {
                    err = "lost access to the sync file. Set it up again";
                } catch (Exception e) {
                    err = e.getMessage() == null ? "couldn't reach the sync file" : e.getMessage();
                }
                final String fe = err;
                final JSONObject fm = merged;
                a.ui.post(new Runnable() {
                    public void run() {
                        running = false;
                        if (fe != null) {
                            p().edit().putString("err", fe).apply();
                            if (announce) a.toast("Sync: " + fe);
                            return;
                        }
                        try { apply(fm); } catch (Exception ignored) {}
                        p().edit().remove("err").putLong("last", System.currentTimeMillis()).apply();
                        if (announce) a.toast("Synced");
                    }
                });
            }
        }, "tern-sync").start();
    }

    // ------------------------------------------------------------------ data

    private static JSONObject item(String t, String u, long time) throws Exception {
        return new JSONObject().put("t", t == null ? "" : t).put("u", u).put("time", time);
    }

    /** What this device has right now. */
    JSONObject snapshot() throws Exception {
        Store s = a.store;
        JSONObject o = new JSONObject();
        JSONArray bm = new JSONArray(), rd = new JSONArray(), hi = new JSONArray(), fv = new JSONArray(), tabs = new JSONArray();
        snapAt = System.currentTimeMillis();
        if (want("bookmarks")) for (Store.Item it : s.bookmarks) bm.put(item(it.title, it.url, it.time));
        if (want("reading")) for (Store.Item it : s.reading) rd.put(item(it.title, it.url, it.time));
        if (want("history")) { int n = 0; for (Store.Item it : s.history) { if (n++ >= 1500) break; hi.put(item(it.title, it.url, it.time)); } }
        if (want("favs")) for (Store.Space sp : s.spaces) {
            if (sp.isPrivate) continue;
            for (Store.Fav f : sp.favs) fv.put(item(f.title, f.url, 0).put("space", sp.name));
        }
        if (want("tabs")) for (Store.Space sp : s.spaces) {
            if (sp.isPrivate || sp.locked) continue;
            for (Store.Tab t : sp.tabs) if (!Store.HOME.equals(t.url) && t.url.startsWith("http")) tabs.put(item(t.title, t.url, t.lastActive).put("pin", t.pinned).put("space", sp.name));
        }
        // a kind you've turned off isn't sent at all, so it can't delete anything on your other devices
        if (want("bookmarks")) o.put("bookmarks", bm);
        if (want("reading")) o.put("reading", rd);
        if (want("history")) o.put("history", hi);
        if (want("favs")) o.put("favs", fv);
        JSONObject dev = new JSONObject().put(deviceId(), new JSONObject().put("name", deviceName()).put("time", System.currentTimeMillis()).put("tabs", tabs));
        o.put("devices", dev);
        return o;
    }

    private static String key(JSONObject it, boolean withSpace) {
        return (withSpace ? it.optString("space") + "|" : "") + it.optString("u");
    }

    /** Three-way merge of one list: keeps what either side added, drops what either side deleted since last time. */
    private static JSONArray mergeList(JSONArray local, JSONArray remote, JSONArray base, boolean withSpace) throws Exception {
        Set<String> b = new HashSet<>(), l = new HashSet<>(), r = new HashSet<>();
        if (base != null) for (int i = 0; i < base.length(); i++) b.add(base.optString(i));
        LinkedHashMap<String, JSONObject> out = new LinkedHashMap<>();
        for (int i = 0; i < local.length(); i++) { JSONObject it = local.getJSONObject(i); String k = key(it, withSpace); l.add(k); out.put(k, it); }
        for (int i = 0; i < remote.length(); i++) {
            JSONObject it = remote.getJSONObject(i);
            String k = key(it, withSpace);
            r.add(k);
            if (!out.containsKey(k)) out.put(k, it);
        }
        JSONArray res = new JSONArray();
        for (Map.Entry<String, JSONObject> e : out.entrySet()) {
            String k = e.getKey();
            boolean deletedHere = b.contains(k) && !l.contains(k), deletedThere = b.contains(k) && !r.contains(k);
            if (deletedHere || deletedThere) continue;
            res.put(e.getValue());
        }
        return res;
    }

    static JSONObject merge(JSONObject local, JSONObject remote, JSONObject base) throws Exception {
        JSONObject o = new JSONObject();
        for (String k : new String[]{"bookmarks", "reading", "favs"}) {
            JSONArray l = local.optJSONArray(k), r = remote.optJSONArray(k);
            if (r == null) r = new JSONArray();
            if (l == null) { o.put(k, r); continue; }   // not synced from this device: leave the file's copy alone
            o.put(k, mergeList(l, r, base.optJSONArray(k), k.equals("favs")));
        }
        // history: everything from both, newest first, by address and time
        Map<String, JSONObject> hist = new HashMap<>();
        for (JSONArray h : new JSONArray[]{local.optJSONArray("history"), remote.optJSONArray("history")}) {
            if (h == null) continue;
            for (int i = 0; i < h.length(); i++) { JSONObject it = h.getJSONObject(i); hist.put(it.optString("u") + "@" + (it.optLong("time") / 60000), it); }
        }
        List<JSONObject> hl = new ArrayList<>(hist.values());
        java.util.Collections.sort(hl, new java.util.Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) { return Long.compare(y.optLong("time"), x.optLong("time")); }
        });
        JSONArray ha = new JSONArray();
        for (int i = 0; i < hl.size() && i < 3000; i++) ha.put(hl.get(i));
        o.put("history", ha);
        // devices: each device owns its own entry; forget devices not seen for 60 days
        JSONObject devs = new JSONObject();
        JSONObject rd = remote.optJSONObject("devices");
        if (rd != null) for (Iterator<String> it = rd.keys(); it.hasNext(); ) {
            String id = it.next();
            JSONObject d = rd.getJSONObject(id);
            if (System.currentTimeMillis() - d.optLong("time") < 60L * 86400000) devs.put(id, d);
        }
        JSONObject ld = local.optJSONObject("devices");
        if (ld != null) for (Iterator<String> it = ld.keys(); it.hasNext(); ) { String id = it.next(); devs.put(id, ld.get(id)); }
        o.put("devices", devs);
        o.put("v", 1);
        return o;
    }

    /** Puts the merged result into this device's lists, and remembers it as the base for next time. */
    void apply(JSONObject m) throws Exception {
        Store s = a.store;
        if (want("bookmarks")) replaceItems(s.bookmarks, m.optJSONArray("bookmarks"));
        if (want("reading")) replaceItems(s.reading, m.optJSONArray("reading"));
        if (want("history")) {
            Set<String> have = new HashSet<>();
            for (Store.Item it : s.history) have.add(it.url + "@" + (it.time / 60000));
            JSONArray h = m.optJSONArray("history");
            boolean added = false;
            if (h != null) for (int i = 0; i < h.length(); i++) {
                JSONObject it = h.getJSONObject(i);
                if (have.add(it.optString("u") + "@" + (it.optLong("time") / 60000))) { s.history.add(new Store.Item(it.optString("t"), it.optString("u"), null, it.optLong("time"))); added = true; }
            }
            if (added) java.util.Collections.sort(s.history, new java.util.Comparator<Store.Item>() {
                public int compare(Store.Item x, Store.Item y) { return Long.compare(y.time, x.time); }
            });
            while (s.history.size() > 5000) s.history.remove(s.history.size() - 1);
        }
        if (want("favs")) {
            JSONArray fv = m.optJSONArray("favs");
            Map<String, List<Store.Fav>> bySpace = new HashMap<>();
            if (fv != null) for (int i = 0; i < fv.length(); i++) {
                JSONObject it = fv.getJSONObject(i);
                String sp = it.optString("space");
                if (!bySpace.containsKey(sp)) bySpace.put(sp, new ArrayList<Store.Fav>());
                bySpace.get(sp).add(new Store.Fav(it.optString("t"), it.optString("u")));
            }
            for (Store.Space sp : s.spaces) {
                if (sp.isPrivate) continue;
                List<Store.Fav> want = bySpace.remove(sp.name);
                if (want == null) want = new ArrayList<>();
                Map<String, Store.Fav> old = new HashMap<>();
                for (Store.Fav f : sp.favs) old.put(f.url, f);
                sp.favs.clear();
                for (Store.Fav f : want) sp.favs.add(old.containsKey(f.url) ? old.get(f.url) : f);   // keeps your icons
            }
            // favourites from a Space this device doesn't have go into the first Space
            if (!bySpace.isEmpty() && !s.spaces.isEmpty()) for (List<Store.Fav> l : bySpace.values()) for (Store.Fav f : l) {
                boolean dup = false;
                for (Store.Fav x : s.spaces.get(0).favs) if (x.url.equals(f.url)) dup = true;
                if (!dup) s.spaces.get(0).favs.add(f);
            }
        }
        JSONObject devs = m.optJSONObject("devices");
        p().edit().putString("others", devs == null ? "{}" : devs.toString()).putString("base", baseOf(m).toString()).apply();
        s.save();
        a.refreshChrome();
    }

    private long snapAt;

    private void replaceItems(List<Store.Item> into, JSONArray from) throws Exception {
        if (from == null) return;
        Map<String, Store.Item> old = new HashMap<>();
        List<Store.Item> justAdded = new ArrayList<>();   // saved while the sync was running: keep them
        for (Store.Item it : into) { old.put(it.url, it); if (it.time > snapAt) justAdded.add(it); }
        into.clear();
        Set<String> seen = new HashSet<>();
        for (Store.Item it : justAdded) if (seen.add(it.url)) into.add(it);
        for (int i = 0; i < from.length(); i++) {
            JSONObject it = from.getJSONObject(i);
            Store.Item ex = old.get(it.optString("u"));
            if (!seen.add(it.optString("u"))) continue;
            into.add(ex != null ? ex : new Store.Item(it.optString("t"), it.optString("u"), null, it.optLong("time")));
        }
    }

    private static JSONObject baseOf(JSONObject m) throws Exception {
        JSONObject b = new JSONObject();
        for (String k : new String[]{"bookmarks", "reading", "favs"}) {
            JSONArray arr = m.optJSONArray(k), keys = new JSONArray();
            if (arr != null) for (int i = 0; i < arr.length(); i++) keys.put(key(arr.getJSONObject(i), k.equals("favs")));
            b.put(k, keys);
        }
        return b;
    }

    /** Your other devices' open tabs: [device name, last seen, list of {t,u}] newest first. */
    List<Object[]> otherDevices() {
        List<Object[]> out = new ArrayList<>();
        try {
            JSONObject devs = new JSONObject(p().getString("others", "{}"));
            for (Iterator<String> it = devs.keys(); it.hasNext(); ) {
                String id = it.next();
                if (id.equals(deviceId())) continue;
                JSONObject d = devs.getJSONObject(id);
                out.add(new Object[]{d.optString("name", "Other device"), d.optLong("time"), d.optJSONArray("tabs")});
            }
        } catch (Exception ignored) {}
        java.util.Collections.sort(out, new java.util.Comparator<Object[]>() {
            public int compare(Object[] x, Object[] y) { return Long.compare((Long) y[1], (Long) x[1]); }
        });
        return out;
    }

    // ------------------------------------------------------------------ the encrypted file

    private static final byte[] MAGIC = "TERNSYNC1".getBytes();

    private static byte[] keyFor(String pass, byte[] salt) throws Exception {
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        return f.generateSecret(new PBEKeySpec(pass.toCharArray(), salt, 120000, 256)).getEncoded();
    }

    JSONObject read(Uri u, String pass) throws Exception {
        byte[] all;
        try (InputStream in = a.getContentResolver().openInputStream(u)) {
            if (in == null) return null;
            all = Ext.readAll(in);
        }
        if (all.length == 0) return null;
        if (all.length < MAGIC.length + 28) throw new Exception("the sync file isn't from Tern");
        for (int i = 0; i < MAGIC.length; i++) if (all[i] != MAGIC[i]) throw new Exception("the sync file isn't from Tern");
        byte[] salt = java.util.Arrays.copyOfRange(all, MAGIC.length, MAGIC.length + 16);
        byte[] iv = java.util.Arrays.copyOfRange(all, MAGIC.length + 16, MAGIC.length + 28);
        byte[] body = java.util.Arrays.copyOfRange(all, MAGIC.length + 28, all.length);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyFor(pass, salt), "AES"), new GCMParameterSpec(128, iv));
        byte[] plain = c.doFinal(body);
        java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(plain));
        return new JSONObject(new String(Ext.readAll(gz), "UTF-8"));
    }

    void write(Uri u, String pass, JSONObject o) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(bo);
        gz.write(o.toString().getBytes("UTF-8"));
        gz.close();
        SecureRandom rnd = new SecureRandom();
        byte[] salt = new byte[16], iv = new byte[12];
        rnd.nextBytes(salt);
        rnd.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyFor(pass, salt), "AES"), new GCMParameterSpec(128, iv));
        byte[] enc = c.doFinal(bo.toByteArray());
        OutputStream out = null;
        for (String mode : new String[]{"wt", "rwt", "w"}) {
            try { out = a.getContentResolver().openOutputStream(u, mode); if (out != null) break; } catch (SecurityException e) { throw e; } catch (Exception ignored) {}
        }
        if (out == null) throw new Exception("couldn't write the sync file");
        try {
            out.write(MAGIC);
            out.write(salt);
            out.write(iv);
            out.write(enc);
        } finally { out.close(); }
    }
}
