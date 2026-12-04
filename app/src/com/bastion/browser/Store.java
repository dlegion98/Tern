package com.bastion.browser;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** All persistent browser state: Spaces, tabs, settings, library and Boosts. */
final class Store {
    static final String HOME = "bastion://home";

    static final class Tab {
        String id = UUID.randomUUID().toString();
        String url = HOME;
        String title = "";
        long lastActive = System.currentTimeMillis();
        boolean pinned;
        String pinnedUrl;   // the page the tab was pinned on: "Back to pinned page" returns here

        /** Pins or unpins, remembering which page it was pinned on. */
        void pin(boolean on) { pinned = on; pinnedUrl = on && !HOME.equals(url) ? url : null; }

        JSONObject json() throws Exception {
            JSONObject o = new JSONObject().put("id", id).put("url", url).put("title", title)
                    .put("t", lastActive).put("pin", pinned);
            if (pinned && pinnedUrl != null) o.put("pu", pinnedUrl);
            return o;
        }

        static Tab from(JSONObject o) {
            Tab t = new Tab();
            t.id = o.optString("id", t.id);
            t.url = o.optString("url", HOME);
            t.title = o.optString("title", "");
            t.lastActive = o.optLong("t", t.lastActive);
            t.pinned = o.optBoolean("pin");
            t.pinnedUrl = t.pinned ? o.optString("pu", t.url) : null;
            return t;
        }
    }

    static final class Fav {
        String title, url;
        String icon; // optional symbol chosen by you
        Fav(String title, String url) { this.title = title; this.url = url; }
    }

    static final class Space {
        String id = UUID.randomUUID().toString();
        String name;
        int color;
        boolean locked;      // requires device unlock to view
        boolean isPrivate;   // no history, tabs not kept across restarts
        final List<Tab> tabs = new ArrayList<>();
        final List<Fav> favs = new ArrayList<>();
        String currentTab;

        Tab current() {
            for (Tab t : tabs) if (t.id.equals(currentTab)) return t;
            return tabs.isEmpty() ? null : tabs.get(0);
        }
    }

    static final class Item { // history, archive, downloads, offline pages
        String title, url, extra;
        long time;
        Item(String title, String url, String extra, long time) {
            this.title = title; this.url = url; this.extra = extra; this.time = time;
        }
    }

    final List<Space> spaces = new ArrayList<>();
    int currentSpace;
    final List<Item> history = new ArrayList<>();
    final List<Item> archive = new ArrayList<>();
    final List<Item> downloads = new ArrayList<>();
    final List<Item> offline = new ArrayList<>();
    final List<Item> bookmarks = new ArrayList<>();
    /** Chrome-style reading list; extra is "read" once opened. */
    final List<Item> reading = new ArrayList<>();
    final Set<String> shieldAllow = new HashSet<>();
    JSONObject boosts = new JSONObject();

    // settings
    String searchPos = "bottom"; // "bottom" | "sidebar"
    int engine = 0;
    int shieldLevel = 1;          // 0 off, 1 standard, 2 strict
    boolean cookieBanners = true;
    boolean httpsUpgrade = true;
    boolean block3pCookies = true;
    boolean darkPages = false;
    int theme = 0;               // 0 follow system, 1 light, 2 dark (AMOLED)
    int archiveHours = 12;        // 0 = never
    long statAds, statTrackers, statBytes;
    boolean splitOn;
    float splitRatio = 0.5f;
    boolean sidebarDocked = true;
    int sidebarWidth = 280;      // dp, docked sidebar on unfolded screens
    boolean suggestions = true, fingerprint = true, gpc = true, bgPlay = true, pullRefresh = true, forceZoom = false;
    int textScale = 100;
    JSONArray userScripts = new JSONArray(), customLists = new JSONArray(), myBlocked = new JSONArray();
    boolean cosmetic = true, ytSkip = true, wallpaper = false, fullscreen = false, clearOnExit = false, dataSaver = false, tabsGrid = true;
    String customEngine = "";
    JSONObject sites = new JSONObject();                       // host -> per-site settings
    final java.util.Map<String, Integer> blockedDomains = new java.util.HashMap<>(), blockedSites = new java.util.HashMap<>();
    long reportSince = System.currentTimeMillis();

    /** "@yt cats" style search shortcuts (Firefox/Chrome keyword search). */
    static final String[][] SHORTCUTS = {
            {"g", "Google", "https://www.google.com/search?q="}, {"ddg", "DuckDuckGo", "https://duckduckgo.com/?q="},
            {"b", "Bing", "https://www.bing.com/search?q="}, {"brave", "Brave Search", "https://search.brave.com/search?q="},
            {"yt", "YouTube", "https://m.youtube.com/results?search_query="}, {"wiki", "Wikipedia", "https://en.m.wikipedia.org/wiki/Special:Search?search="},
            {"maps", "Google Maps", "https://www.google.com/maps/search/"}, {"img", "Google Images", "https://www.google.com/search?tbm=isch&q="},
            {"news", "Google News", "https://news.google.com/search?q="}, {"r", "Reddit", "https://www.reddit.com/search/?q="},
            {"gh", "GitHub", "https://github.com/search?q="}, {"so", "Stack Overflow", "https://stackoverflow.com/search?q="},
            {"mdn", "MDN Web Docs", "https://developer.mozilla.org/en-US/search?q="}, {"amz", "Amazon", "https://www.amazon.co.uk/s?k="},
            {"ebay", "eBay", "https://www.ebay.co.uk/sch/i.html?_nkw="}, {"x", "X", "https://x.com/search?q="},
            {"tr", "Google Translate", "https://translate.google.com/?sl=auto&text="}};
    static final String[] SUGGEST_URLS = {
            "https://suggestqueries.google.com/complete/search?client=firefox&q=", "https://duckduckgo.com/ac/?type=list&q=",
            "https://api.bing.com/osjson.aspx?query=", "https://search.brave.com/api/suggest?q=",
            "https://duckduckgo.com/ac/?type=list&q=", "https://duckduckgo.com/ac/?type=list&q="};

    static String[] shortcut(String key) {
        for (String[] s : SHORTCUTS) if (s[0].equalsIgnoreCase(key)) return s;
        return null;
    }

    /** Search engine name / URL, including a custom engine ("https://example.com/search?q=%s"). */
    String engineName() { return engine >= ENGINE_NAMES.length ? (customEngine.isEmpty() ? "Custom" : Ui.host(customEngine)) : ENGINE_NAMES[engine]; }

    String engineUrl() {
        if (engine >= ENGINE_URLS.length) return customEngine.isEmpty() ? ENGINE_URLS[0] : (customEngine.contains("%s") ? customEngine.substring(0, customEngine.indexOf("%s")) : customEngine);
        return ENGINE_URLS[engine];
    }

    String engineSuffix() { return engine >= ENGINE_URLS.length && customEngine.contains("%s") ? customEngine.substring(customEngine.indexOf("%s") + 2) : ""; }

    String suggestUrl() { return engine >= SUGGEST_URLS.length ? SUGGEST_URLS[1] : SUGGEST_URLS[engine]; }

    static final String[] ENGINE_NAMES = {"Google", "DuckDuckGo", "Bing", "Brave Search", "Startpage", "Ecosia"};
    static final String[] ENGINE_URLS = {
            "https://www.google.com/search?q=", "https://duckduckgo.com/?q=", "https://www.bing.com/search?q=",
            "https://search.brave.com/search?q=", "https://www.startpage.com/do/search?q=", "https://www.ecosia.org/search?q="};

    private final SharedPreferences prefs;

    Store(Context c) {
        prefs = c.getSharedPreferences("bastion", Context.MODE_PRIVATE);
        load();
    }

    Space space() {
        if (currentSpace < 0 || currentSpace >= spaces.size()) currentSpace = 0;
        return spaces.get(currentSpace);
    }

    Tab newTab(Space s, String url) {
        Tab t = new Tab();
        t.url = url;
        s.tabs.add(t);
        s.currentTab = t.id;
        return t;
    }

    Space spaceOf(Tab t) {
        for (Space s : spaces) if (s.tabs.contains(t)) return s;
        return null;
    }

    Tab findTab(String id) {
        for (Space s : spaces) for (Tab t : s.tabs) if (t.id.equals(id)) return t;
        return null;
    }

    void addHistory(String title, String url) {
        if (url == null || url.startsWith("bastion:") || url.startsWith("about:") || url.startsWith("data:")) return;
        if (!history.isEmpty() && history.get(0).url.equals(url)) {
            history.get(0).title = title;
            return;
        }
        history.add(0, new Item(title, url, null, System.currentTimeMillis()));
        while (history.size() > 1500) history.remove(history.size() - 1);
    }

    /** Per-site settings: js, popups, desktop, forget, zoom, camera, mic, location. */
    JSONObject site(String host) {
        JSONObject b = sites.optJSONObject(host);
        if (b == null) {
            b = new JSONObject();
            try { sites.put(host, b); } catch (Exception ignored) {}
        }
        return b;
    }

    JSONObject siteIfAny(String host) { return host == null ? null : sites.optJSONObject(host); }

    void recordBlock(String domain, String site) {
        synchronized (blockedDomains) {
            Integer d = blockedDomains.get(domain);
            blockedDomains.put(domain, d == null ? 1 : d + 1);
            if (site != null && !site.isEmpty()) {
                Integer s2 = blockedSites.get(site);
                blockedSites.put(site, s2 == null ? 1 : s2 + 1);
            }
        }
    }

    private static JSONObject top(java.util.Map<String, Integer> m, int n) throws Exception {
        List<java.util.Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        java.util.Collections.sort(l, new java.util.Comparator<java.util.Map.Entry<String, Integer>>() {
            public int compare(java.util.Map.Entry<String, Integer> a, java.util.Map.Entry<String, Integer> b) { return b.getValue() - a.getValue(); }
        });
        JSONObject o = new JSONObject();
        for (int i = 0; i < Math.min(n, l.size()); i++) o.put(l.get(i).getKey(), l.get(i).getValue());
        return o;
    }

    private static void readCounts(JSONObject o, java.util.Map<String, Integer> into) {
        if (o == null) return;
        Iterator<String> it = o.keys();
        while (it.hasNext()) { String k = it.next(); into.put(k, o.optInt(k)); }
    }

    JSONObject boost(String host) {
        JSONObject b = boosts.optJSONObject(host);
        if (b == null) {
            b = new JSONObject();
            try { boosts.put(host, b); } catch (Exception ignored) {}
        }
        return b;
    }

    /** Moves stale, unpinned tabs into the archive. Returns ids that were archived. */
    List<String> autoArchive() { return autoArchive(java.util.Collections.<String>emptySet()); }

    /** [keep]: tabs that must stay open (e.g. with a form you haven't sent). */
    List<String> autoArchive(java.util.Set<String> keep) {
        List<String> gone = new ArrayList<>();
        if (archiveHours <= 0) return gone;
        long cutoff = System.currentTimeMillis() - archiveHours * 3600000L;
        for (Space s : spaces) {
            Iterator<Tab> it = s.tabs.iterator();
            while (it.hasNext()) {
                Tab t = it.next();
                if (!t.pinned && t.lastActive < cutoff && !t.id.equals(s.currentTab) && !keep.contains(t.id)) {
                    if (!HOME.equals(t.url) && !s.isPrivate)
                        archive.add(0, new Item(Ui.prettyName(t.title, t.url), t.url, s.name, System.currentTimeMillis()));
                    gone.add(t.id);
                    it.remove();
                }
            }
        }
        while (archive.size() > 500) archive.remove(archive.size() - 1);
        return gone;
    }

    // ---------- persistence ----------

    private void defaults() {
        Space p = new Space();
        p.name = "Personal";
        p.color = Ui.SPACE_COLORS[0];
        String[][] f = {{"Google", "https://www.google.com"}, {"YouTube", "https://m.youtube.com"},
                {"Wikipedia", "https://en.m.wikipedia.org"}, {"BBC Sport", "https://www.bbc.co.uk/sport"},
                {"GitHub", "https://github.com"}, {"Reddit", "https://www.reddit.com"},
                {"Amazon", "https://www.amazon.co.uk"}, {"Gmail", "https://mail.google.com"}};
        for (String[] x : f) p.favs.add(new Fav(x[0], x[1]));
        newTab(p, HOME);
        Space w = new Space();
        w.name = "Work";
        w.color = Ui.SPACE_COLORS[1];
        w.favs.add(new Fav("GitHub", "https://github.com"));
        w.favs.add(new Fav("Calendar", "https://calendar.google.com"));
        newTab(w, HOME);
        Space pr = new Space();
        pr.name = "Private";
        pr.color = Ui.SPACE_COLORS[3];
        pr.locked = true;
        pr.isPrivate = true;
        newTab(pr, HOME);
        spaces.add(p);
        spaces.add(w);
        spaces.add(pr);
    }

    private void load() {
        String raw = prefs.getString("state", null);
        if (raw == null) { defaults(); return; }
        try {
            JSONObject o = new JSONObject(raw);
            JSONArray sp = o.getJSONArray("spaces");
            for (int i = 0; i < sp.length(); i++) {
                JSONObject so = sp.getJSONObject(i);
                Space s = new Space();
                s.id = so.optString("id", s.id);
                s.name = so.optString("name", "Space");
                s.color = so.optInt("color", Ui.SPACE_COLORS[0]);
                s.locked = so.optBoolean("locked");
                s.isPrivate = so.optBoolean("private");
                s.currentTab = so.optString("cur", null);
                if (!s.isPrivate) {
                    JSONArray ts = so.optJSONArray("tabs");
                    if (ts != null) for (int j = 0; j < ts.length(); j++) s.tabs.add(Tab.from(ts.getJSONObject(j)));
                }
                JSONArray fs = so.optJSONArray("favs");
                if (fs != null) for (int j = 0; j < fs.length(); j++) {
                    JSONObject fo = fs.getJSONObject(j);
                    Fav nf = new Fav(fo.optString("title"), fo.optString("url"));
                    nf.icon = fo.optString("icon", null);
                    s.favs.add(nf);
                }
                if (s.tabs.isEmpty()) newTab(s, HOME);
                spaces.add(s);
            }
            currentSpace = o.optInt("curSpace", 0);
            readItems(o.optJSONArray("history"), history);
            readItems(o.optJSONArray("archive"), archive);
            readItems(o.optJSONArray("downloads"), downloads);
            readItems(o.optJSONArray("offline"), offline);
            readItems(o.optJSONArray("bookmarks"), bookmarks);
            readItems(o.optJSONArray("reading"), reading);
            JSONArray al = o.optJSONArray("allow");
            if (al != null) for (int i = 0; i < al.length(); i++) shieldAllow.add(al.getString(i));
            JSONObject b = o.optJSONObject("boosts");
            if (b != null) boosts = b;
            JSONObject si = o.optJSONObject("sites");
            if (si != null) sites = si;
            readCounts(o.optJSONObject("blockedDomains"), blockedDomains);
            readCounts(o.optJSONObject("blockedSites"), blockedSites);
            reportSince = o.optLong("reportSince", reportSince);
            if (o.optJSONArray("userScripts") != null) userScripts = o.optJSONArray("userScripts");
            if (o.optJSONArray("customLists") != null) customLists = o.optJSONArray("customLists");
            if (o.optJSONArray("myBlocked") != null) myBlocked = o.optJSONArray("myBlocked");
            JSONObject st = o.optJSONObject("settings");
            if (st != null) {
                searchPos = st.optString("searchPos", searchPos);
                engine = st.optInt("engine", engine);
                shieldLevel = st.optInt("shield", shieldLevel);
                cookieBanners = st.optBoolean("cookies", cookieBanners);
                httpsUpgrade = st.optBoolean("https", httpsUpgrade);
                block3pCookies = st.optBoolean("3p", block3pCookies);
                darkPages = st.optBoolean("dark", darkPages);
                theme = st.optInt("theme", theme);
                archiveHours = st.optInt("archive", archiveHours);
                statAds = st.optLong("ads");
                statTrackers = st.optLong("trackers");
                statBytes = st.optLong("bytes");
                splitOn = st.optBoolean("split");
                splitRatio = (float) st.optDouble("ratio", 0.5);
                sidebarDocked = st.optBoolean("docked", true);
                sidebarWidth = st.optInt("sideW", sidebarWidth);
                suggestions = st.optBoolean("suggest", suggestions);
                fingerprint = st.optBoolean("fp", fingerprint);
                gpc = st.optBoolean("gpc", gpc);
                bgPlay = st.optBoolean("bgPlay", bgPlay);
                pullRefresh = st.optBoolean("pull", pullRefresh);
                forceZoom = st.optBoolean("forceZoom", forceZoom);
                textScale = st.optInt("textScale", textScale);
                cosmetic = st.optBoolean("cosmetic", cosmetic);
                ytSkip = st.optBoolean("ytSkip", ytSkip);
                wallpaper = st.optBoolean("wallpaper", wallpaper);
                fullscreen = st.optBoolean("fullscreen", fullscreen);
                clearOnExit = st.optBoolean("clearOnExit", clearOnExit);
                dataSaver = st.optBoolean("dataSaver", dataSaver);
                tabsGrid = st.optBoolean("tabsGrid", tabsGrid);
                customEngine = st.optString("customEngine", customEngine);
            }
        } catch (Exception e) {
            spaces.clear();
            defaults();
        }
        if (spaces.isEmpty()) defaults();
    }

    private static void readItems(JSONArray a, List<Item> into) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) into.add(new Item(o.optString("title"), o.optString("url"), o.optString("extra", null), o.optLong("t")));
        }
    }

    private static JSONArray writeItems(List<Item> items) throws Exception {
        JSONArray a = new JSONArray();
        for (Item it : items) a.put(new JSONObject().put("title", it.title).put("url", it.url).put("extra", it.extra).put("t", it.time));
        return a;
    }

    void save() {
        try {
            JSONObject o = new JSONObject();
            JSONArray sp = new JSONArray();
            for (Space s : spaces) {
                JSONObject so = new JSONObject().put("id", s.id).put("name", s.name).put("color", s.color)
                        .put("locked", s.locked).put("private", s.isPrivate).put("cur", s.currentTab);
                JSONArray ts = new JSONArray();
                if (!s.isPrivate) for (Tab t : s.tabs) ts.put(t.json());
                so.put("tabs", ts);
                JSONArray fs = new JSONArray();
                for (Fav f : s.favs) fs.put(new JSONObject().put("title", f.title).put("url", f.url).put("icon", f.icon));
                so.put("favs", fs);
                sp.put(so);
            }
            o.put("spaces", sp).put("curSpace", currentSpace);
            o.put("history", writeItems(history)).put("archive", writeItems(archive))
                    .put("downloads", writeItems(downloads)).put("offline", writeItems(offline)).put("bookmarks", writeItems(bookmarks)).put("reading", writeItems(reading));
            JSONArray al = new JSONArray();
            for (String h : shieldAllow) al.put(h);
            o.put("allow", al).put("boosts", boosts).put("sites", sites).put("reportSince", reportSince)
                    .put("userScripts", userScripts).put("customLists", customLists).put("myBlocked", myBlocked);
            synchronized (blockedDomains) {
                o.put("blockedDomains", top(blockedDomains, 400)).put("blockedSites", top(blockedSites, 200));
            }
            o.put("settings", new JSONObject().put("searchPos", searchPos).put("engine", engine)
                    .put("shield", shieldLevel).put("cookies", cookieBanners).put("https", httpsUpgrade)
                    .put("3p", block3pCookies).put("dark", darkPages).put("theme", theme).put("archive", archiveHours)
                    .put("ads", statAds).put("trackers", statTrackers).put("bytes", statBytes)
                    .put("split", splitOn).put("ratio", splitRatio).put("docked", sidebarDocked).put("sideW", sidebarWidth)
                    .put("suggest", suggestions).put("fp", fingerprint).put("gpc", gpc).put("bgPlay", bgPlay)
                    .put("pull", pullRefresh).put("forceZoom", forceZoom).put("textScale", textScale)
                    .put("cosmetic", cosmetic).put("ytSkip", ytSkip).put("wallpaper", wallpaper).put("fullscreen", fullscreen)
                    .put("clearOnExit", clearOnExit).put("dataSaver", dataSaver).put("tabsGrid", tabsGrid).put("customEngine", customEngine));
            prefs.edit().putString("state", o.toString()).apply();
        } catch (Exception ignored) {
        }
    }
}
