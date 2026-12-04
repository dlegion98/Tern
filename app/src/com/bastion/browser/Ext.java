package com.bastion.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Chrome extension manager: installs CRX/ZIP packages (including straight from the Chrome Web Store),
 * serves each extension from its own origin (https://&lt;id&gt;.bastion-ext.invalid/), injects content scripts,
 * and loads declarativeNetRequest rule sets. The live runtime (background pages, messaging, APIs) is ExtRuntime.
 */
final class Ext {
    static final String HOST_SUFFIX = ".bastion-ext.invalid";
    static final String BG_PAGE = "_generated_background_page.html";

    static final class Script {
        String id;
        final List<String> matches = new ArrayList<>(), exclude = new ArrayList<>(), js = new ArrayList<>(), css = new ArrayList<>();
        String runAt = "document_idle";
        boolean allFrames, main;
    }

    static final class Extension {
        String id, name, version, description;
        int mv = 2;
        boolean enabled = true;
        File dir;
        JSONObject manifest;
        String messagesJson = "{}";
        final List<Script> scripts = new ArrayList<>();
        final List<Script> dynamicScripts = new ArrayList<>();
        JSONArray dynamicJson = new JSONArray();
        final Set<String> hosts = new LinkedHashSet<>();
        String background;          // generated page or background.page
        String popup, options, sidePanel, iconPath;
        boolean webRequestBlocking;
        final Dnr dnr = new Dnr();
        final Set<String> enabledRulesets = new HashSet<>();
        final Set<String> disabledRules = new HashSet<>();
        final Map<String, String> cache = new HashMap<>();

        String origin() { return "https://" + id + HOST_SUFFIX + "/"; }

        Bitmap icon() {
            if (iconPath == null) return null;
            try { return BitmapFactory.decodeFile(new File(dir, iconPath.replaceFirst("^/", "")).getPath()); } catch (Exception e) { return null; }
        }

        boolean changesPages() { return !scripts.isEmpty() || !dynamicScripts.isEmpty(); }

        boolean doesSomething() {
            return changesPages() || background != null || popup != null || options != null || dnr.ruleCount > 0 || manifest.has("declarative_net_request");
        }

        String accessSummary() {
            for (String h : hosts) if (h.equals("<all_urls>") || h.startsWith("*://*/") || h.startsWith("http://*/") || h.startsWith("https://*/"))
                return "Read and change all your data on all websites";
            if (hosts.isEmpty()) return "No access to the sites you visit";
            StringBuilder b = new StringBuilder("Read and change your data on ");
            int n = 0;
            for (String h : hosts) {
                if (n++ == 3) { b.append(" and more"); break; }
                if (n > 1) b.append(", ");
                b.append(h.replaceAll("^[a-z*]+://", "").replaceAll("/.*$", ""));
            }
            return b.toString();
        }
    }

    final List<Extension> list = new ArrayList<>();
    private final Context ctx;
    final SharedPreferences prefs, storage;
    final String bridgeName;
    private final Map<String, String> privTok = new HashMap<>(), contentTok = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private String api;

    Ext(Context c) {
        ctx = c.getApplicationContext();
        prefs = ctx.getSharedPreferences("ext", Context.MODE_PRIVATE);
        storage = ctx.getSharedPreferences("extstore", Context.MODE_PRIVATE);
        bridgeName = "_bx" + Long.toHexString(random.nextLong() & 0xffffffffffL);
        File[] dirs = root().listFiles();
        if (dirs != null) for (File d : dirs) {
            if (!d.isDirectory() || d.getName().endsWith(".tmp")) continue;
            try {
                Extension e = parse(d, d.getName());
                e.enabled = prefs.getBoolean("on:" + e.id, true);
                list.add(e);
            } catch (Exception ignored) {}
        }
    }

    private String randomToken() { return Long.toHexString(random.nextLong()) + Long.toHexString(random.nextLong()); }

    synchronized String priv(String id) {
        String t = privTok.get(id);
        if (t == null) { t = randomToken(); privTok.put(id, t); }
        return t;
    }

    synchronized String content(String id) {
        String t = contentTok.get(id);
        if (t == null) { t = randomToken(); contentTok.put(id, t); }
        return t;
    }

    private File root() {
        File f = new File(ctx.getFilesDir(), "ext");
        if (!f.exists()) f.mkdirs();
        return f;
    }

    Extension find(String id) {
        for (Extension e : list) if (e.id.equals(id)) return e;
        return null;
    }

    /** The extension whose origin a URL belongs to, or null. */
    Extension forUrl(String url) {
        String h = url == null ? null : Uri.parse(url).getHost();
        if (h == null || !h.endsWith(HOST_SUFFIX)) return null;
        return find(h.substring(0, h.length() - HOST_SUFFIX.length()));
    }

    void setEnabled(Extension e, boolean on) {
        e.enabled = on;
        prefs.edit().putBoolean("on:" + e.id, on).apply();
    }

    void remove(Extension e) {
        list.remove(e);
        deleteRec(e.dir);
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : prefs.getAll().keySet()) if (k.endsWith(":" + e.id) || k.contains(":" + e.id + ":")) ed.remove(k);
        ed.remove("on:" + e.id).apply();
        SharedPreferences.Editor sd = storage.edit();
        for (String k : storage.getAll().keySet()) if (k.startsWith(e.id + ":")) sd.remove(k);
        sd.apply();
    }

    static String storeId(String url) {
        if (url == null) return null;
        Uri u = Uri.parse(url);
        String h = u.getHost();
        if (h == null || !(h.equals("chromewebstore.google.com") || h.equals("chrome.google.com"))) return null;
        for (String s : u.getPathSegments()) if (s.matches("[a-p]{32}")) return s;
        return null;
    }

    // ------------------------------------------------------------------ install

    /** Downloads and installs an extension from the Chrome Web Store. Blocking: call off the UI thread. */
    Extension installFromStore(String id) throws Exception {
        String u = "https://clients2.google.com/service/update2/crx?response=redirect&prodversion=131.0.0.0"
                + "&acceptformat=crx2,crx3&x=id%3D" + id + "%26uc";
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(90000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36");
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("the store returned an error (" + code + ")");
        return install(readAll(c.getInputStream()), id);
    }

    Extension installFromUri(Uri uri) throws Exception {
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("couldn't open that file");
        return install(readAll(in), null);
    }

    private Extension install(byte[] data, String idHint) throws Exception {
        int off = 0;
        if (data.length > 16 && data[0] == 'C' && data[1] == 'r' && data[2] == '2' && data[3] == '4') {
            int ver = le(data, 4);
            if (ver == 3) off = 12 + le(data, 8);
            else if (ver == 2) off = 16 + le(data, 8) + le(data, 12);
            else throw new Exception("unsupported CRX version");
        } else if (!(data.length > 4 && data[0] == 'P' && data[1] == 'K')) {
            throw new Exception("that isn't a Chrome extension package");
        }
        String id = idHint != null ? idHint : "local" + Integer.toHexString(java.util.Arrays.hashCode(data) & 0x7fffffff);
        File dir = new File(root(), id);
        File tmp = new File(root(), id + ".tmp");
        deleteRec(tmp);
        tmp.mkdirs();
        String canon = tmp.getCanonicalPath() + File.separator;
        ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data, off, data.length - off));
        ZipEntry e;
        byte[] buf = new byte[1 << 14];
        while ((e = z.getNextEntry()) != null) {
            File out = new File(tmp, e.getName());
            if (!out.getCanonicalPath().startsWith(canon)) throw new Exception("bad package");
            if (e.isDirectory()) { out.mkdirs(); continue; }
            out.getParentFile().mkdirs();
            FileOutputStream fo = new FileOutputStream(out);
            int n;
            while ((n = z.read(buf)) > 0) fo.write(buf, 0, n);
            fo.close();
        }
        z.close();
        if (!new File(tmp, "manifest.json").exists()) { deleteRec(tmp); throw new Exception("the package has no manifest"); }
        Extension old = find(id);
        if (old != null) list.remove(old);
        deleteRec(dir);
        if (!tmp.renameTo(dir)) throw new Exception("couldn't save the extension");
        prefs.edit().remove("installed:" + id).apply();
        Extension ext = parse(dir, id);
        ext.enabled = true;
        prefs.edit().putBoolean("on:" + id, true).apply();
        list.add(ext);
        return ext;
    }

    private Extension parse(File dir, String id) throws Exception {
        JSONObject m = new JSONObject(readText(new File(dir, "manifest.json")).replaceFirst("^\uFEFF", ""));
        Extension e = new Extension();
        e.id = id;
        e.dir = dir;
        e.manifest = m;
        e.mv = m.optInt("manifest_version", 2);
        String def = m.optString("default_locale", "en");
        String[] tries = {Locale.getDefault().toString(), Locale.getDefault().getLanguage(), def, "en"};
        for (String t : tries) {
            File f = new File(dir, "_locales/" + t + "/messages.json");
            if (f.exists()) {
                JSONObject raw = new JSONObject(readText(f).replaceFirst("^\uFEFF", ""));
                JSONObject lower = new JSONObject();
                Iterator<String> it = raw.keys();
                while (it.hasNext()) { String k = it.next(); lower.put(k.toLowerCase(Locale.ROOT), raw.get(k)); }
                e.messagesJson = lower.toString();
                break;
            }
        }
        e.name = localize(e, m.optString("name", id));
        e.description = localize(e, m.optString("description", ""));
        e.version = m.optString("version", "");
        JSONObject bg = m.optJSONObject("background");
        if (bg != null) {
            if (bg.has("page")) e.background = bg.optString("page");
            else if (bg.has("service_worker") || bg.has("scripts")) e.background = BG_PAGE;
        }
        JSONObject action = m.optJSONObject("action");
        if (action == null) action = m.optJSONObject("browser_action");
        if (action == null) action = m.optJSONObject("page_action");
        if (action != null) {
            String p = action.optString("default_popup", "");
            if (!p.isEmpty()) e.popup = p;
            Object di = action.opt("default_icon");
            if (di instanceof String) e.iconPath = (String) di;
        }
        JSONObject ou = m.optJSONObject("options_ui");
        if (ou != null && ou.has("page")) e.options = ou.optString("page");
        else if (m.has("options_page")) e.options = m.optString("options_page");
        JSONObject sp = m.optJSONObject("side_panel");
        if (sp != null && sp.has("default_path")) e.sidePanel = sp.optString("default_path");
        JSONArray perms = m.optJSONArray("permissions");
        if (perms != null) for (int i = 0; i < perms.length(); i++) {
            String p = perms.optString(i);
            if (p.equals("webRequestBlocking")) e.webRequestBlocking = true;
            if (p.contains("://") || p.equals("<all_urls>")) e.hosts.add(p);
        }
        JSONArray cs = m.optJSONArray("content_scripts");
        if (cs != null) for (int i = 0; i < cs.length(); i++) e.scripts.add(script(cs.getJSONObject(i)));
        for (Script s : e.scripts) e.hosts.addAll(s.matches);
        JSONArray hp = m.optJSONArray("host_permissions");
        if (hp != null) for (int i = 0; i < hp.length(); i++) e.hosts.add(hp.getString(i));
        JSONObject icons = m.optJSONObject("icons");
        if (icons != null) {
            int best = 0;
            Iterator<String> it = icons.keys();
            while (it.hasNext()) {
                String k = it.next();
                try {
                    int sz = Integer.parseInt(k);
                    if (sz > best) { best = sz; e.iconPath = icons.getString(k); }
                } catch (Exception ignored) {}
            }
        }
        try {
            e.dynamicJson = new JSONArray(prefs.getString("dyn:" + id, "[]"));
            for (int i = 0; i < e.dynamicJson.length(); i++) e.dynamicScripts.add(script(e.dynamicJson.getJSONObject(i)));
        } catch (Exception ignored) {}
        return e;
    }

    static Script script(JSONObject o) {
        Script s = new Script();
        s.id = o.optString("id", null);
        strings(o.optJSONArray("matches"), s.matches);
        strings(o.optJSONArray("exclude_matches"), s.exclude);
        strings(o.optJSONArray("excludeMatches"), s.exclude);
        strings(o.optJSONArray("js"), s.js);
        strings(o.optJSONArray("css"), s.css);
        s.runAt = o.optString("run_at", o.optString("runAt", "document_idle"));
        s.allFrames = o.optBoolean("all_frames", o.optBoolean("allFrames"));
        s.main = "MAIN".equals(o.optString("world"));
        return s;
    }

    void saveDynamic(Extension e) {
        e.dynamicScripts.clear();
        for (int i = 0; i < e.dynamicJson.length(); i++) {
            JSONObject o = e.dynamicJson.optJSONObject(i);
            if (o != null) e.dynamicScripts.add(script(o));
        }
        prefs.edit().putString("dyn:" + e.id, e.dynamicJson.toString()).apply();
    }

    private String localize(Extension e, String s) {
        if (s.startsWith("__MSG_") && s.endsWith("__")) {
            try {
                JSONObject o = new JSONObject(e.messagesJson).optJSONObject(s.substring(6, s.length() - 2).toLowerCase(Locale.ROOT));
                if (o != null) return o.optString("message", s);
            } catch (Exception ignored) {}
        }
        return s;
    }

    // ------------------------------------------------------------------ declarativeNetRequest

    /** (Re)builds an extension's network rules. Blocking: call off the UI thread. */
    void loadDnr(Extension e) {
        List<Dnr.Rule> rules = new ArrayList<>();
        JSONObject d = e.manifest.optJSONObject("declarative_net_request");
        JSONArray res = d == null ? null : d.optJSONArray("rule_resources");
        String stored = prefs.getString("dnrsets:" + e.id, null);
        e.enabledRulesets.clear();
        if (res != null) for (int i = 0; i < res.length(); i++) {
            JSONObject r = res.optJSONObject(i);
            if (r != null && stored == null && r.optBoolean("enabled")) e.enabledRulesets.add(r.optString("id"));
        }
        if (stored != null) try { e.enabledRulesets.addAll(Dnr.set(new JSONArray(stored))); } catch (Exception ignored) {}
        e.disabledRules.clear();
        try { e.disabledRules.addAll(Dnr.set(new JSONArray(prefs.getString("dnroff:" + e.id, "[]")))); } catch (Exception ignored) {}
        if (res != null) for (int i = 0; i < res.length(); i++) {
            JSONObject r = res.optJSONObject(i);
            if (r == null || !e.enabledRulesets.contains(r.optString("id"))) continue;
            try {
                JSONArray arr = new JSONArray(readText(new File(e.dir, r.optString("path").replaceFirst("^/", ""))));
                for (int k = 0; k < arr.length(); k++) {
                    Dnr.Rule rule = Dnr.parse(arr.optJSONObject(k), r.optString("id"));
                    if (rule != null) rules.add(rule);
                }
            } catch (Exception ignored) {}
        }
        synchronized (e.dnr) {
            if (e.dnr.dynamic.isEmpty()) {
                try {
                    JSONArray dyn = new JSONArray(prefs.getString("dnrdyn:" + e.id, "[]"));
                    for (int i = 0; i < dyn.length(); i++) e.dnr.dynamic.add(dyn.getJSONObject(i));
                } catch (Exception ignored) {}
            }
            for (JSONObject o : e.dnr.dynamic) { Dnr.Rule r = Dnr.parse(o, "_dynamic"); if (r != null) rules.add(r); }
            for (JSONObject o : e.dnr.session) { Dnr.Rule r = Dnr.parse(o, "_session"); if (r != null) rules.add(r); }
        }
        e.dnr.build(rules);
    }

    void saveDnrDynamic(Extension e) {
        JSONArray a = new JSONArray();
        synchronized (e.dnr) { for (JSONObject o : e.dnr.dynamic) a.put(o); }
        prefs.edit().putString("dnrdyn:" + e.id, a.toString()).apply();
    }

    // ------------------------------------------------------------------ content scripts

    String api() {
        if (api == null) {
            try { api = new String(readAll(ctx.getAssets().open("ext_api.js")), "UTF-8"); } catch (Exception ex) { api = "function(){return {};}"; }
        }
        return api;
    }

    /** Builds the JavaScript to run in a page at the given phase, or null if nothing applies. */
    String scriptsFor(String url, boolean documentStart, int tabId) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file:"))) return null;
        StringBuilder out = null;
        for (Extension e : list) {
            if (!e.enabled) continue;
            List<Script> all = new ArrayList<>(e.scripts);
            all.addAll(e.dynamicScripts);
            for (int i = 0; i < all.size(); i++) {
                Script s = all.get(i);
                boolean start = "document_start".equals(s.runAt);
                if (start != documentStart) continue;
                if (!anyMatch(s.matches, url) || anyMatch(s.exclude, url)) continue;
                if (out == null) out = new StringBuilder();
                out.append(build(e, (s.id != null ? s.id : String.valueOf(i)), s, tabId));
            }
        }
        return out == null ? null : out.toString();
    }

    String contentApi(Extension e, int tabId) {
        return "(" + api() + ")({id:" + JSONObject.quote(e.id) + ",kind:'content',token:" + JSONObject.quote(content(e.id))
                + ",messages:" + e.messagesJson + ",manifest:" + e.manifest.toString() + ",B:window[" + JSONObject.quote(bridgeName)
                + "],tabId:" + tabId + "})";
    }

    private String build(Extension e, String key, Script s, int tabId) {
        StringBuilder b = new StringBuilder();
        String k = JSONObject.quote(e.id + "#" + key);
        b.append("(function(){try{var D=window.__bastionExt||(window.__bastionExt={});if(D[").append(k).append("])return;D[")
                .append(k).append("]=1;");
        for (String css : s.css) b.append(cssJs(file(e, css)));
        if (!s.js.isEmpty()) {
            if (s.main) {
                for (String js : s.js) b.append("(0,eval)(").append(JSONObject.quote(file(e, js))).append(");");
            } else {
                b.append("var H=window.__bastionExtHub;var chrome=(H&&H.ext[").append(JSONObject.quote(e.id))
                        .append("]&&H.ext[").append(JSONObject.quote(e.id)).append("].api)||").append(contentApi(e, tabId)).append(";");
                b.append("(function(chrome,browser){\n");
                for (String js : s.js) b.append(file(e, js)).append("\n;\n");
                b.append("}).call(window,chrome,undefined);");
            }
        }
        b.append("}catch(err){console.warn('[Tern extension] '+").append(JSONObject.quote(e.name)).append("+': '+(err&&err.stack||err));}})();\n");
        return b.toString();
    }

    static String cssJs(String css) {
        return "(function(){var st=document.createElement('style');st.setAttribute('data-bastion-ext','');st.textContent="
                + JSONObject.quote(css) + ";(document.head||document.documentElement).appendChild(st);})();";
    }

    String file(Extension e, String path) {
        String c = e.cache.get(path);
        if (c == null) {
            try { c = readText(new File(e.dir, path.replaceFirst("^/", ""))); } catch (Exception ex) { c = ""; }
            e.cache.put(path, c);
        }
        return c;
    }

    // ------------------------------------------------------------------ serving extension files

    /**
     * Serves a file from an extension's origin. The privileged API script is only handed out to documents
     * that themselves belong to that extension (checked through the Referer), never to web pages.
     */
    WebResourceResponse serve(Uri u, String kind, String referer) {
        String host = u.getHost();
        if (host == null || !host.endsWith(HOST_SUFFIX)) return null;
        Extension e = find(host.substring(0, host.length() - HOST_SUFFIX.length()));
        if (e == null || !e.enabled) return notFound();
        String path = u.getPath() == null ? "/" : u.getPath();
        if (path.equals("/__bastion/api.js")) {
            String rh = referer == null ? null : Uri.parse(referer).getHost();
            if (!host.equals(rh)) return notFound();
            String js = "window.chrome=(" + api() + ")({id:" + JSONObject.quote(e.id) + ",kind:" + JSONObject.quote(kind)
                    + ",token:" + JSONObject.quote(priv(e.id)) + ",messages:" + e.messagesJson + ",manifest:" + e.manifest.toString()
                    + ",B:window[" + JSONObject.quote(bridgeName) + "]});";
            return response("text/javascript", js.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        if (path.equals("/" + BG_PAGE)) return response("text/html", backgroundPage(e).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try {
            File f = new File(e.dir, Uri.decode(path).replaceFirst("^/", ""));
            if (f.isDirectory()) f = new File(f, "index.html");
            if (!f.getCanonicalPath().startsWith(e.dir.getCanonicalPath()) || !f.exists()) return notFound();
            String name = f.getName().toLowerCase(Locale.ROOT);
            if (name.endsWith(".html") || name.endsWith(".htm")) {
                String html = readText(f);
                return response("text/html", withApi(html).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            return response(mime(name), new FileInputStream(f));
        } catch (Exception ex) {
            return notFound();
        }
    }

    static String withApi(String html) {
        String tag = "<script src=\"/__bastion/api.js\"></script>";
        java.util.regex.Matcher m = Pattern.compile("<head[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        if (m.find()) return html.substring(0, m.end()) + tag + html.substring(m.end());
        m = Pattern.compile("<html[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        if (m.find()) return html.substring(0, m.end()) + tag + html.substring(m.end());
        m = Pattern.compile("<!doctype[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        if (m.find()) return html.substring(0, m.end()) + tag + html.substring(m.end());
        return tag + html;
    }

    private String backgroundPage(Extension e) {
        JSONObject bg = e.manifest.optJSONObject("background");
        StringBuilder b = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\"><script src=\"/__bastion/api.js\"></script><script>")
                .append("(function(){var w=window;w.self=w;w.registration=w.registration||{scope:location.origin+'/',active:{state:'activated'},showNotification:function(t,o){return chrome.notifications.create({title:t,message:o&&o.body||''});},unregister:function(){return Promise.resolve(true);}};")
                .append("w.clients=w.clients||{matchAll:function(){return Promise.resolve([]);},claim:function(){return Promise.resolve();},openWindow:function(u){return chrome.tabs.create({url:u});},get:function(){return Promise.resolve(undefined);}};")
                .append("w.skipWaiting=function(){return Promise.resolve();};")
                .append("w.importScripts=function(){for(var i=0;i<arguments.length;i++){var u=new URL(arguments[i],location.href).href;var x=new XMLHttpRequest();x.open('GET',u,false);x.send();if(x.status!==200&&x.status!==0)throw new Error('importScripts failed: '+u);(0,eval)(x.responseText+'\\n//# sourceURL='+u);}};")
                .append("w.addEventListener('load',function(){['install','activate'].forEach(function(t){var ev=new Event(t);ev.waitUntil=function(){};try{w.dispatchEvent(ev);}catch(x){}});});})();</script>");
        if (bg != null && bg.has("service_worker")) {
            String sw = bg.optString("service_worker").replaceFirst("^/", "");
            boolean module = "module".equals(bg.optString("type"));
            b.append("<script").append(module ? " type=\"module\"" : "").append(" src=\"/").append(sw).append("\"></script>");
        } else if (bg != null) {
            JSONArray s = bg.optJSONArray("scripts");
            if (s != null) for (int i = 0; i < s.length(); i++)
                b.append("<script src=\"/").append(s.optString(i).replaceFirst("^/", "")).append("\"></script>");
        }
        b.append("</head><body></body></html>");
        return b.toString();
    }

    static String mime(String name) {
        if (name.endsWith(".js") || name.endsWith(".mjs")) return "text/javascript";
        if (name.endsWith(".css")) return "text/css";
        if (name.endsWith(".json")) return "application/json";
        if (name.endsWith(".svg")) return "image/svg+xml";
        if (name.endsWith(".wasm")) return "application/wasm";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(name));
        return m == null ? "application/octet-stream" : m;
    }

    static WebResourceResponse response(String mime, byte[] body) {
        return response(mime, new ByteArrayInputStream(body));
    }

    static WebResourceResponse response(String mime, InputStream body) {
        WebResourceResponse r = new WebResourceResponse(mime, "utf-8", body);
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "no-cache");
        r.setResponseHeaders(h);
        return r;
    }

    static WebResourceResponse notFound() {
        WebResourceResponse r = new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        r.setStatusCodeAndReasonPhrase(404, "Not Found");
        return r;
    }

    // ------------------------------------------------------------------ helpers

    static boolean anyMatch(List<String> patterns, String url) {
        for (String p : patterns) if (matches(p, url)) return true;
        return false;
    }

    static boolean matches(String pattern, String url) {
        if (pattern.equals("<all_urls>")) return url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file:");
        int i = pattern.indexOf("://");
        if (i < 0) return false;
        String scheme = pattern.substring(0, i);
        String rest = pattern.substring(i + 3);
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        String path = slash < 0 ? "/*" : rest.substring(slash);
        int colon = host.indexOf(':');
        if (colon >= 0) host = host.substring(0, colon);
        Uri u = Uri.parse(url);
        String us = u.getScheme(), uh = u.getHost();
        if (us == null) return false;
        if (scheme.equals("*")) { if (!us.equals("http") && !us.equals("https")) return false; }
        else if (!scheme.equalsIgnoreCase(us)) return false;
        if (uh == null) uh = "";
        if (!host.equals("*")) {
            if (host.startsWith("*.")) {
                String h = host.substring(2);
                if (!(uh.equalsIgnoreCase(h) || uh.toLowerCase(Locale.ROOT).endsWith("." + h.toLowerCase(Locale.ROOT)))) return false;
            } else if (!host.equalsIgnoreCase(uh)) return false;
        }
        String up = u.getEncodedPath() == null ? "/" : u.getEncodedPath();
        if (u.getEncodedQuery() != null) up += "?" + u.getEncodedQuery();
        return glob(path, up);
    }

    static boolean glob(String pattern, String s) {
        StringBuilder rx = new StringBuilder();
        for (String part : pattern.split("\\*", -1)) {
            if (rx.length() > 0) rx.append(".*");
            rx.append(Pattern.quote(part));
        }
        return Pattern.compile(rx.toString(), Pattern.DOTALL).matcher(s).matches();
    }

    static void strings(JSONArray a, List<String> into) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) { String s = a.optString(i, null); if (s != null) into.add(s); }
    }

    private static int le(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 15];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    static String readText(File f) throws Exception {
        return new String(readAll(new FileInputStream(f)), "UTF-8");
    }

    static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteRec(c);
        f.delete();
    }
}
