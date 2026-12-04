package com.bastion.browser;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Insights, Night light, Focus mode, tab Snooze, Highlights and the back-to-top button. */
final class More {
    final MainActivity a;
    More(MainActivity a) {
        this.a = a; // nothing else here: this is created before the activity can read its storage
    }

    private SharedPreferences prefs;

    private SharedPreferences p() {
        if (prefs == null) prefs = a.getSharedPreferences("more", 0);
        return prefs;
    }

    // ================================================================== browsing insights (time per site)

    private String curHost;
    private long since;

    private static String day(long t) { return new SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(new Date(t)); }

    /** Call whenever the visible page or app state changes; time is credited to the site that was on screen. */
    void tick(String url, boolean visible) {
        long now = System.currentTimeMillis();
        if (curHost != null && since > 0) {
            long secs = Math.min(3600, (now - since) / 1000);
            if (secs > 0) add(curHost, secs, now);
        }
        Store.Tab t = a.currentTab();
        Store.Space sp = t == null ? null : a.store.spaceOf(t);
        boolean track = visible && url != null && url.startsWith("http") && (sp == null || !sp.isPrivate);
        curHost = track ? Ui.host(url).replaceFirst("^(www|m|mobile)\\.", "") : null;
        since = track ? now : 0;
    }

    private void add(String host, long secs, long now) {
        try {
            JSONObject all = new JSONObject(p().getString("insights", "{}"));
            String d = day(now);
            JSONObject today = all.optJSONObject(d);
            if (today == null) { today = new JSONObject(); all.put(d, today); }
            today.put(host, today.optLong(host) + secs);
            // keep two weeks
            String cutoff = day(now - 14L * 86400000L);
            List<String> old = new ArrayList<>();
            for (Iterator<String> it = all.keys(); it.hasNext(); ) { String k = it.next(); if (k.compareTo(cutoff) < 0) old.add(k); }
            for (String k : old) all.remove(k);
            p().edit().putString("insights", all.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Seconds per site over the last [days] days, most first. */
    List<Map.Entry<String, Long>> usage(int days) {
        java.util.HashMap<String, Long> m = new java.util.HashMap<>();
        try {
            JSONObject all = new JSONObject(p().getString("insights", "{}"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < days; i++) {
                JSONObject d = all.optJSONObject(day(now - i * 86400000L));
                if (d == null) continue;
                for (Iterator<String> it = d.keys(); it.hasNext(); ) { String h = it.next(); Long v = m.get(h); m.put(h, (v == null ? 0 : v) + d.optLong(h)); }
            }
        } catch (Exception ignored) {}
        List<Map.Entry<String, Long>> l = new ArrayList<>(m.entrySet());
        Collections.sort(l, new Comparator<Map.Entry<String, Long>>() {
            public int compare(Map.Entry<String, Long> x, Map.Entry<String, Long> y) { return Long.compare(y.getValue(), x.getValue()); }
        });
        return l;
    }

    long total(int days) { long s = 0; for (Map.Entry<String, Long> e : usage(days)) s += e.getValue(); return s; }

    static String dur(long secs) {
        if (secs < 60) return secs + "s";
        long m = secs / 60;
        return m < 60 ? m + " min" : (m / 60) + " h " + (m % 60) + " min";
    }

    void clearInsights() { p().edit().remove("insights").apply(); }

    // ================================================================== night light (warm filter)

    private View warm;

    /** 0 off, 1 on, 2 scheduled (9pm to 7am) */
    int nightMode() { return p().getInt("night", 0); }
    int nightStrength() { return p().getInt("nightStrength", 1); }

    void setNight(int mode) { p().edit().putInt("night", mode).apply(); applyNight(); }
    void setNightStrength(int s) { p().edit().putInt("nightStrength", s).apply(); applyNight(); }

    boolean nightActive() {
        int m = nightMode();
        if (m == 1) return true;
        if (m != 2) return false;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 21 || h < 7;
    }

    private final Runnable nightCheck = new Runnable() { public void run() { applyNight(); } };

    /** Puts a soft amber layer over everything, like the phone's own eye comfort shield. */
    void applyNight() {
        a.ui.removeCallbacks(nightCheck);
        boolean on = nightActive();
        if (on) {
            if (warm == null) {
                warm = new View(a);
                warm.setClickable(false);
                warm.setFocusable(false);
                warm.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            int[] alpha = {0x22, 0x38, 0x52};
            warm.setBackgroundColor((alpha[Math.max(0, Math.min(2, nightStrength()))] << 24) | 0xFF8A1F);
            if (warm.getParent() != a.root) { MainActivity.detach(warm); a.root.addView(warm, new FrameLayout.LayoutParams(-1, -1)); }
            warm.bringToFront();
        } else if (warm != null) MainActivity.detach(warm);
        if (nightMode() == 2) a.ui.postDelayed(nightCheck, 60000);
    }

    // ================================================================== Focus mode

    static final String DEFAULT_DISTRACTIONS = "facebook.com,instagram.com,tiktok.com,twitter.com,x.com,reddit.com,youtube.com,netflix.com,twitch.tv";

    List<String> distractions() {
        List<String> l = new ArrayList<>();
        for (String s : p().getString("focusSites", DEFAULT_DISTRACTIONS).split(",")) if (!s.trim().isEmpty()) l.add(s.trim());
        return l;
    }

    void setDistractions(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append(','); b.append(s); }
        p().edit().putString("focusSites", b.toString()).apply();
    }

    long focusUntil() { return p().getLong("focusUntil", 0); }
    boolean focusing() { return System.currentTimeMillis() < focusUntil(); }

    void startFocus(int minutes) {
        p().edit().putLong("focusUntil", System.currentTimeMillis() + minutes * 60000L).apply();
        a.toast("Focus on for " + minutes + " minutes. Distracting sites are paused");
        a.panels.flash("Focus · " + minutes + " min");
    }

    void stopFocus() { p().edit().remove("focusUntil").apply(); a.toast("Focus ended"); }

    boolean blocked(String url) {
        if (!focusing() || url == null || !url.startsWith("http")) return false;
        String h = Ui.host(url);
        for (String d : distractions()) if (h.equals(d) || h.endsWith("." + d)) return true;
        return false;
    }

    String focusPage(String url) {
        long left = Math.max(1, (focusUntil() - System.currentTimeMillis()) / 60000);
        String bg = Ui.dark ? "#000" : "#f5f5f8", fg = Ui.dark ? "#f2f2f3" : "#111114", mut = Ui.dark ? "#8e8e95" : "#6b6b72";
        String acc = String.format("#%06X", a.accent() & 0xFFFFFF);
        return "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'><title>Focus</title><body style='margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:" + bg + ";color:" + fg + ";font:16px system-ui;text-align:center'>"
                + "<div style='padding:32px'><div style='width:72px;height:72px;margin:0 auto 18px;border-radius:24px;background:" + acc + "33;display:flex;align-items:center;justify-content:center;font-size:34px'>🎯</div>"
                + "<h1 style='font-size:26px;margin:0 0 8px'>Stay focused</h1><p style='color:" + mut + ";margin:0 0 4px'>" + android.text.Html.escapeHtml(Ui.host(url)) + " is paused while Focus is on.</p>"
                + "<p style='color:" + mut + ";margin:0'>" + left + (left == 1 ? " minute" : " minutes") + " left.</p></div></body>";
    }

    // ================================================================== snooze a tab

    void snooze(final Store.Tab t) {
        if (t == null || Store.HOME.equals(t.url)) return;
        final String[] names = {"In 1 hour", "This evening (6pm)", "Tomorrow morning (9am)", "This weekend (Sat 9am)", "Next week (Mon 9am)"};
        a.panels.chooseFor("Bring this tab back…", names, new Runnable[]{
                schedule(t, 0), schedule(t, 1), schedule(t, 2), schedule(t, 3), schedule(t, 4)});
    }

    private Runnable schedule(final Store.Tab t, final int which) {
        return new Runnable() {
            public void run() {
                Calendar c = Calendar.getInstance();
                switch (which) {
                    case 0: c.add(Calendar.HOUR_OF_DAY, 1); break;
                    case 1: if (c.get(Calendar.HOUR_OF_DAY) >= 18) c.add(Calendar.DAY_OF_YEAR, 1); c.set(Calendar.HOUR_OF_DAY, 18); c.set(Calendar.MINUTE, 0); break;
                    case 2: c.add(Calendar.DAY_OF_YEAR, 1); c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0); break;
                    case 3: do c.add(Calendar.DAY_OF_YEAR, 1); while (c.get(Calendar.DAY_OF_WEEK) != Calendar.SATURDAY); c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0); break;
                    default: do c.add(Calendar.DAY_OF_YEAR, 1); while (c.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY); c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0); break;
                }
                long when = c.getTimeInMillis();
                try {
                    JSONArray l = new JSONArray(p().getString("snoozed", "[]"));
                    int id = (int) (System.currentTimeMillis() % 100000);
                    l.put(new JSONObject().put("url", t.url).put("title", Ui.prettyName(t.title, t.url)).put("at", when).put("id", id));
                    p().edit().putString("snoozed", l.toString()).apply();
                    alarm(a, id, when, t.url, Ui.prettyName(t.title, t.url));
                } catch (Exception ignored) {}
                a.closeTab(t);
                a.toast("Snoozed until " + new SimpleDateFormat("EEE d MMM, HH:mm", Locale.UK).format(new Date(when)));
            }
        };
    }

    private static void alarm(Context c, int id, long when, String url, String title) {
        Intent i = new Intent(c, SnoozeReceiver.class).putExtra("url", url).putExtra("title", title).putExtra("id", id);
        PendingIntent pi = PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
    }

    /** Snoozed tabs that came due while Tern wasn't looking reopen in the background. */
    void reopenDue() {
        try {
            JSONArray l = new JSONArray(p().getString("snoozed", "[]")), keep = new JSONArray();
            long now = System.currentTimeMillis();
            int n = 0;
            for (int i = 0; i < l.length(); i++) {
                JSONObject o = l.getJSONObject(i);
                if (o.optLong("at") <= now) { a.openTab(o.optString("url"), true); n++; }
                else keep.put(o);
            }
            if (n > 0) {
                p().edit().putString("snoozed", keep.toString()).apply();
                a.panels.flash(n == 1 ? "A snoozed tab is back" : n + " snoozed tabs are back");
            }
        } catch (Exception ignored) {}
    }

    int snoozedCount() { try { return new JSONArray(p().getString("snoozed", "[]")).length(); } catch (Exception e) { return 0; } }

    /** Shows the notification when a snooze is up. */
    public static class SnoozeReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent in) {
            String url = in.getStringExtra("url"), title = in.getStringExtra("title");
            int id = in.getIntExtra("id", 1);
            if (url == null) return;
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (nm.getNotificationChannel("snooze") == null)
                nm.createNotificationChannel(new NotificationChannel("snooze", "Snoozed tabs", NotificationManager.IMPORTANCE_DEFAULT));
            Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(url), c, MainActivity.class).putExtra("fromSnooze", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, "snooze")
                    .setSmallIcon(R.drawable.ic_history)
                    .setContentTitle("Your snoozed tab is back")
                    .setContentText(title == null ? url : title)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(id, n);
            // it's been delivered: drop it from the waiting list
            SharedPreferences p = c.getSharedPreferences("more", 0);
            try {
                JSONArray l = new JSONArray(p.getString("snoozed", "[]")), keep = new JSONArray();
                for (int i = 0; i < l.length(); i++) if (l.getJSONObject(i).optInt("id") != id) keep.put(l.get(i));
                p.edit().putString("snoozed", keep.toString()).apply();
            } catch (Exception ignored) {}
        }
    }

    // ================================================================== highlights

    List<Store.Item> highlights() {
        List<Store.Item> l = new ArrayList<>();
        try {
            JSONArray j = new JSONArray(p().getString("highlights", "[]"));
            for (int i = 0; i < j.length(); i++) {
                JSONObject o = j.getJSONObject(i);
                l.add(new Store.Item(o.optString("text"), o.optString("url"), o.optString("page"), o.optLong("t")));
            }
        } catch (Exception ignored) {}
        return l;
    }

    void saveHighlights(List<Store.Item> l) {
        JSONArray j = new JSONArray();
        try { for (Store.Item it : l) j.put(new JSONObject().put("text", it.title).put("url", it.url).put("page", it.extra).put("t", it.time)); } catch (Exception ignored) {}
        p().edit().putString("highlights", j.toString()).apply();
    }

    void addHighlight(String text, String pageUrl, String pageTitle) {
        List<Store.Item> l = highlights();
        l.add(0, new Store.Item(text.length() > 600 ? text.substring(0, 600) + "…" : text, Extras.highlightLink(pageUrl, text), pageTitle, System.currentTimeMillis()));
        saveHighlights(l);
        a.panels.snackbar("Highlight saved", "View", new Runnable() { public void run() { a.panels.libraryPage(7); } });
    }

    // ================================================================== back to top

    private View topPill;
    private final Runnable hideTop = new Runnable() { public void run() { if (topPill != null) { final View v = topPill; topPill = null; v.animate().alpha(0f).setDuration(Ui.d(200)).withEndAction(new Runnable() { public void run() { MainActivity.detach(v); } }).start(); } } };

    /** Far down a long page and scrolling back up: offer a quick jump to the top. */
    void onScroll(final WebView w, int y, int dy) {
        boolean far = y > w.getHeight() * 3;
        if (!far) { a.ui.removeCallbacks(hideTop); hideTop.run(); return; }
        if (dy >= 0) return;
        if (topPill == null) {
            TextView t = Ui.text(a, "↑  Top", 13.5f, Ui.ON_PRIMARY_CONT, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(16), 0, Ui.dp(16), 0);
            t.setBackground(Ui.ripple(Ui.round(Ui.PRIMARY_CONT, 18)));
            t.setElevation(Ui.dp(6));
            t.setContentDescription("Back to top");
            Panels.click(t, new Runnable() {
                public void run() {
                    WebView cw = a.currentWebView();
                    if (cw != null) cw.evaluateJavascript("window.scrollTo({top:0,behavior:'smooth'})", null);
                    hideTop.run();
                }
            });
            FrameLayout.LayoutParams lp = Ui.flp(-2, Ui.dp(36), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = Ui.dp(60);
            a.chipLayer.addView(t, lp);
            topPill = t;
            t.setAlpha(0f);
            t.setTranslationY(-Ui.dp(10));
            t.animate().alpha(1f).translationY(0).setDuration(Ui.d(200)).setInterpolator(Ui.spring()).start();
        }
        a.ui.removeCallbacks(hideTop);
        a.ui.postDelayed(hideTop, 2500);
    }
}
