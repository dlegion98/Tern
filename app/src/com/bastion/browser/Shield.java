package com.bastion.browser;

import android.content.Context;
import android.webkit.WebResourceResponse;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Network-level ad and tracker blocking plus cosmetic and cookie-banner CSS. */
final class Shield {
    private volatile Set<String> domains = new HashSet<>();
    volatile boolean ready;
    volatile int listSize;
    volatile long listUpdated;
    private final Context ctx;

    static final String[] TRACKER_WORDS = {"analytics", "track", "metric", "pixel", "stats", "telemetry", "collect", "beacon", "insight", "tagmanager", "hotjar", "segment", "mixpanel", "clarity"};
    static final String[] STRICT_WORDS = {"ads.", "ad.", "adserver", "adservice", "doubleclick", "adsystem", "advert", "banner", "popunder", "taboola", "outbrain", "criteo", "pubmatic", "rubicon", "amazon-adsystem", "moatads"};

    static final String COSMETIC_CSS =
            "ins.adsbygoogle,.adsbygoogle,[id^='google_ads_'],[id^='div-gpt-ad'],[id^='gpt-ad'],amp-ad,amp-embed[type='taboola'],"
            + "[data-ad-slot],[data-google-query-id],.ad-slot,.ad-banner,.ad-container,.adContainer,.advert,.advertisement,"
            + ".ad-unit,.adunit,.ad-wrapper,.sponsored-content,.trc_rbox_container,.OUTBRAIN,[id^='taboola-'],"
            + "iframe[src*='doubleclick.net'],iframe[src*='googlesyndication'],div[aria-label='Advertisement']"
            + "{display:none!important;}";

    /**
     * Hides cookie pop-ups, but only once Tern has answered them for you ("reject" / "necessary only"):
     * consent.js then adds the "tern-cmp-ok" class. A pop-up Tern can't answer stays on screen so you can,
     * because many sites stay locked until you do.
     */
    static final String COOKIE_CSS = scoped(COOKIE_CSS_RAW());

    private static String scoped(String css) {
        int brace = css.indexOf('{');
        String sel = css.substring(0, brace), rest = css.substring(brace);
        StringBuilder b = new StringBuilder();
        for (String one : sel.split(",")) { if (b.length() > 0) b.append(','); b.append("html.tern-cmp-ok ").append(one.trim()); }
        int end = rest.indexOf('}') + 1;
        return b + rest.substring(0, end) + rest.substring(end).replace("html.sp-message-open", "html.tern-cmp-ok.sp-message-open").replace("body.", "html.tern-cmp-ok body.").replace(",html.cmp-open", ",html.tern-cmp-ok.cmp-open");
    }

    private static String COOKIE_CSS_RAW() { return COOKIE_CSS_LIST; }

    private static final String COOKIE_CSS_LIST =
            "#onetrust-consent-sdk,#onetrust-banner-sdk,.onetrust-pc-dark-filter,#CybotCookiebotDialog,#CybotCookiebotDialogBodyUnderlay,"
            + ".fc-consent-root,#usercentrics-root,.qc-cmp2-container,#didomi-host,#didomi-popup,.cc-window,.cc-banner,#cookie-notice,"
            + "#cookie-banner,.cookie-banner,#cookieConsent,.cookie-consent,#gdpr-banner,.gdpr-banner,[id^='sp_message_container'],"
            + "#truste-consent-track,.truste_overlay,.truste_box_overlay,#cmpbox,#cmpbox2,.cmp-root,#consent-banner,.consent-banner,"
            + "[aria-label='Cookie banner'],[aria-describedby='cookieconsent:desc']{display:none!important;}"
            + "html.sp-message-open,body.didomi-popup-open,body.modal-open-cookie,html.cmp-open{overflow:auto!important;}";

    private static Shield instance;
    volatile Set<String> mine = new HashSet<>();   // domains the user blocked themselves

    static synchronized Shield shared(Context c) {
        if (instance == null) instance = new Shield(c);
        return instance;
    }

    void setMine(org.json.JSONArray a) {
        Set<String> s = new HashSet<>();
        if (a != null) for (int i = 0; i < a.length(); i++) s.add(a.optString(i).toLowerCase());
        mine = s;
    }

    private Shield(Context c) {
        ctx = c.getApplicationContext();
        new Thread(new Runnable() {
            public void run() { load(); }
        }, "shield-load").start();
    }

    private File updatedFile() { return new File(ctx.getFilesDir(), "blocklist-updated.txt"); }

    private void load() {
        Set<String> s = new HashSet<>(160000);
        try {
            File up = updatedFile();
            InputStream in = up.exists() ? new FileInputStream(up) : ctx.getAssets().open("blocklist.txt");
            if (up.exists()) listUpdated = up.lastModified();
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1 << 16);
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) s.add(line);
            }
            r.close();
        } catch (Exception ignored) {
        }
        domains = s;
        listSize = s.size();
        ready = true;
    }

    /** Returns "ad", "tracker" or null if allowed. */
    /** Cookie-consent tools. Never blocked: without them a site's cookie pop-up can't be answered and the page stays locked. */
    private static final String[] CONSENT_HOSTS = {"cookielaw.org", "onetrust.com", "cookiebot.com", "cookiebot.eu", "consensu.org", "didomi.io",
            "privacy-mgmt.com", "sourcepoint.com", "usercentrics.eu", "usercentrics.com", "trustarc.com", "truste.com", "iubenda.com",
            "cookiefirst.com", "cookieyes.com", "cdn-cookieyes.com", "osano.com", "termly.io", "quantcast.com", "consentmanager.net",
            "cookiehub.eu", "cookie-script.com", "civiccomputing.com", "axept.io", "ketch.com", "transcend.io", "uniconsent.com", "inmobi.com"};

    /** Widevine / PlayReady licence and key servers used by streaming sites. */
    static boolean drmHost(String h) {
        return h.contains("widevine") || h.contains("playready") || h.startsWith("license.") || h.startsWith("licence.") || h.startsWith("drm.")
                || h.contains(".drm.") || h.startsWith("lic.") || h.endsWith("drmtoday.com") || h.endsWith("ezdrm.com") || h.endsWith("axprod.net")
                || h.endsWith("vudrm.tech") || h.endsWith("pallycon.com") || h.endsWith("buydrm.com") || h.endsWith("expressplay.com");
    }

    static boolean consentHost(String h) {
        for (String c : CONSENT_HOSTS) if (h.equals(c) || h.endsWith("." + c)) return true;
        return false;
    }

    String classify(String host, String pageHost, int level) {
        if (level == 0 || host == null || host.isEmpty()) return null;
        String h = host.toLowerCase();
        if (consentHost(h)) return null;
        if (drmHost(h)) return null;   // licence servers for protected video must never be blocked
        if (pageHost != null && !pageHost.isEmpty() && sameSite(h, pageHost) && level < 2) {
            // first-party requests are only blocked when the exact host is listed
            if (!domains.contains(h)) return null;
        }
        boolean hit = false;
        String d = h;
        if (!mine.isEmpty()) {
            String m = h;
            for (int g = 0; m != null && g < 6; g++) {
                if (mine.contains(m)) return "ad";
                int dot = m.indexOf('.');
                m = dot < 0 ? null : m.substring(dot + 1);
            }
        }
        int guard = 0;
        while (d != null && guard++ < 6) {
            if (domains.contains(d)) { hit = true; break; }
            int dot = d.indexOf('.');
            if (dot < 0 || d.indexOf('.', dot + 1) < 0) break;
            d = d.substring(dot + 1);
        }
        if (!hit && level >= 2 && (pageHost == null || !sameSite(h, pageHost))) {
            for (String w : STRICT_WORDS) if (h.contains(w)) { hit = true; break; }
            if (!hit) for (String w : TRACKER_WORDS) if (h.contains(w)) { hit = true; break; }
        }
        if (!hit) return null;
        for (String w : TRACKER_WORDS) if (h.contains(w)) return "tracker";
        return "ad";
    }

    static boolean sameSite(String a, String b) {
        return base(a).equals(base(b));
    }

    static String base(String h) {
        if (h == null) return "";
        String[] p = h.split("\\.");
        if (p.length <= 2) return h;
        String last2 = p[p.length - 2] + "." + p[p.length - 1];
        // handle common two-part public suffixes such as co.uk / com.au
        if (p[p.length - 2].length() <= 3 && p[p.length - 1].length() == 2 && p.length >= 3)
            return p[p.length - 3] + "." + last2;
        return last2;
    }

    /**
     * A blocked frame (chat widgets, ad frames…): an empty page that tells the site's page it was blocked, so
     * Tern can remove the container it sat in instead of leaving an invisible layer that swallows your taps.
     */
    static WebResourceResponse blockedFrame() {
        byte[] b = "<!doctype html><script>try{parent.postMessage('__tern_blocked_frame','*')}catch(e){}</script>".getBytes();
        WebResourceResponse r = new WebResourceResponse("text/html", "utf-8", new ByteArrayInputStream(b));
        try { r.setStatusCodeAndReasonPhrase(200, "OK"); } catch (Exception ignored) {}
        return r;
    }

    static WebResourceResponse empty() {
        WebResourceResponse r = new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        try {
            java.util.Map<String, String> h = new java.util.HashMap<>();
            h.put("Access-Control-Allow-Origin", "*");
            r.setResponseHeaders(h);
            r.setStatusCodeAndReasonPhrase(200, "OK");
        } catch (Exception ignored) {}
        return r;
    }

    /** Downloads fresh copies of the filter lists. Runs on a background thread. */
    String update() { return update(null); }

    /** Downloads the built-in lists plus any lists the user added (hosts files or ||domain^ lists). */
    String update(org.json.JSONArray custom) {
        Set<String> s = new TreeSet<>();
        int sources = 0;
        if (custom != null) for (int i = 0; i < custom.length(); i++) {
            try {
                String text = fetch(custom.getString(i));
                Pattern abp = Pattern.compile("^\\|\\|([a-z0-9.\\-]+)\\^.*$");
                for (String line : text.split("\n")) {
                    String l = line.trim().toLowerCase();
                    if (l.isEmpty() || l.startsWith("#") || l.startsWith("!")) continue;
                    Matcher m = abp.matcher(l);
                    if (m.matches()) { s.add(m.group(1)); continue; }
                    String[] parts = l.split("\\s+");
                    if (parts.length >= 2 && (parts[0].equals("0.0.0.0") || parts[0].equals("127.0.0.1")) && parts[1].contains(".")) s.add(parts[1]);
                    else if (parts.length == 1 && parts[0].matches("[a-z0-9.\\-]+\\.[a-z]{2,}")) s.add(parts[0]);
                }
                sources++;
            } catch (Exception ignored) {}
        }
        try {
            String hosts = fetch("https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts");
            for (String line : hosts.split("\n")) {
                String l = line.trim();
                int hash = l.indexOf('#');
                if (hash >= 0) l = l.substring(0, hash).trim();
                String[] parts = l.split("\\s+");
                if (parts.length >= 2 && (parts[0].equals("0.0.0.0") || parts[0].equals("127.0.0.1"))
                        && parts[1].contains(".") && !parts[1].equals("0.0.0.0")) s.add(parts[1].toLowerCase());
            }
            sources++;
        } catch (Exception ignored) {}
        try {
            String ads = fetch("https://raw.githubusercontent.com/easylist/easylist/master/easylist/easylist_adservers.txt");
            Pattern p = Pattern.compile("^\\|\\|([a-z0-9.\\-]+)\\^(\\$third-party)?$");
            for (String line : ads.split("\n")) {
                Matcher m = p.matcher(line.trim());
                if (m.matches()) s.add(m.group(1));
            }
            sources++;
        } catch (Exception ignored) {}
        if (s.size() < 1000) return "Couldn't reach the filter list servers. Try again later.";
        try {
            File tmp = new File(ctx.getFilesDir(), "blocklist.tmp");
            OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            for (String d : s) { w.write(d); w.write('\n'); }
            w.close();
            if (!tmp.renameTo(updatedFile())) return "Couldn't save the filter lists.";
        } catch (Exception e) {
            return "Couldn't save the filter lists.";
        }
        load();
        return "Filter lists updated: " + String.format("%,d", listSize) + " domains from " + sources + " lists.";
    }

    static String fetch(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        InputStream in = c.getInputStream();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[1 << 15];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }
}
