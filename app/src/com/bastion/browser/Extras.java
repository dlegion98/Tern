package com.bastion.browser;

import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Chrome features Tern didn't have yet: reading list, private tabs, quick delete, Safety check, offline game, text actions. */
final class Extras {
    final MainActivity a;
    Extras(MainActivity a) { this.a = a; }

    // ================================================================== reading list

    boolean inReadingList(String url) {
        for (Store.Item it : a.store.reading) if (it.url.equals(url)) return true;
        return false;
    }

    void addToReadingList(String title, String url) {
        if (url == null || !url.startsWith("http")) { a.toast("Can't add this page to the reading list"); return; }
        if (inReadingList(url)) { a.toast("Already in your reading list"); return; }
        a.store.reading.add(0, new Store.Item(title == null || title.isEmpty() ? Ui.host(url) : title, url, "unread", System.currentTimeMillis()));
        a.panels.snackbar("Added to reading list", "View", new Runnable() { public void run() { a.panels.libraryPage(6); } });
    }

    int unreadCount() {
        int n = 0;
        for (Store.Item it : a.store.reading) if (!"read".equals(it.extra)) n++;
        return n;
    }

    /** Opening a page from anywhere ticks it off the reading list. */
    void markRead(String url) {
        if (url == null) return;
        for (Store.Item it : a.store.reading) if (it.url.equals(url)) it.extra = "read";
    }

    // ================================================================== private tabs

    void openPrivateTab(String url) {
        int idx = -1;
        for (int i = 0; i < a.store.spaces.size(); i++) if (a.store.spaces.get(i).isPrivate) { idx = i; break; }
        if (idx < 0) { a.toast("Add a Private Space first (Spaces → New Space → Private)"); return; }
        a.closeOverlays();
        if (a.store.currentSpace != idx) a.switchSpace(idx);
        if (a.store.currentSpace == idx) a.openTab(url, false);
    }

    // ================================================================== quick delete / clear by time range

    static final long[] RANGES = {15 * 60000L, 3600000L, 86400000L, 7 * 86400000L, Long.MAX_VALUE};
    static final String[] RANGE_NAMES = {"Last 15 minutes", "Last hour", "Last 24 hours", "Last 7 days", "All time"};

    /** Deletes browsing from the last [range]: history, and cookies + site data of the sites visited in that time. */
    int clearRange(long range, boolean history, boolean cookies, boolean cache) {
        long cutoff = range == Long.MAX_VALUE ? 0 : System.currentTimeMillis() - range;
        Set<String> hosts = new HashSet<>();
        int removed = 0;
        List<Store.Item> keep = new ArrayList<>();
        for (Store.Item it : a.store.history) {
            if (it.time >= cutoff) { hosts.add(Ui.host(it.url)); removed++; if (!history) keep.add(it); }
            else keep.add(it);
        }
        if (history) { a.store.history.clear(); a.store.history.addAll(keep); if (range == Long.MAX_VALUE) for (WebView v : a.webviews.values()) v.clearHistory(); }
        if (cookies) {
            if (range == Long.MAX_VALUE) {
                CookieManager.getInstance().removeAllCookies(null);
                WebStorage.getInstance().deleteAllData();
            } else {
                for (String h : hosts) {
                    expireCookies("https://" + h);
                    WebStorage.getInstance().deleteOrigin("https://" + h);
                }
                CookieManager.getInstance().flush();
            }
        }
        if (cache) for (WebView v : a.webviews.values()) v.clearCache(true);
        return removed;
    }

    static void expireCookies(String url) {
        CookieManager cm = CookieManager.getInstance();
        String all = cm.getCookie(url);
        if (all == null) return;
        String host = Uri.parse(url).getHost();
        for (String part : all.split(";")) {
            String name = part.split("=", 2)[0].trim();
            if (name.isEmpty()) continue;
            String gone = name + "=; Max-Age=0; Path=/";
            cm.setCookie(url, gone);
            cm.setCookie(url, gone + "; Domain=" + host);
            cm.setCookie(url, gone + "; Domain=." + Shield.base(host));
        }
    }

    /** "Forget this site": its cookies, storage, history and remembered settings. */
    void forgetSite(String host) {
        String base = Shield.base(host);
        for (String h : new String[]{host, base, "www." + base}) {
            expireCookies("https://" + h);
            expireCookies("http://" + h);
            WebStorage.getInstance().deleteOrigin("https://" + h);
            WebStorage.getInstance().deleteOrigin("http://" + h);
        }
        CookieManager.getInstance().flush();
        java.util.Iterator<Store.Item> it = a.store.history.iterator();
        while (it.hasNext()) if (Shield.sameSite(Ui.host(it.next().url), host)) it.remove();
        a.store.sites.remove(host);
        a.toast("Forgot " + host);
    }

    void quickDelete() {
        int n = clearRange(RANGES[0], true, true, true);
        a.toast(n == 0 ? "Nothing from the last 15 minutes" : "Deleted the last 15 minutes (" + n + (n == 1 ? " page)" : " pages)"));
    }

    // ================================================================== Safety check

    static final class Report {
        int total, weak, reused, breached = -1;
        final List<String> weakSites = new ArrayList<>(), reusedSites = new ArrayList<>(), breachedSites = new ArrayList<>();
        String breachError;
    }

    private static final Set<String> COMMON = new HashSet<>(java.util.Arrays.asList(
            "password", "123456", "12345678", "123456789", "qwerty", "111111", "abc123", "password1", "iloveyou", "admin",
            "letmein", "welcome", "monkey", "football", "dragon", "sunshine", "princess", "qwerty123", "1q2w3e4r", "000000"));

    static boolean weak(String p) {
        if (p == null || p.length() < 8) return true;
        if (COMMON.contains(p.toLowerCase(Locale.ROOT))) return true;
        int kinds = 0;
        if (p.matches(".*[a-z].*")) kinds++;
        if (p.matches(".*[A-Z].*")) kinds++;
        if (p.matches(".*[0-9].*")) kinds++;
        if (p.matches(".*[^A-Za-z0-9].*")) kinds++;
        return kinds < 2 || (p.length() < 10 && kinds < 3);
    }

    /** Checks saved passwords: weak, reused, and found in known data breaches (Have I Been Pwned, k-anonymity). */
    Report checkPasswords(boolean online) {
        Report r = new Report();
        JSONArray l = a.autofill.logins();
        Map<String, List<String>> byPass = new HashMap<>();
        for (int i = 0; i < l.length(); i++) {
            JSONObject o = l.optJSONObject(i);
            if (o == null) continue;
            String p = o.optString("pass"), site = o.optString("host") + (o.optString("user").isEmpty() ? "" : " · " + o.optString("user"));
            if (p.isEmpty()) continue;
            r.total++;
            if (weak(p)) { r.weak++; r.weakSites.add(site); }
            List<String> sl = byPass.get(p);
            if (sl == null) byPass.put(p, sl = new ArrayList<>());
            sl.add(site);
        }
        for (List<String> sl : byPass.values()) if (sl.size() > 1) { r.reused += sl.size(); r.reusedSites.addAll(sl); }
        if (!online || byPass.isEmpty()) return r;
        try {
            int hits = 0;
            Map<String, String> cache = new HashMap<>();
            for (Map.Entry<String, List<String>> e : byPass.entrySet()) {
                String sha = sha1(e.getKey());
                String prefix = sha.substring(0, 5), suffix = sha.substring(5);
                String body = cache.get(prefix);
                if (body == null) { body = get("https://api.pwnedpasswords.com/range/" + prefix); cache.put(prefix, body); }
                for (String line : body.split("\n")) {
                    String[] kv = line.trim().split(":");
                    if (kv.length == 2 && kv[0].equalsIgnoreCase(suffix) && !kv[1].trim().equals("0")) {
                        hits += e.getValue().size();
                        r.breachedSites.addAll(e.getValue());
                        break;
                    }
                }
            }
            r.breached = hits;
        } catch (Exception ex) {
            r.breachError = "Couldn't reach the breach check. Check your connection and try again.";
        }
        return r;
    }

    private static String sha1(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
        StringBuilder b = new StringBuilder();
        for (byte x : d) b.append(String.format(Locale.ROOT, "%02X", x));
        return b.toString();
    }

    private static String get(String u) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("Add-Padding", "true"); // hides how many matches the prefix has
        c.setRequestProperty("User-Agent", "Tern-SafetyCheck");
        try {
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            return new String(Ext.readAll(c.getInputStream()), "UTF-8");
        } finally { c.disconnect(); }
    }

    // ================================================================== offline page with a little game

    String offlinePage(String url) {
        String host = Ui.host(url);
        boolean dark = Ui.dark;
        String bg = dark ? "#000" : "#f2f2f6", fg = dark ? "#f2f2f3" : "#111114", mut = dark ? "#8e8e95" : "#6b6b72";
        return "<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1,user-scalable=no'><title>No internet</title><style>"
                + "html,body{margin:0;height:100%;background:" + bg + ";color:" + fg + ";font:16px system-ui,sans-serif;-webkit-user-select:none}"
                + ".w{max-width:560px;margin:0 auto;padding:48px 24px 0}h1{font-size:26px;margin:18px 0 6px}p{color:" + mut + ";margin:6px 0;line-height:1.45}"
                + "button{margin-top:18px;background:#2a7cf0;color:#fff;border:0;border-radius:22px;padding:12px 26px;font:600 15px system-ui}"
                + "canvas{display:block;width:100%;height:220px;margin-top:28px;border-radius:20px;background:" + (dark ? "#0d1420" : "#dfeeff") + ";touch-action:none}"
                + ".s{font-size:13px;color:" + mut + ";text-align:center;margin-top:8px}</style></head><body><div class=w>"
                + "<svg width=44 height=44 viewBox='0 0 24 24' fill='none' stroke='" + mut + "' stroke-width='1.8' stroke-linecap='round'><path d='M2 8.8a15 15 0 0 1 20 0M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0'/><circle cx='12' cy='19.5' r='1' fill='" + mut + "'/><path d='M3 3l18 18'/></svg>"
                + "<h1>You're offline</h1><p>" + android.text.Html.escapeHtml(host) + " will load when you're back online. Check Wi-Fi or mobile data.</p>"
                + "<button onclick='location.replace(" + JSONObject.quote(url).replace("'", "\\u0027") + ")'>Try again</button>"
                + "<canvas id=c></canvas><div class=s id=s>Tap to fly · avoid the waves</div></div><script>"
                + "addEventListener('online',function(){location.replace(" + JSONObject.quote(url).replace("'", "\\u0027") + ")});"
                + GAME + "</script></body></html>";
    }

    /** "Tern Glide": tap to flap, dodge the rising waves (Chrome has its dinosaur; Tern has a tern). */
    private static final String GAME =
            "var c=document.getElementById('c'),x=c.getContext('2d'),S=document.getElementById('s');"
            + "function fit(){c.width=c.clientWidth*devicePixelRatio;c.height=c.clientHeight*devicePixelRatio}fit();addEventListener('resize',fit);"
            + "var y,v,obs,t,run=false,score=0,best=+(localStorage.ternBest||0);"
            + "function reset(){y=c.height/2;v=0;obs=[];t=0;score=0}reset();"
            + "function flap(e){if(e)e.preventDefault();if(!run){run=true;reset()}v=-c.height*0.012}"
            + "c.addEventListener('touchstart',flap,{passive:false});c.addEventListener('mousedown',flap);addEventListener('keydown',function(e){if(e.key==' ')flap(e)});"
            + "function bird(px,py,s){x.save();x.translate(px,py);x.rotate(Math.max(-.5,Math.min(.6,v*0.06)));x.fillStyle='#fff';x.strokeStyle='#2a7cf0';x.lineWidth=s*0.08;"
            + "x.beginPath();x.moveTo(-s,0);x.quadraticCurveTo(0,-s*0.9,s*0.9,-s*0.15);x.quadraticCurveTo(0,-s*0.2,-s,0);x.fill();x.stroke();"
            + "x.beginPath();x.ellipse(0,s*0.05,s*0.55,s*0.22,0,0,7);x.fill();x.stroke();x.restore()}"
            + "function loop(){var W=c.width,H=c.height,u=H/220;x.clearRect(0,0,W,H);"
            + "if(run){v+=H*0.0006;y+=v;t++;if(t%Math.max(55,95-score)==0){var g=H*0.42,top=H*0.12+Math.random()*(H-g-H*0.24);obs.push({x:W,top:top,g:g,p:0})}"
            + "for(var i=0;i<obs.length;i++){var o=obs[i];o.x-=W*0.006+score*0.02*u;if(!o.p&&o.x<W*0.2){o.p=1;score++}}obs=obs.filter(function(o){return o.x>-60*u});"
            + "var hit=y<0||y>H;obs.forEach(function(o){if(o.x<W*0.2+14*u&&o.x+36*u>W*0.2-14*u&&(y<o.top||y>o.top+o.g))hit=true});"
            + "if(hit){run=false;if(score>best){best=score;try{localStorage.ternBest=best}catch(e){}}S.textContent='Score '+score+' · best '+best+' · tap to fly again'}else S.textContent='Score '+score}"
            + "x.fillStyle='#2a7cf0';obs.forEach(function(o){x.beginPath();x.roundRect?x.roundRect(o.x,-10,36*u,o.top+10,14*u):x.rect(o.x,0,36*u,o.top);x.fill();"
            + "x.beginPath();x.roundRect?x.roundRect(o.x,o.top+o.g,36*u,H,14*u):x.rect(o.x,o.top+o.g,36*u,H);x.fill()});"
            + "bird(W*0.2,run?y:H/2+Math.sin(Date.now()/300)*6*u,16*u);requestAnimationFrame(loop)}loop();";

    // ================================================================== text you select on a page

    /** A Chrome-style link that scrolls to and highlights the selected text. */
    static String highlightLink(String pageUrl, String text) {
        String base = pageUrl.split("#", 2)[0];
        String t = text.trim().replaceAll("\\s+", " ");
        String frag;
        String[] w = t.split(" ");
        if (w.length > 10) {
            StringBuilder s = new StringBuilder(), e = new StringBuilder();
            for (int i = 0; i < 4; i++) s.append(i == 0 ? "" : " ").append(w[i]);
            for (int i = w.length - 4; i < w.length; i++) e.append(i == w.length - 4 ? "" : " ").append(w[i]);
            frag = enc(s.toString()) + "," + enc(e.toString());
        } else frag = enc(t);
        return base + "#:~:text=" + frag;
    }

    private static String enc(String s) {
        return Uri.encode(s).replace("-", "%2D").replace(",", "%2C").replace("&", "%26");
    }
}
