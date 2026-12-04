package com.bastion.browser;

import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Message;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Live Chrome-extension runtime: background pages / service workers in hidden WebViews, pop-ups, options and
 * side panels, message passing and ports between every context, and the browser-side half of the chrome.* APIs.
 */
final class ExtRuntime {
    static final String TAG = "BastionExt";

    /** A JavaScript context: a tab, or one of an extension's own pages. */
    static final class Ctx {
        final String kind;   // tab | background | offscreen | popup | page
        final String tabId;  // for tabs
        final String extId;  // for extension pages
        WebView w;
        Runnable onLoad;
        Ctx(String kind, String tabId, String extId) { this.kind = kind; this.tabId = tabId; this.extId = extId; }
    }

    static final class End {
        final WebView w;
        final boolean content;
        final String tabId;
        End(WebView w, boolean content, String tabId) { this.w = w; this.content = content; this.tabId = tabId; }
    }

    static final class Port {
        final String id, ext;
        End a, b;
        Port(String id, String ext) { this.id = id; this.ext = ext; }
    }

    static final class Pending {
        Ctx caller;
        String cbId;
        int remaining;
        boolean any, done;
    }

    final MainActivity a;
    final Ext ext;
    final FrameLayout host;
    final Map<String, Ctx> backgrounds = new HashMap<>(), offscreens = new HashMap<>();
    final List<Ctx> pages = new ArrayList<>();
    final Map<String, Port> ports = new HashMap<>();
    final Map<String, Pending> pending = new HashMap<>();
    final Map<String, Object[]> execs = new HashMap<>();
    final Map<String, JSONObject> actions = new HashMap<>();
    final Map<String, JSONArray> menus = new HashMap<>();
    final Map<String, String> sidePanels = new HashMap<>();
    final Map<String, Integer> tabInts = new HashMap<>();
    final Map<Integer, String> intTabs = new HashMap<>();
    final Map<String, Set<String>> allowAll = new HashMap<>();
    private int nextTab = 1, nextDownload = 1;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    ExtRuntime(MainActivity a, Ext ext) {
        this.a = a;
        this.ext = ext;
        host = new FrameLayout(a);
        host.setAlpha(0f);
        host.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    // ------------------------------------------------------------------ lifecycle

    void startAll() {
        // rules load straight away (off the UI thread); background pages start once the first page is on screen
        for (final Ext.Extension e : new ArrayList<>(ext.list)) if (e.enabled) pool.execute(new Runnable() { public void run() { ext.loadDnr(e); } });
        a.ui.postDelayed(new Runnable() {
            public void run() { for (Ext.Extension e : new ArrayList<>(ext.list)) if (e.enabled) start(e); }
        }, 700);
    }

    void start(final Ext.Extension e) {
        pool.execute(new Runnable() { public void run() { ext.loadDnr(e); } });
        if (e.background != null && !backgrounds.containsKey(e.id)) {
            Ctx c = new Ctx("background", null, e.id);
            WebView w = makeWebView(c);
            backgrounds.put(e.id, c);
            host.addView(w, new FrameLayout.LayoutParams(1, 1));
            w.loadUrl(e.origin() + e.background.replaceFirst("^/", ""));
        }
    }

    void stop(Ext.Extension e) {
        Ctx bg = backgrounds.remove(e.id);
        if (bg != null) destroy(bg);
        Ctx off = offscreens.remove(e.id);
        if (off != null) destroy(off);
        for (Ctx p : new ArrayList<>(pages)) if (e.id.equals(p.extId)) a.panels.closeExtPage(p.w);
        for (Port p : new ArrayList<>(ports.values())) if (p.ext.equals(e.id)) disconnect(p, null);
        actions.remove(e.id);
        menus.remove(e.id);
    }

    void restart(Ext.Extension e) {
        stop(e);
        if (e.enabled) start(e);
    }

    private void destroy(Ctx c) {
        dropPorts(c.w);
        MainActivity.detach(c.w);
        try { c.w.destroy(); } catch (Exception ignored) {}
    }

    WebView makeWebView(final Ctx c) {
        WebView w = new WebView(new android.view.ContextThemeWrapper(a, Ui.dark
                ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(MainActivity.userAgent(s.getUserAgentString(), false));
        w.setBackgroundColor(Ui.CARD);
        w.addJavascriptInterface(new Bridge(c), ext.bridgeName);
        w.setWebViewClient(new ExtClient(c));
        w.setWebChromeClient(new ExtChrome(c));
        c.w = w;
        return w;
    }

    /** Opens one of an extension's pages (pop-up, options, side panel) in a visible WebView. */
    WebView openPage(Ext.Extension e, String path, String kind) {
        Ctx c = new Ctx(kind, null, e.id);
        WebView w = makeWebView(c);
        pages.add(c);
        w.loadUrl(e.origin() + path.replaceFirst("^/", ""));
        return w;
    }

    void closePage(WebView w) {
        for (Iterator<Ctx> it = pages.iterator(); it.hasNext(); ) {
            Ctx c = it.next();
            if (c.w == w) { it.remove(); destroy(c); }
        }
    }

    Object bridgeFor(WebView w, Store.Tab t) {
        Ctx c = new Ctx("tab", t.id, null);
        c.w = w;
        return new Bridge(c);
    }

    // ------------------------------------------------------------------ tabs as Chrome sees them

    int tabInt(String id) {
        Integer i = tabInts.get(id);
        if (i == null) { i = nextTab++; tabInts.put(id, i); intTabs.put(i, id); }
        return i;
    }

    Store.Tab tabFor(Object tabId) {
        if (tabId == null || JSONObject.NULL.equals(tabId)) return a.currentTab();
        int n;
        try { n = ((Number) tabId).intValue(); } catch (Exception ex) { try { n = Integer.parseInt(String.valueOf(tabId)); } catch (Exception e2) { return null; } }
        String id = intTabs.get(n);
        return id == null ? null : a.store.findTab(id);
    }

    String chromeUrl(Store.Tab t) {
        return Store.HOME.equals(t.url) ? "chrome://newtab/" : t.url;
    }

    JSONObject tabJson(Store.Tab t) {
        JSONObject o = new JSONObject();
        try {
            Store.Space s = a.store.spaceOf(t);
            Store.Tab cur = a.currentTab();
            o.put("id", tabInt(t.id)).put("index", s == null ? 0 : s.tabs.indexOf(t)).put("windowId", 1)
                    .put("active", t == cur).put("highlighted", t == cur).put("selected", t == cur).put("pinned", t.pinned)
                    .put("incognito", s != null && s.isPrivate).put("url", chromeUrl(t)).put("title", Ui.prettyName(t.title, t.url))
                    .put("status", "complete").put("favIconUrl", "").put("discarded", !a.webviews.containsKey(t.id))
                    .put("autoDiscardable", true).put("groupId", -1).put("audible", false)
                    .put("mutedInfo", new JSONObject().put("muted", false)).put("width", a.root.getWidth()).put("height", a.root.getHeight());
        } catch (Exception ignored) {}
        return o;
    }

    List<Store.Tab> visibleTabs() {
        List<Store.Tab> l = new ArrayList<>();
        for (Store.Space s : a.store.spaces) {
            if (s.locked && !a.unlocked.contains(s.id)) continue;
            l.addAll(s.tabs);
        }
        return l;
    }

    // ------------------------------------------------------------------ browser events -> extensions

    private boolean anyRunning() { return !backgrounds.isEmpty() || !pages.isEmpty() || !offscreens.isEmpty(); }

    void event(String name, JSONArray args) {
        if (!anyRunning()) return;
        for (Ext.Extension e : ext.list) {
            if (!e.enabled) continue;
            for (End end : extEnds(e.id, null)) js(end.w, hubCall(e.id, "fire", JSONObject.quote(name) + "," + args.toString()));
        }
    }

    void onTabCreated(Store.Tab t) {
        event("tabs.onCreated", new JSONArray().put(tabJson(t)));
    }

    void onTabUpdated(Store.Tab t, String status, String url, String title) {
        if (status != null && status.equals("loading")) synchronized (allowAll) { allowAll.remove(t.id); }
        if (!anyRunning()) return;
        try {
            JSONObject ch = new JSONObject();
            if (status != null) ch.put("status", status);
            if (url != null) ch.put("url", url);
            if (title != null) ch.put("title", title);
            JSONObject tj = tabJson(t);
            if (status != null) tj.put("status", status);
            event("tabs.onUpdated", new JSONArray().put(tabInt(t.id)).put(ch).put(tj));
            if (status != null) {
                JSONObject nav = new JSONObject().put("tabId", tabInt(t.id)).put("url", t.url).put("frameId", 0).put("parentFrameId", -1)
                        .put("timeStamp", System.currentTimeMillis()).put("processId", -1).put("documentLifecycle", "active").put("frameType", "outermost_frame");
                if (status.equals("loading")) {
                    event("webNavigation.onBeforeNavigate", new JSONArray().put(nav));
                    event("webNavigation.onCommitted", new JSONArray().put(new JSONObject(nav.toString()).put("transitionType", "link").put("transitionQualifiers", new JSONArray())));
                } else {
                    event("webNavigation.onDOMContentLoaded", new JSONArray().put(nav));
                    event("webNavigation.onCompleted", new JSONArray().put(nav));
                }
            }
        } catch (Exception ignored) {}
    }

    void onTabActivated(Store.Tab t) {
        try { event("tabs.onActivated", new JSONArray().put(new JSONObject().put("tabId", tabInt(t.id)).put("windowId", 1))); } catch (Exception ignored) {}
    }

    void onTabRemoved(Store.Tab t, WebView w) {
        if (w != null) dropPorts(w);
        synchronized (allowAll) { allowAll.remove(t.id); }
        try { event("tabs.onRemoved", new JSONArray().put(tabInt(t.id)).put(new JSONObject().put("windowId", 1).put("isWindowClosing", false))); } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ network rules (declarativeNetRequest)

    static String resourceType(WebResourceRequest r) {
        if (r.isForMainFrame()) return "main_frame";
        Map<String, String> h = r.getRequestHeaders();
        String acc = "";
        if (h != null) for (Map.Entry<String, String> e : h.entrySet()) if ("accept".equalsIgnoreCase(e.getKey())) acc = e.getValue().toLowerCase(Locale.ROOT);
        String p = r.getUrl().getPath() == null ? "" : r.getUrl().getPath().toLowerCase(Locale.ROOT);
        if (acc.startsWith("text/html")) return "sub_frame";
        if (acc.startsWith("text/css") || p.endsWith(".css")) return "stylesheet";
        if (acc.startsWith("image/") || p.matches(".*\\.(png|jpe?g|gif|webp|svg|ico|avif|bmp)$")) return "image";
        if (p.endsWith(".js") || p.endsWith(".mjs")) return "script";
        if (p.matches(".*\\.(woff2?|ttf|otf|eot)$")) return "font";
        if (acc.contains("video/") || acc.contains("audio/") || p.matches(".*\\.(mp4|webm|m3u8|mp3|m4a|ogg|ts)$")) return "media";
        if (acc.contains("json") || acc.contains("xml")) return "xmlhttprequest";
        return "other";
    }

    /** Runs every extension's network rules for a request. Returns null to let it through. */
    Dnr.Verdict checkRequest(WebResourceRequest req, String pageHost, String tabId) {
        if (ext.list.isEmpty()) return null;
        String url = req.getUrl().toString();
        String host = req.getUrl().getHost();
        if (host == null) return null;
        host = host.toLowerCase(Locale.ROOT);
        String type = resourceType(req);
        String method = req.getMethod() == null ? "get" : req.getMethod().toLowerCase(Locale.ROOT);
        String initiator = "main_frame".equals(type) ? null : pageHost;
        Dnr.Verdict redirect = null, upgrade = null;
        Set<String> allowed;
        synchronized (allowAll) { allowed = allowAll.get(tabId); }
        for (Ext.Extension e : ext.list) {
            if (!e.enabled || e.dnr.ruleCount == 0) continue;
            if (allowed != null && allowed.contains(e.id)) continue;
            Dnr.Rule r = e.dnr.match(url, host, initiator, type, method, e.disabledRules);
            if (r == null) continue;
            if (r.action.equals("allowAllRequests") && "main_frame".equals(type)) {
                synchronized (allowAll) {
                    Set<String> s = allowAll.get(tabId);
                    if (s == null) { s = new HashSet<>(); allowAll.put(tabId, s); }
                    s.add(e.id);
                }
                continue;
            }
            if (r.action.equals("block")) return new Dnr.Verdict("block", e.name);
            if (r.action.equals("redirect") && redirect == null) {
                String t = Dnr.redirectTarget(r, url, e.origin());
                if (t != null && !t.equals(url)) redirect = new Dnr.Verdict("redirect", t);
            }
            if (r.action.equals("upgradeScheme") && upgrade == null && url.startsWith("http:"))
                upgrade = new Dnr.Verdict("redirect", "https:" + url.substring(5));
        }
        return redirect != null ? redirect : upgrade;
    }

    /** Fetches a redirect target so it can be returned in place of the original request. */
    WebResourceResponse redirectResponse(String target) {
        Uri u = Uri.parse(target);
        if (u.getHost() != null && u.getHost().endsWith(Ext.HOST_SUFFIX)) return ext.serve(u, "tab", null);
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(target).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            String type = c.getContentType();
            String mime = type == null ? "application/octet-stream" : type.split(";")[0].trim();
            return Ext.response(mime, c.getInputStream());
        } catch (Exception e) {
            return Shield.empty();
        }
    }

    // ------------------------------------------------------------------ context menus and the toolbar button

    static final class MenuItem {
        final String ext, id, title;
        MenuItem(String ext, String id, String title) { this.ext = ext; this.id = id; this.title = title; }
    }

    List<MenuItem> menuItems(String context, String pageUrl, String targetUrl) {
        List<MenuItem> out = new ArrayList<>();
        for (Map.Entry<String, JSONArray> en : menus.entrySet()) {
            Ext.Extension e = ext.find(en.getKey());
            if (e == null || !e.enabled) continue;
            JSONArray arr = en.getValue();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject m = arr.optJSONObject(i);
                if (m == null || !m.optBoolean("visible", true) || !m.optBoolean("enabled", true)) continue;
                if ("separator".equals(m.optString("type"))) continue;
                JSONArray ctxs = m.optJSONArray("contexts");
                boolean ok = ctxs == null && context.equals("page");
                if (ctxs != null) for (int k = 0; k < ctxs.length(); k++) {
                    String c = ctxs.optString(k);
                    if (c.equals("all") || c.equals(context)) ok = true;
                }
                if (!ok || m.optString("title").isEmpty()) continue;
                JSONArray dp = m.optJSONArray("documentUrlPatterns");
                if (dp != null && pageUrl != null) {
                    List<String> pats = new ArrayList<>();
                    Ext.strings(dp, pats);
                    if (!Ext.anyMatch(pats, pageUrl)) continue;
                }
                JSONArray tp = m.optJSONArray("targetUrlPatterns");
                if (tp != null && targetUrl != null) {
                    List<String> pats = new ArrayList<>();
                    Ext.strings(tp, pats);
                    if (!Ext.anyMatch(pats, targetUrl)) continue;
                }
                out.add(new MenuItem(e.id, m.optString("id"), m.optString("title").replace("%s", "").replace("&&", "&")));
            }
        }
        return out;
    }

    void menuClicked(MenuItem m, String context, String linkUrl, String srcUrl) {
        Store.Tab t = a.currentTab();
        try {
            JSONObject info = new JSONObject().put("menuItemId", m.id).put("editable", false).put("pageUrl", t == null ? "" : chromeUrl(t));
            if (linkUrl != null) info.put("linkUrl", linkUrl);
            if (srcUrl != null) info.put("srcUrl", srcUrl).put("mediaType", "image");
            fireExt(m.ext, "contextMenus.onClicked", new JSONArray().put(info).put(t == null ? JSONObject.NULL : tabJson(t)));
        } catch (Exception ignored) {}
    }

    JSONObject action(String id) {
        JSONObject o = actions.get(id);
        if (o == null) { o = new JSONObject(); actions.put(id, o); }
        return o;
    }

    String popupFor(Ext.Extension e) {
        JSONObject s = actions.get(e.id);
        if (s != null && s.has("popup")) {
            String p = s.optString("popup", "");
            return p.isEmpty() ? null : p.replaceFirst("^" + java.util.regex.Pattern.quote(e.origin()), "");
        }
        return e.popup;
    }

    String badge(Ext.Extension e) {
        JSONObject s = actions.get(e.id);
        return s == null ? "" : s.optString("badge", "");
    }

    /** The user tapped an extension's toolbar entry. */
    void actionClicked(Ext.Extension e) {
        String p = popupFor(e);
        if (p != null) { a.panels.openExtPage(e, p, "popup"); return; }
        Store.Tab t = a.currentTab();
        fireExt(e.id, "action.onClicked", new JSONArray().put(t == null ? JSONObject.NULL : tabJson(t)));
    }

    void fireExt(String id, String name, JSONArray args) {
        for (End end : extEnds(id, null)) js(end.w, hubCall(id, "fire", JSONObject.quote(name) + "," + args.toString()));
    }

    // ------------------------------------------------------------------ routing helpers

    /** Every running extension context for an extension (background, offscreen, pop-ups, pages, tabs showing its pages). */
    List<End> extEnds(String id, WebView except) {
        List<End> l = new ArrayList<>();
        Ctx bg = backgrounds.get(id);
        if (bg != null && bg.w != except) l.add(new End(bg.w, false, null));
        Ctx off = offscreens.get(id);
        if (off != null && off.w != except) l.add(new End(off.w, false, null));
        for (Ctx p : pages) if (id.equals(p.extId) && p.w != except) l.add(new End(p.w, false, null));
        String h = id + Ext.HOST_SUFFIX;
        for (Map.Entry<String, WebView> en : a.webviews.entrySet()) {
            WebView w = en.getValue();
            if (w == except) continue;
            Store.Tab t = a.store.findTab(en.getKey());
            if (t != null && h.equals(Uri.parse(t.url).getHost())) l.add(new End(w, false, en.getKey()));
        }
        return l;
    }

    static String hubCall(String id, String fn, String args) {
        return "(function(){var H=window.__bastionExtHub;var E=H&&H.ext[" + JSONObject.quote(id) + "];if(!E||!E." + fn
                + ")return false;E." + fn + "(" + args + ");return true;})()";
    }

    static void js(WebView w, String code) {
        if (w == null) return;
        try { w.evaluateJavascript(code, null); } catch (Exception ignored) {}
    }

    static void js(WebView w, String code, ValueCallback<String> cb) {
        if (w == null) return;
        try { w.evaluateJavascript(code, cb); } catch (Exception ignored) {}
    }

    JSONObject sender(Ctx c, String id) {
        JSONObject s = new JSONObject();
        try {
            s.put("id", id);
            String url = null;
            if (c.tabId != null) {
                Store.Tab t = a.store.findTab(c.tabId);
                if (t != null) { s.put("tab", tabJson(t)); url = chromeUrl(t); }
                s.put("frameId", 0).put("documentLifecycle", "active");
            } else if (c.w != null) url = c.w.getUrl();
            if (url != null) {
                s.put("url", url);
                Uri u = Uri.parse(url);
                if (u.getScheme() != null && u.getHost() != null) s.put("origin", u.getScheme() + "://" + u.getHost());
            }
        } catch (Exception ignored) {}
        return s;
    }

    void respond(Ctx c, String cbId, String json, String err) {
        if (cbId == null || cbId.isEmpty() || c.w == null) return;
        js(c.w, "window.__bastionExtHub&&__bastionExtHub.__cb(" + JSONObject.quote(cbId) + "," + (json == null ? "null" : json) + ","
                + (err == null ? "null" : JSONObject.quote(err)) + ")");
    }

    private void dropPorts(WebView w) {
        for (Port p : new ArrayList<>(ports.values())) {
            if ((p.a != null && p.a.w == w) || (p.b != null && p.b.w == w)) disconnect(p, w);
        }
    }

    private void disconnect(Port p, WebView from) {
        ports.remove(p.id);
        if (p.a != null && p.a.w != from) js(p.a.w, hubCall(p.ext, "portEvent", JSONObject.quote(p.id) + ",'disconnect'"));
        if (p.b != null && p.b.w != from) js(p.b.w, hubCall(p.ext, "portEvent", JSONObject.quote(p.id) + ",'disconnect'"));
    }

    // ------------------------------------------------------------------ the bridge every context talks through

    final class Bridge {
        final Ctx c;
        Bridge(Ctx c) { this.c = c; }

        @JavascriptInterface
        public String storageGet(String tok, String id, String area) {
            if (level(c, tok, id) == 0) return "{}";
            return ext.storage.getString(id + ":" + area, "{}");
        }

        @JavascriptInterface
        public void storageSet(String tok, final String id, final String area, String json, final String changes) {
            if (level(c, tok, id) == 0 || json == null || json.length() > 20_000_000) return;
            ext.storage.edit().putString(id + ":" + area, json).apply();
            if (changes == null || changes.equals("{}")) return;
            a.ui.post(new Runnable() {
                public void run() {
                    String code = hubCall(id, "fire", "'storage.changed',[" + changes + "," + JSONObject.quote(area) + "]");
                    for (End end : extEnds(id, null)) js(end.w, code);
                    for (WebView w : a.webviews.values()) js(w, code);
                }
            });
        }

        @JavascriptInterface
        public void call(final String tok, final String id, final String method, final String args, final String cbId) {
            a.ui.post(new Runnable() {
                public void run() {
                    int lvl = level(c, tok, id);
                    if (lvl == 0) return;
                    if (lvl == 1 && !CONTENT_OK.contains(method)) { respond(c, cbId, null, method + " isn't available to content scripts"); return; }
                    try {
                        handle(c, id, method, args == null || args.equals("null") ? new JSONObject() : parseArgs(args), cbId);
                    } catch (Exception e) {
                        Log.w(TAG, method + " failed", e);
                        respond(c, cbId, null, e.getMessage() == null ? "Error in " + method : e.getMessage());
                    }
                }
            });
        }
    }

    static final Set<String> CONTENT_OK = new HashSet<>(java.util.Arrays.asList(
            "runtime.sendMessage", "message.reply", "message.noReply", "port.connect", "port.post", "port.disconnect", "exec.done"));

    private static Object parseArgs(String s) throws Exception {
        String t = s.trim();
        if (t.startsWith("[")) return new JSONArray(t);
        if (t.startsWith("{")) return new JSONObject(t);
        return new JSONArray("[" + t + "]").opt(0);
    }

    /** 2 = the extension's own page, 1 = its content script, 0 = not allowed. */
    private int level(Ctx c, String tok, String id) {
        if (tok == null || id == null) return 0;
        Ext.Extension e = ext.find(id);
        if (e == null || !e.enabled) return 0;
        if (tok.equals(ext.priv(id))) {
            if (c.extId != null) return id.equals(c.extId) ? 2 : 0;
            // a tab whose page is this extension's own page
            if (c.w != null) {
                String url = c.tabId == null ? null : (a.store.findTab(c.tabId) == null ? null : a.store.findTab(c.tabId).url);
                if (url != null && (id + Ext.HOST_SUFFIX).equals(Uri.parse(url).getHost())) return 2;
            }
            return 0;
        }
        if (tok.equals(ext.content(id))) return 1;
        return 0;
    }

    private End endFor(Ctx c) {
        return new End(c.w, c.tabId != null && c.extId == null && !isExtTab(c), c.tabId);
    }

    private boolean isExtTab(Ctx c) {
        Store.Tab t = c.tabId == null ? null : a.store.findTab(c.tabId);
        return t != null && Uri.parse(t.url).getHost() != null && Uri.parse(t.url).getHost().endsWith(Ext.HOST_SUFFIX);
    }

    // ------------------------------------------------------------------ API calls

    private void handle(final Ctx c, final String id, String method, Object argsObj, final String cbId) throws Exception {
        final Ext.Extension e = ext.find(id);
        JSONObject args = argsObj instanceof JSONObject ? (JSONObject) argsObj : new JSONObject();
        switch (method) {
            // ---- messaging
            case "runtime.sendMessage": {
                List<End> targets = extEnds(id, c.w);
                if (targets.isEmpty()) { respond(c, cbId, null, "Could not establish connection. Receiving end does not exist."); return; }
                String replyId = UUID.randomUUID().toString();
                Pending p = new Pending();
                p.caller = c;
                p.cbId = cbId;
                p.remaining = targets.size();
                pending.put(replyId, p);
                String call = hubCall(id, "dispatchMessage", json(args.opt("msg")) + "," + sender(c, id) + "," + JSONObject.quote(replyId));
                for (End t : targets) js(t.w, call, notDelivered(replyId));
                return;
            }
            case "tabs.sendMessage": {
                Store.Tab t = tabFor(args.opt("tabId"));
                WebView w = t == null ? null : a.webviews.get(t.id);
                if (w == null) { respond(c, cbId, null, "Could not establish connection. Receiving end does not exist."); return; }
                String replyId = UUID.randomUUID().toString();
                Pending p = new Pending();
                p.caller = c;
                p.cbId = cbId;
                p.remaining = 1;
                pending.put(replyId, p);
                js(w, hubCall(id, "dispatchMessage", json(args.opt("msg")) + "," + sender(c, id) + "," + JSONObject.quote(replyId)), notDelivered(replyId));
                return;
            }
            case "message.reply": {
                Pending p = pending.get(args.optString("replyId"));
                if (p != null && !p.done) {
                    p.done = true;
                    pending.remove(args.optString("replyId"));
                    respond(p.caller, p.cbId, json(args.opt("response")), null);
                }
                respond(c, cbId, "null", null);
                return;
            }
            case "message.noReply": {
                noReply(args.optString("replyId"), args.optBoolean("had"));
                respond(c, cbId, "null", null);
                return;
            }
            case "port.connect": {
                Port p = new Port(args.optString("portId"), id);
                p.a = endFor(c);
                End target = null;
                if (args.has("tabId") && !args.isNull("tabId")) {
                    Store.Tab t = tabFor(args.opt("tabId"));
                    WebView w = t == null ? null : a.webviews.get(t.id);
                    if (w != null) target = new End(w, true, t.id);
                } else {
                    List<End> ends = extEnds(id, c.w);
                    if (!ends.isEmpty()) target = ends.get(0);
                }
                if (target == null) {
                    js(c.w, hubCall(id, "portEvent", JSONObject.quote(p.id) + ",'disconnect'"));
                    respond(c, cbId, "null", null);
                    return;
                }
                p.b = target;
                ports.put(p.id, p);
                final Port fp = p;
                js(target.w, hubCall(id, "portEvent", JSONObject.quote(p.id) + ",'connect',null," + JSONObject.quote(args.optString("name")) + "," + sender(c, id)),
                        new ValueCallback<String>() {
                            public void onReceiveValue(String v) { if (!"true".equals(v)) disconnect(fp, fp.b.w); }
                        });
                respond(c, cbId, "null", null);
                return;
            }
            case "port.post": {
                Port p = ports.get(args.optString("portId"));
                if (p != null) {
                    End other = p.a != null && p.a.w == c.w ? p.b : p.a;
                    if (other != null) js(other.w, hubCall(id, "portEvent", JSONObject.quote(p.id) + ",'message'," + json(args.opt("msg"))));
                }
                respond(c, cbId, "null", null);
                return;
            }
            case "port.disconnect": {
                Port p = ports.get(args.optString("portId"));
                if (p != null) disconnect(p, c.w);
                respond(c, cbId, "null", null);
                return;
            }
            case "exec.done": {
                Object[] x = execs.remove(args.optString("execId"));
                if (x != null) {
                    if (args.has("error")) respond((Ctx) x[0], (String) x[1], null, args.optString("error"));
                    else respond((Ctx) x[0], (String) x[1], new JSONArray().put(new JSONObject().put("frameId", 0).put("result", args.opt("result"))).toString(), null);
                }
                respond(c, cbId, "null", null);
                return;
            }
            // ---- runtime
            case "runtime.openOptionsPage":
                if (e.options != null) a.panels.openExtPage(e, e.options, "page");
                respond(c, cbId, "null", e.options == null ? "This extension has no options page" : null);
                return;
            case "runtime.reload":
                respond(c, cbId, "null", null);
                restart(e);
                return;
            case "runtime.getContexts": {
                JSONArray out = new JSONArray();
                Ctx bg = backgrounds.get(id);
                if (bg != null) out.put(new JSONObject().put("contextType", "BACKGROUND").put("documentUrl", bg.w.getUrl()).put("tabId", -1).put("frameId", -1).put("incognito", false));
                Ctx off = offscreens.get(id);
                if (off != null) out.put(new JSONObject().put("contextType", "OFFSCREEN_DOCUMENT").put("documentUrl", off.w.getUrl()).put("tabId", -1).put("frameId", -1).put("incognito", false));
                for (Ctx p : pages) if (id.equals(p.extId))
                    out.put(new JSONObject().put("contextType", p.kind.equals("popup") ? "POPUP" : p.kind.equals("side") ? "SIDE_PANEL" : "TAB").put("documentUrl", p.w.getUrl()).put("tabId", -1).put("frameId", 0).put("incognito", false));
                JSONArray types = args.optJSONArray("contextTypes");
                if (types != null) {
                    Set<String> want = Dnr.set(types);
                    JSONArray f = new JSONArray();
                    for (int i = 0; i < out.length(); i++) if (want.contains(out.getJSONObject(i).optString("contextType"))) f.put(out.get(i));
                    out = f;
                }
                respond(c, cbId, out.toString(), null);
                return;
            }
            // ---- tabs & windows
            case "tabs.query": {
                JSONArray out = new JSONArray();
                Store.Tab cur = a.currentTab();
                List<String> urlPats = new ArrayList<>();
                Object u = args.opt("url");
                if (u instanceof String) urlPats.add((String) u);
                else if (u instanceof JSONArray) Ext.strings((JSONArray) u, urlPats);
                for (Store.Tab t : visibleTabs()) {
                    if (args.has("active") && args.optBoolean("active") != (t == cur)) continue;
                    if (args.has("highlighted") && args.optBoolean("highlighted") != (t == cur)) continue;
                    if (args.has("pinned") && args.optBoolean("pinned") != t.pinned) continue;
                    if (args.has("windowId") && args.optInt("windowId", 1) != 1 && args.optInt("windowId") != -2) continue;
                    if (!urlPats.isEmpty() && !Ext.anyMatch(urlPats, t.url)) continue;
                    if (args.has("title") && !Ext.glob(args.optString("title"), Ui.prettyName(t.title, t.url))) continue;
                    if (args.has("status") && !"complete".equals(args.optString("status"))) continue;
                    out.put(tabJson(t));
                }
                respond(c, cbId, out.toString(), null);
                return;
            }
            case "tabs.get": {
                Store.Tab t = tabFor(args.opt("tabId"));
                if (t == null) respond(c, cbId, null, "No tab with id: " + args.opt("tabId"));
                else respond(c, cbId, tabJson(t).toString(), null);
                return;
            }
            case "tabs.getCurrent": {
                Store.Tab t = c.tabId == null ? null : a.store.findTab(c.tabId);
                respond(c, cbId, t == null ? "null" : tabJson(t).toString(), null);
                return;
            }
            case "tabs.create": {
                String url = args.optString("url", "");
                boolean bg = args.has("active") && !args.optBoolean("active");
                Store.Tab t = a.openTab(url.isEmpty() ? Store.HOME : url, bg);
                if (c.kind.equals("popup") && !bg) a.panels.closeExtPage(c.w);
                respond(c, cbId, tabJson(t).toString(), null);
                return;
            }
            case "windows.create": {
                String url = args.optString("url", "");
                Store.Tab t = a.openTab(url.isEmpty() || "null".equals(url) ? Store.HOME : url, false);
                if (c.kind.equals("popup")) a.panels.closeExtPage(c.w);
                respond(c, cbId, new JSONObject().put("id", 1).put("focused", true).put("type", "normal").put("tabs", new JSONArray().put(tabJson(t))).toString(), null);
                return;
            }
            case "tabs.update": {
                Store.Tab t = tabFor(args.opt("tabId"));
                if (t == null) { respond(c, cbId, null, "No tab with id: " + args.opt("tabId")); return; }
                JSONObject p = args.optJSONObject("props");
                if (p == null) p = new JSONObject();
                if (p.has("pinned")) { t.pin(p.optBoolean("pinned")); a.refreshChrome(); }
                if (p.has("url")) a.load(t, p.optString("url"));
                if (p.optBoolean("active")) a.selectTab(t);
                respond(c, cbId, tabJson(t).toString(), null);
                return;
            }
            case "tabs.remove": {
                JSONArray ids = args.optJSONArray("ids");
                if (ids != null) for (int i = 0; i < ids.length(); i++) {
                    Store.Tab t = tabFor(ids.opt(i));
                    if (t != null) a.closeTab(t);
                }
                respond(c, cbId, "null", null);
                return;
            }
            case "tabs.reload": {
                Store.Tab t = tabFor(args.opt("tabId"));
                WebView w = t == null ? null : a.webviews.get(t.id);
                if (w != null) w.reload();
                respond(c, cbId, "null", null);
                return;
            }
            case "tabs.duplicate": {
                Store.Tab t = tabFor(args.opt("tabId"));
                if (t == null) { respond(c, cbId, null, "No tab"); return; }
                respond(c, cbId, tabJson(a.openTab(t.url, false)).toString(), null);
                return;
            }
            // ---- scripting
            case "scripting.executeScript": {
                JSONObject target = args.optJSONObject("target");
                Store.Tab t = tabFor(target == null ? null : target.opt("tabId"));
                WebView w = t == null ? null : a.webviews.get(t.id);
                if (w == null || Store.HOME.equals(t.url)) { respond(c, cbId, null, "Cannot access contents of the page."); return; }
                boolean main = "MAIN".equals(args.optString("world"));
                String chromeExpr = main ? "undefined" : "((window.__bastionExtHub&&window.__bastionExtHub.ext[" + JSONObject.quote(id) + "]&&window.__bastionExtHub.ext[" + JSONObject.quote(id) + "].api)||" + ext.contentApi(e, tabInt(t.id)) + ")";
                String body;
                if (args.has("func")) {
                    body = "return (" + args.getString("func") + ").apply(null," + (args.optJSONArray("args") == null ? "[]" : args.getJSONArray("args").toString()) + ");";
                } else if (args.has("code") && !args.isNull("code")) {
                    body = "return (0,eval)(" + JSONObject.quote(args.getString("code")) + ");";
                } else {
                    StringBuilder sb = new StringBuilder();
                    JSONArray files = args.optJSONArray("files");
                    if (files != null) for (int i = 0; i < files.length(); i++) {
                        String src = ext.file(e, files.getString(i));
                        if (main) sb.append("(0,eval)(").append(JSONObject.quote(src)).append(");\n");
                        else sb.append(src).append("\n;\n");
                    }
                    body = sb.toString() + "\nreturn undefined;";
                }
                final String execId = UUID.randomUUID().toString();
                String bridge = "window[" + JSONObject.quote(ext.bridgeName) + "]";
                String tokq = JSONObject.quote(ext.content(id));
                String code = "(function(){var chrome=" + chromeExpr + ";var r;try{r=(function(chrome,browser){" + body + "\n}).call(window,chrome,undefined);}catch(e){return JSON.stringify({e:String(e&&e.message||e)});}"
                        + "if(r&&typeof r.then==='function'){r.then(function(v){" + bridge + ".call(" + tokq + "," + JSONObject.quote(id) + ",'exec.done',JSON.stringify({execId:" + JSONObject.quote(execId) + ",result:v===undefined?null:v}),'');},"
                        + "function(err){" + bridge + ".call(" + tokq + "," + JSONObject.quote(id) + ",'exec.done',JSON.stringify({execId:" + JSONObject.quote(execId) + ",error:String(err&&err.message||err)}),'');});return JSON.stringify({p:1});}"
                        + "try{return JSON.stringify({v:r===undefined?null:r});}catch(e){return JSON.stringify({v:null});}})()";
                execs.put(execId, new Object[]{c, cbId});
                js(w, code, new ValueCallback<String>() {
                    public void onReceiveValue(String v) {
                        try {
                            Object raw = new JSONArray("[" + v + "]").opt(0);
                            JSONObject r = raw instanceof String ? new JSONObject((String) raw) : new JSONObject();
                            if (r.has("p")) return;
                            Object[] x = execs.remove(execId);
                            if (x == null) return;
                            if (r.has("e")) respond(c, cbId, null, r.optString("e"));
                            else respond(c, cbId, new JSONArray().put(new JSONObject().put("frameId", 0).put("result", r.opt("v"))).toString(), null);
                        } catch (Exception ex) {
                            execs.remove(execId);
                            respond(c, cbId, "[]", null);
                        }
                    }
                });
                return;
            }
            case "scripting.insertCSS":
            case "scripting.removeCSS": {
                JSONObject target = args.optJSONObject("target");
                Store.Tab t = tabFor(target == null ? null : target.opt("tabId"));
                WebView w = t == null ? null : a.webviews.get(t.id);
                if (w == null) { respond(c, cbId, null, "Cannot access contents of the page."); return; }
                StringBuilder css = new StringBuilder(args.optString("css", ""));
                if ("null".equals(css.toString())) css.setLength(0);
                JSONArray files = args.optJSONArray("files");
                if (files != null) for (int i = 0; i < files.length(); i++) css.append(ext.file(e, files.getString(i))).append('\n');
                String key = Integer.toHexString(css.toString().hashCode());
                if (method.equals("scripting.insertCSS"))
                    js(w, "(function(){var st=document.createElement('style');st.setAttribute('data-bastion-css'," + JSONObject.quote(key) + ");st.textContent=" + JSONObject.quote(css.toString()) + ";(document.head||document.documentElement).appendChild(st);})()");
                else
                    js(w, "document.querySelectorAll('style[data-bastion-css=\"" + key + "\"]').forEach(function(s){s.remove();})");
                respond(c, cbId, "null", null);
                return;
            }
            case "scripting.registerContentScripts":
            case "scripting.updateContentScripts": {
                JSONArray add = args.optJSONArray("scripts");
                JSONArray cur = e.dynamicJson;
                if (add != null) for (int i = 0; i < add.length(); i++) {
                    JSONObject s = add.getJSONObject(i);
                    String sid = s.optString("id");
                    boolean merged = false;
                    for (int k = 0; k < cur.length(); k++) {
                        JSONObject o = cur.getJSONObject(k);
                        if (o.optString("id").equals(sid)) {
                            if (method.endsWith("update")) { Iterator<String> it = s.keys(); while (it.hasNext()) { String key = it.next(); o.put(key, s.get(key)); } }
                            else cur.put(k, s);
                            merged = true;
                        }
                    }
                    if (!merged) cur.put(s);
                }
                ext.saveDynamic(e);
                respond(c, cbId, "null", null);
                return;
            }
            case "scripting.unregisterContentScripts": {
                JSONArray ids = args.optJSONArray("ids");
                Set<String> rm = ids == null ? null : Dnr.set(ids);
                JSONArray keep = new JSONArray();
                for (int k = 0; k < e.dynamicJson.length(); k++) {
                    JSONObject o = e.dynamicJson.getJSONObject(k);
                    if (rm != null && !rm.contains(o.optString("id"))) keep.put(o);
                }
                e.dynamicJson = keep;
                ext.saveDynamic(e);
                respond(c, cbId, "null", null);
                return;
            }
            case "scripting.getRegisteredContentScripts": {
                JSONArray ids = args.optJSONArray("ids");
                Set<String> want = ids == null ? null : Dnr.set(ids);
                JSONArray out = new JSONArray();
                for (int k = 0; k < e.dynamicJson.length(); k++) {
                    JSONObject o = e.dynamicJson.getJSONObject(k);
                    if (want == null || want.contains(o.optString("id"))) out.put(o);
                }
                respond(c, cbId, out.toString(), null);
                return;
            }
            // ---- toolbar button
            case "action.set": {
                JSONObject s = action(id);
                s.put(args.optString("key"), args.opt("value") == null ? JSONObject.NULL : args.opt("value"));
                a.refreshChrome();
                respond(c, cbId, "null", null);
                return;
            }
            case "action.get": {
                Object v = action(id).opt(args.optString("key"));
                if (v == null && "popup".equals(args.optString("key"))) v = e.popup == null ? "" : e.origin() + e.popup;
                if (v == null && "title".equals(args.optString("key"))) v = e.name;
                respond(c, cbId, json(v == null ? "" : v), null);
                return;
            }
            case "action.openPopup":
                actionClicked(e);
                respond(c, cbId, "null", null);
                return;
            // ---- context menus
            case "menus.create": {
                JSONArray l = menus.get(id);
                if (l == null) { l = new JSONArray(); menus.put(id, l); }
                l.put(args);
                respond(c, cbId, "null", null);
                return;
            }
            case "menus.update": {
                JSONArray l = menus.get(id);
                if (l != null) for (int i = 0; i < l.length(); i++) {
                    JSONObject m = l.getJSONObject(i);
                    if (m.optString("id").equals(args.optString("id"))) {
                        JSONObject p = args.optJSONObject("props");
                        if (p != null) { Iterator<String> it = p.keys(); while (it.hasNext()) { String k = it.next(); m.put(k, p.get(k)); } }
                    }
                }
                respond(c, cbId, "null", null);
                return;
            }
            case "menus.remove": {
                JSONArray l = menus.get(id), keep = new JSONArray();
                if (l != null) for (int i = 0; i < l.length(); i++) if (!l.getJSONObject(i).optString("id").equals(args.optString("id"))) keep.put(l.get(i));
                menus.put(id, keep);
                respond(c, cbId, "null", null);
                return;
            }
            case "menus.removeAll":
                menus.remove(id);
                respond(c, cbId, "null", null);
                return;
            // ---- misc
            case "notifications.create": {
                String title = args.optString("title", ""), message = args.optString("message", "");
                a.toast((title.isEmpty() ? e.name : title) + (message.isEmpty() ? "" : ": " + message));
                respond(c, cbId, "null", null);
                return;
            }
            case "cookies.get":
            case "cookies.getAll": {
                String url = args.optString("url", "");
                if (url.isEmpty() && args.has("domain")) url = "https://" + args.optString("domain").replaceFirst("^\\.", "") + "/";
                JSONArray out = new JSONArray();
                if (!url.isEmpty()) {
                    String raw = CookieManager.getInstance().getCookie(url);
                    String host = Uri.parse(url).getHost();
                    if (raw != null) for (String part : raw.split(";\\s*")) {
                        int eq = part.indexOf('=');
                        if (eq <= 0) continue;
                        String name = part.substring(0, eq), value = part.substring(eq + 1);
                        if (args.has("name") && !args.optString("name").equals(name)) continue;
                        out.put(new JSONObject().put("name", name).put("value", value).put("domain", host).put("hostOnly", true).put("path", "/")
                                .put("secure", url.startsWith("https")).put("httpOnly", false).put("sameSite", "unspecified").put("session", true).put("storeId", "0"));
                    }
                }
                if (method.equals("cookies.get")) respond(c, cbId, out.length() == 0 ? "null" : out.getJSONObject(0).toString(), null);
                else respond(c, cbId, out.toString(), null);
                return;
            }
            case "cookies.set": {
                String url = args.optString("url");
                StringBuilder ck = new StringBuilder(args.optString("name")).append('=').append(args.optString("value"));
                ck.append("; path=").append(args.optString("path", "/"));
                if (args.has("domain")) ck.append("; domain=").append(args.optString("domain"));
                if (args.has("expirationDate")) ck.append("; max-age=").append(Math.max(0, (long) args.optDouble("expirationDate") - System.currentTimeMillis() / 1000));
                if (args.optBoolean("secure")) ck.append("; secure");
                if (args.optBoolean("httpOnly")) ck.append("; httponly");
                CookieManager.getInstance().setCookie(url, ck.toString());
                respond(c, cbId, new JSONObject().put("name", args.optString("name")).put("value", args.optString("value")).put("domain", Uri.parse(url).getHost()).put("path", args.optString("path", "/")).toString(), null);
                return;
            }
            case "cookies.remove": {
                String url = args.optString("url");
                CookieManager.getInstance().setCookie(url, args.optString("name") + "=; max-age=0; path=/");
                respond(c, cbId, new JSONObject().put("url", url).put("name", args.optString("name")).toString(), null);
                return;
            }
            case "downloads.download": {
                String fn = args.optString("filename", "");
                a.download(args.optString("url"), null, fn.isEmpty() ? null : "attachment; filename=\"" + fn.replaceAll(".*/", "") + "\"", null);
                respond(c, cbId, String.valueOf(nextDownload++), null);
                return;
            }
            case "search.query":
                a.openTab(a.toUrl(args.optString("text")), false);
                respond(c, cbId, "null", null);
                return;
            case "tts.speak":
            case "tts.stop":
                respond(c, cbId, "null", null);
                return;
            case "webNavigation.getFrame":
            case "webNavigation.getAllFrames": {
                Store.Tab t = tabFor(args.opt("tabId"));
                if (t == null) { respond(c, cbId, "null", null); return; }
                JSONObject f = new JSONObject().put("frameId", 0).put("parentFrameId", -1).put("url", chromeUrl(t)).put("errorOccurred", false).put("documentLifecycle", "active");
                respond(c, cbId, method.endsWith("getFrame") ? f.toString() : new JSONArray().put(f).toString(), null);
                return;
            }
            // ---- offscreen documents and side panels
            case "offscreen.create": {
                if (offscreens.containsKey(id)) { respond(c, cbId, null, "Only a single offscreen document may be created."); return; }
                Ctx off = new Ctx("offscreen", null, id);
                WebView w = makeWebView(off);
                off.onLoad = new Runnable() { public void run() { respond(c, cbId, "null", null); } };
                offscreens.put(id, off);
                host.addView(w, new FrameLayout.LayoutParams(1, 1));
                w.loadUrl(args.optString("url"));
                return;
            }
            case "offscreen.close": {
                Ctx off = offscreens.remove(id);
                if (off != null) destroy(off);
                respond(c, cbId, "null", null);
                return;
            }
            case "offscreen.has":
                respond(c, cbId, String.valueOf(offscreens.containsKey(id)), null);
                return;
            case "sidePanel.setOptions":
                if (args.has("path")) sidePanels.put(id, args.optString("path"));
                respond(c, cbId, "null", null);
                return;
            case "sidePanel.open": {
                String p = sidePanels.containsKey(id) ? sidePanels.get(id) : e.sidePanel;
                if (p != null) a.panels.openExtPage(e, p, "side");
                respond(c, cbId, "null", p == null ? "No side panel" : null);
                return;
            }
            // ---- network
            case "net.fetch":
                fetch(c, args, cbId);
                return;
            // ---- declarativeNetRequest
            case "dnr.updateDynamicRules":
            case "dnr.updateSessionRules": {
                boolean dyn = method.equals("dnr.updateDynamicRules");
                synchronized (e.dnr) {
                    List<JSONObject> l = dyn ? e.dnr.dynamic : e.dnr.session;
                    Set<String> rm = Dnr.set(args.optJSONArray("removeRuleIds"));
                    for (Iterator<JSONObject> it = l.iterator(); it.hasNext(); ) if (rm.contains(String.valueOf(it.next().optInt("id")))) it.remove();
                    JSONArray add = args.optJSONArray("addRules");
                    if (add != null) for (int i = 0; i < add.length(); i++) l.add(add.getJSONObject(i));
                }
                if (dyn) ext.saveDnrDynamic(e);
                rebuildDnr(e, c, cbId);
                return;
            }
            case "dnr.getDynamicRules":
            case "dnr.getSessionRules": {
                JSONArray out = new JSONArray();
                Set<String> want = args.has("ruleIds") ? Dnr.set(args.optJSONArray("ruleIds")) : null;
                synchronized (e.dnr) {
                    for (JSONObject o : method.equals("dnr.getDynamicRules") ? e.dnr.dynamic : e.dnr.session)
                        if (want == null || want.contains(String.valueOf(o.optInt("id")))) out.put(o);
                }
                respond(c, cbId, out.toString(), null);
                return;
            }
            case "dnr.updateEnabledRulesets": {
                Set<String> s = new HashSet<>(e.enabledRulesets);
                s.removeAll(Dnr.set(args.optJSONArray("disableRulesetIds")));
                s.addAll(Dnr.set(args.optJSONArray("enableRulesetIds")));
                JSONArray arr = new JSONArray();
                for (String x : s) arr.put(x);
                ext.prefs.edit().putString("dnrsets:" + id, arr.toString()).apply();
                rebuildDnr(e, c, cbId);
                return;
            }
            case "dnr.getEnabledRulesets": {
                JSONArray arr = new JSONArray();
                for (String x : e.enabledRulesets) arr.put(x);
                respond(c, cbId, arr.toString(), null);
                return;
            }
            case "dnr.updateStaticRules": {
                String rs = args.optString("rulesetId");
                JSONArray off = args.optJSONArray("disableRuleIds"), on = args.optJSONArray("enableRuleIds");
                if (off != null) for (int i = 0; i < off.length(); i++) e.disabledRules.add(rs + ":" + off.optInt(i));
                if (on != null) for (int i = 0; i < on.length(); i++) e.disabledRules.remove(rs + ":" + on.optInt(i));
                JSONArray arr = new JSONArray();
                for (String x : e.disabledRules) arr.put(x);
                ext.prefs.edit().putString("dnroff:" + id, arr.toString()).apply();
                respond(c, cbId, "null", null);
                return;
            }
            default:
                respond(c, cbId, null, method + " is not supported in Tern yet");
        }
    }

    private ValueCallback<String> notDelivered(final String replyId) {
        return new ValueCallback<String>() {
            public void onReceiveValue(String v) { if (!"true".equals(v)) noReply(replyId, false); }
        };
    }

    private void noReply(String replyId, boolean had) {
        Pending p = pending.get(replyId);
        if (p == null || p.done) return;
        p.remaining--;
        if (had) p.any = true;
        if (p.remaining <= 0) {
            p.done = true;
            pending.remove(replyId);
            respond(p.caller, p.cbId, "null", p.any ? null : "Could not establish connection. Receiving end does not exist.");
        }
    }

    private void rebuildDnr(final Ext.Extension e, final Ctx c, final String cbId) {
        pool.execute(new Runnable() {
            public void run() {
                ext.loadDnr(e);
                a.ui.post(new Runnable() { public void run() { respond(c, cbId, "null", null); } });
            }
        });
    }

    static String json(Object o) {
        if (o == null || JSONObject.NULL.equals(o)) return "null";
        if (o instanceof String) return JSONObject.quote((String) o);
        return o.toString();
    }

    /** Lets extension pages read other sites the way Chrome does, without CORS getting in the way. */
    private void fetch(final Ctx c, final JSONObject args, final String cbId) {
        pool.execute(new Runnable() {
            public void run() {
                String result = null, err = null;
                try {
                    String url = args.getString("url");
                    HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                    con.setInstanceFollowRedirects(true);
                    con.setConnectTimeout(20000);
                    con.setReadTimeout(60000);
                    String method = args.optString("method", "GET");
                    con.setRequestMethod(method);
                    con.setRequestProperty("User-Agent", MainActivity.userAgent(WebSettings.getDefaultUserAgent(a), false));
                    JSONObject h = args.optJSONObject("headers");
                    if (h != null) { Iterator<String> it = h.keys(); while (it.hasNext()) { String k = it.next(); con.setRequestProperty(k, h.optString(k)); } }
                    if ("include".equals(args.optString("credentials"))) {
                        String ck = CookieManager.getInstance().getCookie(url);
                        if (ck != null) con.setRequestProperty("Cookie", ck);
                    }
                    String body = args.optString("body", "");
                    if (!body.isEmpty() && !"null".equals(body)) {
                        con.setDoOutput(true);
                        OutputStream os = con.getOutputStream();
                        os.write(Base64.decode(body, Base64.DEFAULT));
                        os.close();
                    }
                    int status = con.getResponseCode();
                    InputStream in = status >= 400 ? con.getErrorStream() : con.getInputStream();
                    byte[] data = new byte[0];
                    if (in != null) {
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] buf = new byte[1 << 15];
                        int n;
                        while ((n = in.read(buf)) > 0 && bo.size() < 30_000_000) bo.write(buf, 0, n);
                        in.close();
                        data = bo.toByteArray();
                    }
                    JSONObject headers = new JSONObject();
                    for (Map.Entry<String, List<String>> en : con.getHeaderFields().entrySet()) {
                        if (en.getKey() == null || en.getValue() == null || en.getValue().isEmpty()) continue;
                        String k = en.getKey().toLowerCase(Locale.ROOT);
                        if (k.equals("set-cookie")) { for (String v : en.getValue()) CookieManager.getInstance().setCookie(url, v); continue; }
                        headers.put(k, en.getValue().get(0));
                    }
                    result = new JSONObject().put("status", status).put("statusText", con.getResponseMessage() == null ? "" : con.getResponseMessage())
                            .put("headers", headers).put("url", con.getURL().toString()).put("body", Base64.encodeToString(data, Base64.NO_WRAP)).toString();
                } catch (Exception ex) {
                    err = ex.getMessage() == null ? "Network error" : ex.getMessage();
                }
                final String r = result, er = err;
                a.ui.post(new Runnable() { public void run() { respond(c, cbId, r, er); } });
            }
        });
    }

    // ------------------------------------------------------------------ WebView clients for extension contexts

    final class ExtClient extends WebViewClient {
        final Ctx c;
        ExtClient(Ctx c) { this.c = c; }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            Uri u = req.getUrl();
            String h = u.getHost();
            if (h != null && h.endsWith(Ext.HOST_SUFFIX)) {
                String ref = req.getRequestHeaders() == null ? null : req.getRequestHeaders().get("Referer");
                return ext.serve(u, c.kind.equals("side") ? "popup" : c.kind, ref);
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            String url = req.getUrl().toString();
            String h = req.getUrl().getHost();
            if (h != null && h.equals(c.extId + Ext.HOST_SUFFIX)) return false;
            if (c.kind.equals("background") || c.kind.equals("offscreen")) return true;
            if (url.startsWith("http://") || url.startsWith("https://")) {
                if (c.kind.equals("popup")) a.panels.closeExtPage(c.w);
                a.openTab(url, false);
            }
            return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (c.onLoad != null) { Runnable r = c.onLoad; c.onLoad = null; r.run(); }
            if (!c.kind.equals("background")) return;
            final Ext.Extension e = ext.find(c.extId);
            if (e == null) return;
            a.ui.postDelayed(new Runnable() {
                public void run() {
                    try {
                        String key = "installed:" + e.id;
                        String prev = ext.prefs.getString(key, null);
                        if (prev == null || !prev.equals(e.version)) {
                            JSONObject d = new JSONObject().put("reason", prev == null ? "install" : "update");
                            if (prev != null) d.put("previousVersion", prev);
                            fireExt(e.id, "runtime.onInstalled", new JSONArray().put(d));
                            ext.prefs.edit().putString(key, e.version).apply();
                        } else fireExt(e.id, "runtime.onStartup", new JSONArray());
                    } catch (Exception ignored) {}
                }
            }, 250);
        }
    }

    final class ExtChrome extends WebChromeClient {
        final Ctx c;
        ExtChrome(Ctx c) { this.c = c; }

        @Override
        public boolean onConsoleMessage(ConsoleMessage m) {
            Log.d(TAG, "[" + c.extId + "/" + c.kind + "] " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
            return true;
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message msg) {
            // capture the URL a pop-up or background page tries to open and show it as a normal tab
            final WebView tmp = new WebView(a);
            tmp.setWebViewClient(new WebViewClient() {
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    String u = r.getUrl().toString();
                    tmp.destroy();
                    if (c.kind.equals("popup")) a.panels.closeExtPage(c.w);
                    a.openTab(u, false);
                    return true;
                }
            });
            ((WebView.WebViewTransport) msg.obj).setWebView(tmp);
            msg.sendToTarget();
            return true;
        }

        @Override
        public void onCloseWindow(WebView w) {
            if (!c.kind.equals("background") && !c.kind.equals("offscreen")) a.panels.closeExtPage(c.w);
        }

        @Override
        public void onReceivedIcon(WebView view, Bitmap icon) {}
    }
}
