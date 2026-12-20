package com.bastion.browser;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Updates from inside Tern, no APK hunting: Tern checks a small file on GitHub (latest.json on the "updates" branch
 * of the Tern repo), downloads the new version in the background, checks it's genuine (same signing key, matching
 * checksum, newer version) and installs it with Android's package installer.
 *
 * The first update asks you to allow Tern to install apps and to confirm once. After that Tern is the app's
 * installer, so on Android 12+ later updates install without asking.
 */
final class Updater {
    static final String REPO = "dlegion98/tern";
    static final String FEED = "https://raw.githubusercontent.com/" + REPO + "/updates/latest.json";

    final MainActivity a;
    private volatile boolean busy;

    Updater(MainActivity a) { this.a = a; }

    SharedPreferences p() { return a.getSharedPreferences("updates", 0); }

    boolean auto() { return p().getBoolean("auto", true); }

    static long myVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) { return 0; }
    }

    static String myVersionName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    /** A downloaded, checked update waiting to be installed, or null. */
    File ready() {
        String f = p().getString("file", "");
        if (f.isEmpty()) return null;
        File file = new File(f);
        if (!file.exists() || p().getLong("readyCode", 0) <= myVersion(a)) { clearReady(); return null; }
        return file;
    }

    String readyName() { return p().getString("readyName", ""); }

    private void clearReady() {
        String f = p().getString("file", "");
        if (!f.isEmpty()) new File(f).delete();
        p().edit().remove("file").remove("readyCode").remove("readyName").remove("notes").apply();
    }

    String status() {
        if (ready() != null) return "Tern " + readyName() + " is ready to install";
        String err = p().getString("err", "");
        long t = p().getLong("checked", 0);
        if (!err.isEmpty()) return "Couldn't check: " + err;
        if (t == 0) return "Not checked yet";
        return "Up to date · checked " + android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS);
    }

    /** On opening the app: at most every 6 hours, and only if automatic updates are on. */
    void autoCheck() {
        if (!auto()) { if (ready() != null) offer(); return; }
        // after a check that failed (offline, a train tunnel) try again in half an hour rather than waiting six
        long wait = p().getString("err", "").isEmpty() ? 6 * 3600000L : 30 * 60000L;
        if (System.currentTimeMillis() - p().getLong("checked", 0) < wait) { if (ready() != null) offer(); return; }
        check(false);
    }

    /** Looks for a newer version; downloads and verifies it if there is one. */
    void check(final boolean announce) {
        if (busy) { if (announce) a.toast("Already checking…"); return; }
        busy = true;
        if (announce) a.toast("Checking for updates…");
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                boolean got = false;
                try {
                    JSONObject j = new JSONObject(new String(fetch(FEED + "?t=" + System.currentTimeMillis() / 60000), "UTF-8"));
                    long code = j.getLong("versionCode");
                    if (code > myVersion(a)) {
                        if (p().getLong("readyCode", 0) == code && ready() != null) got = true;
                        else { download(j); got = true; }
                    }
                } catch (Exception e) {
                    err = e.getMessage() == null ? "no connection" : e.getMessage();
                }
                final String fe = err;
                final boolean fg = got;
                a.ui.post(new Runnable() {
                    public void run() {
                        busy = false;
                        SharedPreferences.Editor ed = p().edit().putLong("checked", System.currentTimeMillis());
                        if (fe != null) ed.putString("err", fe); else ed.remove("err");
                        ed.apply();
                        if (fg) offer();
                        else if (announce) a.toast(fe != null ? "Couldn't check for updates: " + fe : "Tern is up to date");
                    }
                });
            }
        }, "tern-update").start();
    }

    private void download(JSONObject j) throws Exception {
        long code = j.getLong("versionCode");
        String name = j.optString("versionName", String.valueOf(code));
        String url = j.getString("apk");
        String sha = j.optString("sha256", "").toLowerCase(java.util.Locale.ROOT);
        if (!url.startsWith("https://")) throw new Exception("the update address isn't secure");
        File dir = new File(a.getCacheDir(), "update");
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        File out = new File(dir, "Tern-" + code + ".apk");
        // downloaded under a temporary name, so a dropped connection never leaves a half file that looks ready
        File part = new File(dir, "Tern-" + code + ".part");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try {
            int rc = c.getResponseCode();
            if (rc != 200) throw new Exception("the download failed (server said " + rc + ")");
            try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) { o.write(buf, 0, n); md.update(buf, 0, n); total += n; }
            }
        } catch (Exception e) {
            part.delete();
            throw e.getMessage() != null && e.getMessage().startsWith("the download") ? e : new Exception("the download was interrupted");
        } finally { c.disconnect(); }
        long expected = c.getContentLength();
        if (expected > 0 && total != expected) { part.delete(); throw new Exception("the download was interrupted"); }
        String got = hex(md.digest());
        if (!sha.isEmpty() && !sha.equals(got)) { part.delete(); throw new Exception("the download was damaged"); }
        if (!part.renameTo(out)) { part.delete(); throw new Exception("couldn't save the update"); }
        verify(out, code);
        JSONArray notes = j.optJSONArray("notes");
        p().edit().putString("file", out.getPath()).putLong("readyCode", code).putString("readyName", name)
                .putString("notes", notes == null ? "[]" : notes.toString()).apply();
    }

    /** Only installs Tern, signed with the same key, and newer than what's installed. */
    private void verify(File apk, long code) throws Exception {
        PackageManager pm = a.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo pi = pm.getPackageArchiveInfo(apk.getPath(), flags);
        if (pi == null || !a.getPackageName().equals(pi.packageName)) { apk.delete(); throw new Exception("the download isn't Tern"); }
        long v = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        if (v != code || v <= myVersion(a)) { apk.delete(); throw new Exception("the download is the wrong version"); }
        PackageInfo me = pm.getPackageInfo(a.getPackageName(), flags);
        if (!Arrays.equals(signer(pi), signer(me))) { apk.delete(); throw new Exception("the download isn't signed by Tern"); }
    }

    @SuppressWarnings("deprecation")
    private static byte[] signer(PackageInfo pi) {
        android.content.pm.Signature[] s = null;
        if (Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null) s = pi.signingInfo.getApkContentsSigners();
        if (s == null) s = pi.signatures;
        return s == null || s.length == 0 ? new byte[0] : s[0].toByteArray();
    }

    /** "Tern 5.3 is ready": a snackbar with Update (and the notes in Settings › About). */
    void offer() {
        if (ready() == null) return;
        a.panels.snackbar("Tern " + readyName() + " is ready", "Update", new Runnable() { public void run() { install(); } });
    }

    String notes() {
        StringBuilder b = new StringBuilder();
        try {
            JSONArray n = new JSONArray(p().getString("notes", "[]"));
            for (int i = 0; i < n.length(); i++) b.append("• ").append(n.getString(i)).append('\n');
        } catch (Exception ignored) {}
        return b.toString().trim();
    }

    static final int REQ_UNKNOWN_SOURCES = 41;
    private long installStarted;

    /** Installs the downloaded update. Tern closes and the new version replaces it. */
    void install() {
        final File f = ready();
        if (f == null) { check(true); return; }
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            a.toast("Allow Tern to install updates, then come back");
            p().edit().putBoolean("installAfterAllow", true).apply();
            a.suppressLock = true;
            try {
                a.startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())), REQ_UNKNOWN_SOURCES);
            } catch (Exception e) { a.toast("Open Settings › Apps › Tern › Install unknown apps"); }
            return;
        }
        // a second tap while the first is still installing would start a competing install
        if (System.currentTimeMillis() - installStarted < 15000) { a.toast("Already updating…"); return; }
        installStarted = System.currentTimeMillis();
        a.toast("Updating Tern…");
        a.store.save();
        new Thread(new Runnable() {
            public void run() {
                try {
                    PackageInstaller pi = a.getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    sp.setAppPackageName(a.getPackageName());
                    sp.setSize(f.length());
                    if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                    if (Build.VERSION.SDK_INT >= 34) sp.setRequestUpdateOwnership(true);
                    int id = pi.createSession(sp);
                    PackageInstaller.Session s = pi.openSession(id);
                    try {
                        try (InputStream in = new FileInputStream(f); OutputStream o = s.openWrite("tern.apk", 0, f.length())) {
                            byte[] buf = new byte[65536];
                            int n;
                            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                            s.fsync(o);
                        }
                        Intent done = new Intent(a, InstallReceiver.class);
                        int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                        s.commit(PendingIntent.getBroadcast(a, id, done, fl).getIntentSender());
                        s.close();
                    } catch (Exception e) {
                        // don't leave a half-written install behind: the next try starts clean
                        try { s.abandon(); } catch (Exception ignored) {}
                        throw e;
                    }
                } catch (final Exception e) {
                    a.ui.post(new Runnable() { public void run() { installStarted = 0; a.toast("Couldn't install the update: " + e.getMessage()); } });
                }
            }
        }, "tern-install").start();
    }

    /** Back from "Install unknown apps". */
    void onAllowResult() {
        if (!p().getBoolean("installAfterAllow", false)) return;
        p().edit().remove("installAfterAllow").apply();
        if (Build.VERSION.SDK_INT >= 26 && a.getPackageManager().canRequestPackageInstalls()) install();
    }

    private static byte[] fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Cache-Control", "no-cache");
        try {
            if (c.getResponseCode() == 404) throw new Exception("no updates published yet");
            if (c.getResponseCode() != 200) throw new Exception("server said " + c.getResponseCode());
            return Ext.readAll(c.getInputStream());
        } finally { c.disconnect(); }
    }

    private static String hex(byte[] d) {
        StringBuilder b = new StringBuilder();
        for (byte x : d) b.append(String.format("%02x", x));
        return b.toString();
    }

    /** Android tells us how the install went. */
    public static final class InstallReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                // the first update (or older Android) needs one tap to confirm
                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) { confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); try { c.startActivity(confirm); } catch (Exception ignored) {} }
            } else if (st != PackageInstaller.STATUS_SUCCESS) {
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                c.getSharedPreferences("updates", 0).edit().putString("err", "install failed" + (msg == null ? "" : ": " + msg)).apply();
                if (st != PackageInstaller.STATUS_FAILURE_ABORTED)
                    android.widget.Toast.makeText(c, "Tern couldn't update" + (msg == null ? "" : ": " + msg), android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }

    /** After an update Android doesn't reopen the app, so Tern leaves a notification to open it. */
    public static final class UpdatedReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            try {
                android.app.NotificationManager nm = (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm == null) return;
                if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new android.app.NotificationChannel("updates", "Updates", android.app.NotificationManager.IMPORTANCE_DEFAULT));
                Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new android.app.Notification.Builder(c, "updates") : new android.app.Notification.Builder(c);
                b.setSmallIcon(R.drawable.ic_download).setContentTitle("Tern updated to " + myVersionName(c)).setContentText("Tap to open, and see what's new")
                        .setContentIntent(pi).setAutoCancel(true);
                nm.notify(4711, b.build());
                c.getSharedPreferences("updates", 0).edit().remove("file").remove("readyCode").remove("readyName").remove("err").apply();
                // the installed APK isn't needed any more: free its space now rather than at the next download
                File[] left = new File(c.getCacheDir(), "update").listFiles();
                if (left != null) for (File f : left) f.delete();
            } catch (Exception ignored) {}
        }
    }
}
