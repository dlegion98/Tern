package com.bastion.browser;

import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Every piece of Bastion's interface: bars, sidebar, home, sheets and full-screen pages. */
final class Panels {
    final MainActivity a;

    private TextView urlText, shieldCount, ttTitle, ttInfo, ttTime;
    private View shieldChip;
    private LinearLayout dockedSidebar, drawerHolder;
    private View drawerOverlay, zapBar, storeChip, readerOverlay;
    private TextView zapCount;
    private String sidebarSig = "", homeSig = "";
    private SeekBar ttSeek;
    private ImageButton ttPlay;
    private boolean ttSeeking;
    private final Runnable ttPoll = new Runnable() { public void run() { pollVideo(); } };
    private String readability, zapJs;

    // reader / listen
    private TextToSpeech tts;
    private boolean ttsReady, ttsPlaying;
    private final List<String> ttsChunks = new ArrayList<>();
    private int ttsIndex;
    private float ttsRate = 1f;
    private ImageButton readerPlay;
    private TextView readerRate;
    private int readerTheme = -1, readerSize = 19;
    private JSONObject readerDoc;
    private String readerUrl;
    private WebView readerWeb;

    Panels(MainActivity a) { this.a = a; }

    // ------------------------------------------------------------------ helpers

    static void click(View v, final Runnable r) {
        v.setClickable(true);
        v.setStateListAnimator(Ui.press());
        // Material (Chrome): the ripple, round on icon buttons and clipped to the shape on everything else
        if (Ui.style == Ui.MATERIAL && v.getForeground() == null) {
            boolean icon = v instanceof android.widget.ImageButton;
            android.content.res.ColorStateList rc = android.content.res.ColorStateList.valueOf(Ui.alpha(Ui.TEXT, 0.12f));
            v.setForeground(new android.graphics.drawable.RippleDrawable(rc, null, icon ? null : new android.graphics.drawable.ColorDrawable(0xFFFFFFFF)));
            if (!icon && v.getBackground() instanceof android.graphics.drawable.GradientDrawable) v.setClipToOutline(true);   // rounded rows keep a rounded ripple
        }
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
    }

    static void longClick(View v, final Runnable r) {
        v.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View x) { r.run(); return true; } });
    }

    AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(a, Ui.dialogTheme());
    }

    // ------------------------------------------------------------------ smart buttons (from Lens): only when a page needs them

    private LinearLayout smartBox;
    private org.json.JSONObject lastSmart;

    boolean peekOnHold() { return a.getSharedPreferences("ui", 0).getBoolean("peekHold", true); }

    boolean smartEnabled() { return a.getSharedPreferences("ui", 0).getBoolean("smartButtons", true); }

    org.json.JSONObject lastSmart() { return lastSmart; }

    void setSmart(org.json.JSONObject d) {
        lastSmart = d;
        if (smartBox == null) return;
        final LinearLayout box = smartBox;
        boolean dl = a.island.downloading();
        if ((d == null && !dl) || !smartEnabled()) {
            // melt away instead of vanishing
            if (box.getChildCount() > 0) box.animate().alpha(0f).scaleX(0.8f).setDuration(Ui.d(200)).withEndAction(new Runnable() { public void run() { box.removeAllViews(); box.setAlpha(1f); box.setScaleX(1f); fitPill(); } }).start();
            fitPill();
            return;
        }
        box.animate().cancel();
        box.setScaleX(1f);
        smartBox.removeAllViews();
        if (dl) smartBox.addView(smartChip(R.drawable.ic_download, "Downloads", new Runnable() { public void run() { libraryPage(0); } }));
        if (d == null) { box.setAlpha(1f); fitPill(); return; }
        Store.Tab ct = a.currentTab();
        boolean translated = ct != null && MainActivity.untranslated(ct.url) != null;
        String lang = d.optString("lang"), mine = Locale.getDefault().getLanguage();
        if (d.optBoolean("article") && smartBox.getChildCount() < smartMax()) smartBox.addView(smartChip(R.drawable.ic_reader, "Reader mode", new Runnable() { public void run() { openReader(); } }));
        if (!lang.isEmpty() && !lang.equals(mine) && !translated && smartBox.getChildCount() < smartMax()) smartBox.addView(smartChip(R.drawable.ic_translate, "Translate page", new Runnable() { public void run() { a.translate(); } }));
        else if (d.optBoolean("video") && smartBox.getChildCount() == 0) smartBox.addView(smartChip(R.drawable.ic_pip, "Picture-in-picture", new Runnable() { public void run() { a.enterPip(); } }));
        if (smartBox.getChildCount() > 0) {
            smartBox.setAlpha(0f);
            smartBox.animate().alpha(1f).setDuration(Ui.d(220)).start();
        }
        fitPill();
    }

    /** One smart button at a time on the folded screen, two when unfolded. */
    private int smartMax() { return a.wide ? 2 : 1; }

    private View smartChip(int icon, String desc, Runnable r) {
        // a plain tinted icon (no bubble), so the address bar stays calm
        ImageButton b = Ui.iconButton(a, icon, a.accent(), 0, 34, desc);
        b.setBackground(Ui.ripple(null));
        b.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        click(b, r);
        LinearLayout.LayoutParams lp = Ui.lp(Ui.dp(34), Ui.dp(34));
        lp.setMargins(Ui.dp(2), 0, Ui.dp(2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    /** Lens's "web inspector in your pocket": tap anything for its font, colours, contrast and size. */
    void inspect() {
        WebView w = a.currentWebView();
        if (w == null) return;
        w.evaluateJavascript(a.asset("lens.js") + "\n;__tern.inspect()", null);
    }

    /** Lens's "Copy as Markdown": the article, cleanly, ready for notes apps. */
    void copyMarkdown() {
        final WebView w = a.currentWebView();
        if (w == null) return;
        if (readability == null) {
            try { readability = new String(Ext.readAll(a.getAssets().open("Readability.js")), "UTF-8"); } catch (Exception e) { return; }
        }
        String js = a.asset("lens.js") + "\n;(function(){try{" + readability + "\n;var r=new Readability(document.cloneNode(true)).parse();"
                + "return r?__tern.markdown(r.content,r.title||document.title,location.href):__tern.markdown(document.body.innerHTML,document.title,location.href);}catch(e){return ''}})()";
        w.evaluateJavascript(js, new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                try {
                    String md = new JSONArray("[" + v + "]").getString(0);
                    if (md.isEmpty()) { a.toast("Couldn't turn this page into Markdown"); return; }
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Markdown", md));
                    a.toast("Copied as Markdown");
                } catch (Exception e) { a.toast("Couldn't turn this page into Markdown"); }
            }
        });
    }

    /** A favourite's own symbol if you picked one, otherwise the site's icon. */
    private View favIcon(Store.Fav f, int size) {
        if (f.icon == null || f.icon.isEmpty()) return favicon(f.url, f.title, size);
        TextView t = Ui.text(a, f.icon, size * 0.82f, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        return t;
    }

    private void pinIconPicker(final Store.Fav f) {
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        c.addView(Ui.text(a, "Icon for " + f.title, 19, Ui.TEXT, true));
        LinearLayout row = null;
        for (int i = 0; i < Lens.PIN_ICONS.length; i++) {
            if (i % 8 == 0) { row = Ui.row(a); c.addView(row, Ui.margins(Ui.lp(-1, Ui.dp(48)), 0, i == 0 ? 14 : 4, 0, 0)); }
            final String ic = Lens.PIN_ICONS[i];
            TextView t = Ui.text(a, ic, 22, Ui.TEXT, false);
            t.setGravity(Gravity.CENTER);
            t.setBackground(Ui.ripple(Ui.round(ic.equals(f.icon) ? Ui.SEL : 0x00000000, 14)));
            click(t, new Runnable() { public void run() { f.icon = ic; a.removeOverlay(holder[0]); a.refreshChrome(); a.renderPanes(); } });
            row.addView(t, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        TextView site = Ui.pillButton(a, "Use the site's icon", Ui.CHIP, Ui.TEXT);
        click(site, new Runnable() { public void run() { f.icon = null; a.removeOverlay(holder[0]); a.refreshChrome(); a.renderPanes(); } });
        c.addView(site, Ui.margins(Ui.lp(-1, Ui.dp(44)), 0, 16, 0, 0));
        holder[0] = sheet(c);
    }

    // ------------------------------------------------------------------ toolbar extras

    private ImageButton reloadBtn;
    private boolean loading;

    /** Reload becomes Stop while a page loads (like Chrome). */
    private View loadOrb;

    void setLoading(boolean on) {
        if (on == loading) return;
        loading = on;
        if (loadOrb != null) {
            final View o = loadOrb;
            if (on) { o.setVisibility(View.VISIBLE); o.setScaleX(0.3f); o.setScaleY(0.3f); o.setAlpha(0f); o.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Ui.d(420)).setInterpolator(Ui.bouncy()).start(); }
            else o.animate().scaleX(0.3f).scaleY(0.3f).alpha(0f).setDuration(Ui.d(260)).withEndAction(new Runnable() { public void run() { if (!loading) o.setVisibility(View.GONE); } }).start();
        }
        if (reloadBtn != null) {
            reloadBtn.setImageResource(on ? R.drawable.ic_close : R.drawable.ic_refresh);
            reloadBtn.setContentDescription(on ? "Stop loading" : "Reload");
        }
    }

    static final String[] SHORTCUTS = {"None", "Share", "Reader mode", "Bookmark", "Translate", "New private tab", "Screenshot", "Find in page", "Read later",
            "Forward", "New tab", "Burn (fire button)", "Time Machine", "Bookmarks", "Zen view", "Page menu"};
    static final int[] SHORTCUT_ICONS = {0, R.drawable.ic_share, R.drawable.ic_reader, R.drawable.ic_star, R.drawable.ic_translate, R.drawable.ic_lock, R.drawable.ic_lens, R.drawable.ic_search, R.drawable.ic_reader,
            R.drawable.ic_forward, R.drawable.ic_plus, R.drawable.ic_fire, R.drawable.ic_history, R.drawable.ic_star, R.drawable.ic_eye, R.drawable.ic_more};

    int shortcut() { return a.getSharedPreferences("ui", 0).getInt("shortcut", 0); }
    // ------------------------------------------------------------------ your own toolbar (folded and unfolded)

    /** Every button the toolbar can hold: id, name, icon. "address" is the address field and is always there. */
    static final Object[][] BAR_ITEMS = {
            {"address", "Address bar", R.drawable.ic_search}, {"back", "Back", R.drawable.ic_back}, {"forward", "Forward", R.drawable.ic_forward},
            {"reload", "Reload", R.drawable.ic_refresh}, {"home", "Start page", R.drawable.ic_home}, {"tabs", "Tabs", R.drawable.ic_split},
            {"newtab", "New tab", R.drawable.ic_plus}, {"share", "Share", R.drawable.ic_share}, {"menu", "Page menu", R.drawable.ic_more},
            {"settings", "Settings", R.drawable.ic_settings}, {"sidebar", "Sidebar", R.drawable.ic_sidebar},
            {"bookmark", "Bookmark this page", R.drawable.ic_star}, {"bookmarks", "Bookmarks", R.drawable.ic_archive}, {"history", "History", R.drawable.ic_history},
            {"reader", "Reader mode", R.drawable.ic_reader}, {"readlater", "Read later", R.drawable.ic_reader}, {"find", "Find in page", R.drawable.ic_search},
            {"translate", "Translate", R.drawable.ic_translate}, {"private", "New private tab", R.drawable.ic_lock}, {"screenshot", "Screenshot", R.drawable.ic_lens},
            {"assistant", "Assistant", R.drawable.ic_sparkle}, {"burn", "Burn", R.drawable.ic_fire}, {"timemachine", "Time Machine", R.drawable.ic_history},
            {"zen", "Zen view", R.drawable.ic_eye}};
    static final String BAR_FOLDED = "back,address,tabs", BAR_UNFOLDED = "sidebar,back,forward,address,share,newtab,tabs";
    static final int MAX_FOLDED = 5, MAX_UNFOLDED = 10;

    static Object[] barItem(String id) { for (Object[] it : BAR_ITEMS) if (it[0].equals(id)) return it; return null; }

    /** The buttons for the folded (phone) or unfolded (tablet) toolbar, in order. */
    List<String> barItems(boolean unfolded) {
        android.content.SharedPreferences p = a.getSharedPreferences("ui", 0);
        String v = p.getString(unfolded ? "bar_unfolded" : "bar_folded", null);
        if (v == null) {
            // first time: start from the old layout, keeping the one toolbar shortcut you'd picked
            v = Styles.defaultBar(Ui.style)[unfolded ? 1 : 0];
            String[] old = {null, "share", "reader", "bookmark", "translate", "private", "screenshot", "find", "readlater", "forward", "newtab", "burn", "timemachine", "bookmarks", "zen", "menu"};
            int k = shortcut();
            if (k > 0 && k < old.length && !("," + v + ",").contains("," + old[k] + ",")) v = v.replace(",tabs", "," + old[k] + ",tabs");
        }
        List<String> out = new ArrayList<>();
        for (String id : v.split(",")) if (barItem(id) != null && !out.contains(id)) out.add(id);
        if (!out.contains("address")) out.add(Math.min(1, out.size()), "address");
        return out;
    }

    void saveBar(boolean unfolded, List<String> ids) {
        // once you've arranged it yourself, changing style no longer replaces your toolbar
        a.getSharedPreferences("ui", 0).edit().putString(unfolded ? "bar_unfolded" : "bar_folded", android.text.TextUtils.join(",", ids)).putBoolean("bar_custom", true).apply();
        a.layoutChrome();
    }

    /** One toolbar button. Back and forward keep their long-press history; tabs is the usual tabs button. */
    View barButton(final String id, int size, int tint) {
        if ("tabs".equals(id)) return tabsButton();
        Object[] it = barItem(id);
        if (it == null || "address".equals(id)) return null;
        if ("sidebar".equals(id) && !a.wide) return null;
        final ImageButton b = Ui.iconButton(a, (Integer) it[2], tint, 0, size, (String) it[1]);
        Runnable run = null;
        boolean ownHold = false;
        switch (id) {
            case "back":
                run = new Runnable() { public void run() { a.toolbarBack(); } };
                longClick(b, new Runnable() { public void run() { historyMenu(true); } });
                navBack.add(b);
                ownHold = true;
                break;
            case "forward":
                run = new Runnable() { public void run() { WebView w = a.currentWebView(); if (w != null && w.canGoForward()) w.goForward(); } };
                longClick(b, new Runnable() { public void run() { historyMenu(false); } });
                navFwd.add(b);
                ownHold = true;
                break;
            case "reload":
                run = new Runnable() { public void run() { WebView w = a.currentWebView(); if (w == null) return; if (loading) w.stopLoading(); else w.reload(); } };
                reloadBtn = b;
                break;
            case "home":
                run = new Runnable() { public void run() { Store.Tab t = a.currentTab(); if (t != null) a.load(t, Store.HOME); } };
                break;
            case "newtab":
                run = new Runnable() { public void run() { a.newTab(); } };
                longClick(b, new Runnable() { public void run() { newTabMenu(); } });
                ownHold = true;
                break;
            case "share":
                run = new Runnable() { public void run() { Store.Tab t = a.currentTab(); if (t != null && !Store.HOME.equals(t.url)) a.share(t.url, t.title); else a.toast("Open a page to share it"); } };
                break;
            case "menu": run = new Runnable() { public void run() { menuSheet(); } }; break;
            case "settings": run = new Runnable() { public void run() { settingsPage(); } }; break;
            case "sidebar":
                run = new Runnable() { public void run() { a.toggleSidebar(); } };
                longClick(b, new Runnable() {
                    public void run() {
                        if (!a.store.sidebarDocked) { a.toggleSidebar(); return; }
                        setRail(!railMode());
                        flash(railMode() ? "Sidebar: icons only" : "Sidebar: tab titles");
                    }
                });
                ownHold = true;
                break;
            case "bookmark": run = new Runnable() { public void run() { toggleBookmark(); } }; break;
            case "bookmarks": run = new Runnable() { public void run() { libraryPage(4); } }; break;
            case "history": run = new Runnable() { public void run() { libraryPage(3); } }; break;
            case "reader": run = new Runnable() { public void run() { openReader(); } }; break;
            case "readlater": run = new Runnable() { public void run() { Store.Tab t = a.currentTab(); if (t != null && !Store.HOME.equals(t.url)) a.extras.addToReadingList(t.title, t.url); } }; break;
            case "find": run = new Runnable() { public void run() { findBar(); } }; break;
            case "translate": run = new Runnable() { public void run() { a.translate(); } }; break;
            case "private": run = new Runnable() { public void run() { a.extras.openPrivateTab(Store.HOME); } }; break;
            case "screenshot": run = new Runnable() { public void run() { a.feat.screenshot(); } }; break;
            case "assistant": run = new Runnable() { public void run() { a.assistant.open(null, null); } }; break;
            case "burn": run = new Runnable() { public void run() { fireSheet(); } }; break;
            case "timemachine": run = new Runnable() { public void run() { timeMachine(); } }; break;
            case "zen": run = new Runnable() { public void run() { a.setZen(true); } }; break;
            default: break;
        }
        if (run != null) click(b, run);
        Ui.pullable(b);
        // hold a button that has no long-press of its own to rearrange the toolbar
        if (!ownHold) longClick(b, new Runnable() { public void run() { toolbarEditor(a.wide); } });
        return b;
    }

    /**
     * Customise toolbar: separate layouts for folded and unfolded. A live preview at the top, the buttons in the
     * toolbar (move them, remove them) and the ones you can add.
     */
    void toolbarEditor(final boolean startUnfolded) {
        final boolean[] unf = {startUnfolded}, opened = {false};
        final LinearLayout body = Ui.col(a);
        final Runnable[] fill = new Runnable[1];
        fill[0] = new Runnable() {
            public void run() {
                body.removeAllViews();
                final List<String> ids = barItems(unf[0]);
                final int max = unf[0] ? MAX_UNFOLDED : MAX_FOLDED;
                body.addView(segmented(new String[]{"Folded", "Unfolded"}, unf[0] ? 1 : 0, new ChoiceHandler() {
                    public void pick(int w) { unf[0] = w == 1; fill[0].run(); }
                }), Ui.margins(Ui.lp(-1, -2), 0, 6, 0, 0));
                // live preview of the bar
                LinearLayout pv = Ui.row(a);
                pv.setGravity(Gravity.CENTER_VERTICAL);
                pv.setPadding(Ui.dp(10), 0, Ui.dp(10), 0);
                pv.setBackground(Ui.round(Ui.CARD, 26));
                for (String id : ids) {
                    if ("sidebar".equals(id) && !unf[0]) continue;
                    if ("address".equals(id)) {
                        TextView ad = Ui.single(Ui.text(a, "example.com", 13, Ui.MUTED, false));
                        ad.setGravity(Gravity.CENTER);
                        ad.setBackground(Ui.round(Ui.dark ? 0x22FFFFFF : 0x14000000, 16));
                        pv.addView(ad, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(32), 1f), 4, 0, 4, 0));
                    } else pv.addView(Ui.icon(a, (Integer) barItem(id)[2], unf[0] ? a.accent() : Ui.TEXT, 19), Ui.margins(Ui.lp(Ui.dp(19), Ui.dp(19)), 7, 0, 7, 0));
                }
                body.addView(pv, Ui.margins(Ui.lp(-1, Ui.dp(52)), 0, 14, 0, 0));
                TextView hint = Ui.text(a, (unf[0] ? "Used when the Fold is open. " : "Used when the Fold is closed. ") + "Up to " + max + " buttons beside the address bar. Hold a toolbar button to come back here.", 12.5f, Ui.MUTED, false);
                hint.setPadding(Ui.dp(4), Ui.dp(8), Ui.dp(4), 0);
                body.addView(hint);

                body.addView(section("In the toolbar"));
                for (int i = 0; i < ids.size(); i++) {
                    final int k = i;
                    final String id = ids.get(i);
                    final boolean addr = "address".equals(id);
                    LinearLayout r = Ui.row(a);
                    r.setMinimumHeight(Ui.dp(50));
                    r.setGravity(Gravity.CENTER_VERTICAL);
                    if (!addr) {
                        ImageButton rm = Ui.iconButton(a, R.drawable.ic_close, 0xFFFFFFFF, 0, 24, "Remove " + barItem(id)[1]);
                        rm.setBackground(Ui.round(0xFFFF3B30, 12));
                        click(rm, new Runnable() { public void run() { ids.remove(k); saveBar(unf[0], ids); fill[0].run(); } });
                        r.addView(rm, Ui.margins(Ui.lp(Ui.dp(24), Ui.dp(24)), 0, 0, 12, 0));
                    } else r.addView(new View(a), Ui.lp(Ui.dp(36), 1));
                    r.addView(Ui.icon(a, (Integer) barItem(id)[2], Ui.TEXT2, 20), Ui.lp(Ui.dp(20), Ui.dp(20)));
                    TextView tl = Ui.text(a, (String) barItem(id)[1] + (addr ? " · always there" : "sidebar".equals(id) && !unf[0] ? " · unfolded only" : ""), 15.5f, Ui.TEXT, false);
                    tl.setPadding(Ui.dp(12), 0, 0, 0);
                    r.addView(tl, new LinearLayout.LayoutParams(0, -2, 1f));
                    ImageButton up = Ui.iconButton(a, R.drawable.ic_back, k == 0 ? Ui.DIM : a.accent(), 0, 40, "Move " + barItem(id)[1] + " left");
                    up.setRotation(90);
                    ImageButton dn = Ui.iconButton(a, R.drawable.ic_back, k == ids.size() - 1 ? Ui.DIM : a.accent(), 0, 40, "Move " + barItem(id)[1] + " right");
                    dn.setRotation(-90);
                    click(up, new Runnable() { public void run() { if (k == 0) return; ids.add(k - 1, ids.remove(k)); saveBar(unf[0], ids); fill[0].run(); } });
                    click(dn, new Runnable() { public void run() { if (k >= ids.size() - 1) return; ids.add(k + 1, ids.remove(k)); saveBar(unf[0], ids); fill[0].run(); } });
                    r.addView(up);
                    r.addView(dn);
                    body.addView(r);
                }

                body.addView(section("More buttons"));
                for (final Object[] it : BAR_ITEMS) {
                    final String id = (String) it[0];
                    if (ids.contains(id) || ("sidebar".equals(id) && !unf[0])) continue;
                    LinearLayout r = Ui.row(a);
                    r.setMinimumHeight(Ui.dp(50));
                    r.setGravity(Gravity.CENTER_VERTICAL);
                    ImageButton add = Ui.iconButton(a, R.drawable.ic_plus, 0xFFFFFFFF, 0, 24, "Add " + it[1]);
                    add.setBackground(Ui.round(0xFF34C759, 12));
                    r.addView(add, Ui.margins(Ui.lp(Ui.dp(24), Ui.dp(24)), 0, 0, 12, 0));
                    r.addView(Ui.icon(a, (Integer) it[2], Ui.TEXT2, 20), Ui.lp(Ui.dp(20), Ui.dp(20)));
                    TextView tl = Ui.text(a, (String) it[1], 15.5f, Ui.TEXT, false);
                    tl.setPadding(Ui.dp(12), 0, 0, 0);
                    r.addView(tl, new LinearLayout.LayoutParams(0, -2, 1f));
                    Runnable doAdd = new Runnable() {
                        public void run() {
                            if (ids.size() - 1 >= max) { a.toast("That's as many as fit. Remove one first"); return; }
                            int at = ids.indexOf("tabs");   // new buttons go just before Tabs, or at the end
                            ids.add(at < 0 ? ids.size() : at, id);
                            saveBar(unf[0], ids);
                            fill[0].run();
                        }
                    };
                    click(add, doAdd);
                    click(r, doAdd);
                    body.addView(r);
                }
                body.addView(section(" "));
                body.addView(valueRow("Reset the " + (unf[0] ? "unfolded" : "folded") + " toolbar", Ui.STYLES[Ui.style] + " default", new Runnable() {
                    public void run() {
                        a.getSharedPreferences("ui", 0).edit().putString(unf[0] ? "bar_unfolded" : "bar_folded", Styles.defaultBar(Ui.style)[unf[0] ? 1 : 0]).apply();
                        a.layoutChrome();
                        fill[0].run();
                    }
                }));
                if (opened[0]) groupIntoCards(body);   // page() groups the first build itself
            }
        };
        fill[0].run();
        opened[0] = true;
        page("Toolbar", body, null);
    }


    /** One toolbar button you choose in Settings (Chrome's "toolbar shortcut"). Long-press it to change it. */
    private View shortcutButton(int size) {
        final int k = shortcut();
        if (k <= 0 || k >= SHORTCUTS.length) return null;
        ImageButton b = Ui.iconButton(a, SHORTCUT_ICONS[k], Ui.TEXT2, 0, size, SHORTCUTS[k]);
        click(b, new Runnable() {
            public void run() {
                Store.Tab t = a.currentTab();
                boolean page = t != null && !Store.HOME.equals(t.url);
                switch (k) {
                    case 1: if (page) a.share(t.url, t.title); break;
                    case 2: openReader(); break;
                    case 3: toggleBookmark(); break;
                    case 4: a.translate(); break;
                    case 5: a.extras.openPrivateTab(Store.HOME); break;
                    case 6: a.feat.screenshot(); break;
                    case 7: findBar(); break;
                    case 8: if (page) a.extras.addToReadingList(t.title, t.url); break;
                    case 9: { WebView w = a.currentWebView(); if (w != null && w.canGoForward()) w.goForward(); break; }
                    case 10: a.newTab(); break;
                    case 11: fireSheet(); break;
                    case 12: timeMachine(); break;
                    case 13: libraryPage(1); break;
                    case 14: a.setZen(true); break;
                    case 15: menuSheet(); break;
                }
            }
        });
        longClick(b, new Runnable() { public void run() { toolbarEditor(a.wide); } });
        return b;
    }

    void pickShortcut() {
        choose("Toolbar button (hold it to change)", SHORTCUTS, new ChoiceHandler() {
            public void pick(int w) { a.getSharedPreferences("ui", 0).edit().putInt("shortcut", w).apply(); a.layoutChrome(); }
        });
    }

    /** Long-press back or forward: the pages you can jump to (like Chrome). */
    void historyMenu(boolean back) {
        final WebView w = a.currentWebView();
        if (w == null) return;
        android.webkit.WebBackForwardList h = w.copyBackForwardList();
        int cur = h.getCurrentIndex();
        final List<Integer> steps = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (back) for (int i = cur - 1; i >= 0 && steps.size() < 12; i--) { steps.add(i - cur); names.add(histName(h.getItemAtIndex(i))); }
        else for (int i = cur + 1; i < h.getSize() && steps.size() < 12; i++) { steps.add(i - cur); names.add(histName(h.getItemAtIndex(i))); }
        if (steps.isEmpty()) { a.toast(back ? "Nothing to go back to" : "Nothing to go forward to"); return; }
        names.add("Show full history");
        choose(back ? "Go back to" : "Go forward to", names.toArray(new String[0]), new ChoiceHandler() {
            public void pick(int k) { if (k >= steps.size()) libraryPage(3); else w.goBackOrForward(steps.get(k)); }
        });
    }

    private static String histName(android.webkit.WebHistoryItem it) {
        if (it == null) return "";
        String t = it.getTitle();
        return t == null || t.isEmpty() || t.startsWith("http") ? Ui.host(it.getUrl()) : t;
    }

    /** Long-press the new-tab button. */
    void newTabMenu() {
        final String clip = clipboardLink();
        List<String> names = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        names.add("New tab"); acts.add(new Runnable() { public void run() { closeDrawer(); a.newTab(); } });
        names.add("New private tab"); acts.add(new Runnable() { public void run() { a.extras.openPrivateTab(Store.HOME); } });
        if (clip != null) { names.add("Paste and go: " + (clip.length() > 40 ? clip.substring(0, 40) + "…" : clip)); acts.add(new Runnable() { public void run() { closeDrawer(); a.openTab(a.toUrl(clip), false); } }); }
        names.add("Search by voice"); acts.add(new Runnable() { public void run() { a.voiceSearch(); } });
        names.add("Reopen closed tab"); acts.add(new Runnable() { public void run() { a.reopenClosedTab(); } });
        // the last few closed tabs, by name
        int rc = 0;
        for (final Store.Item it : new ArrayList<>(a.store.archive)) {
            if (rc++ >= 4) break;
            names.add("↺  " + (it.title == null || it.title.isEmpty() ? Ui.host(it.url) : it.title));
            acts.add(new Runnable() { public void run() { a.store.archive.remove(it); a.openTab(it.url, false); } });
        }
        // Spaces, so you can switch without the sidebar
        if (a.store.spaces.size() > 1) for (int i = 0; i < a.store.spaces.size(); i++) {
            if (i == a.store.currentSpace) continue;
            final int idx = i;
            Store.Space x = a.store.spaces.get(i);
            names.add("Switch to " + x.name + (x.locked && !a.unlocked.contains(x.id) ? " (locked)" : ""));
            acts.add(new Runnable() { public void run() { a.switchSpace(idx); flash(a.store.space().name); } });
        }
        choose("New", names.toArray(new String[0]), new ChoiceHandler() { public void pick(int w) { acts.get(w).run(); } });
    }

    private String clipboardLink() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) return null;
            CharSequence t = cm.getPrimaryClip().getItemAt(0).getText();
            if (t == null) return null;
            String s = t.toString().trim();
            return s.isEmpty() || s.length() > 2000 ? null : s;
        } catch (Exception e) { return null; }
    }

    /** A list of choices, each with its own action. */
    void chooseFor(String title, String[] items, final Runnable[] actions) {
        choose(title, items, new ChoiceHandler() { public void pick(int w) { actions[w].run(); } });
    }

    /** A list of choices as an iOS action sheet near the bottom of the screen, where your thumb is. */
    void choose(String title, String[] items, final ChoiceHandler h) {
        final View[] holder = new View[1];
        LinearLayout c = Ui.col(a);
        if (title != null && !title.isEmpty()) {
            TextView t = Ui.single(Ui.text(a, title, 13.5f, Ui.MUTED, false));
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(16), 0, Ui.dp(16), Ui.dp(10));
            c.addView(t, Ui.lp(-1, -2));
        }
        LinearLayout list = Ui.col(a);
        list.setBackground(Ui.round(Ui.CARD2, 14));
        for (int i = 0; i < items.length; i++) {
            final int k = i;
            if (i > 0) {
                View d = new View(a);
                d.setBackgroundColor(Ui.DIVIDER);
                list.addView(d, Ui.lp(-1, Math.max(1, Ui.dp(0.7f))));
            }
            String label = items[i];
            boolean danger = label.startsWith("Close") || label.startsWith("Delete") || label.startsWith("Remove");
            TextView r = Ui.single(Ui.text(a, label, 17, danger ? 0xFFFF453A : a.accent(), false));
            r.setGravity(Gravity.CENTER);
            r.setMinHeight(Ui.dp(52));
            r.setPadding(Ui.dp(16), 0, Ui.dp(16), 0);
            r.setBackground(Ui.ripple(null));
            click(r, new Runnable() { public void run() { a.removeOverlay(holder[0]); h.pick(k); } });
            list.addView(r, Ui.lp(-1, -2));
        }
        c.addView(list, Ui.lp(-1, -2));
        TextView cancel = Ui.text(a, "Cancel", 17, a.accent(), true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setMinHeight(Ui.dp(52));
        cancel.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 14)));
        click(cancel, new Runnable() { public void run() { a.removeOverlay(holder[0]); } });
        c.addView(cancel, Ui.margins(Ui.lp(-1, -2), 0, 10, 0, 0));
        holder[0] = sheet(c);
    }

    interface ChoiceHandler { void pick(int which); }
    interface TextHandler { void done(String text); }

    void prompt(String title, String initial, String hint, final TextHandler h) {
        final EditText e = new EditText(a);
        e.setText(initial);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        e.setSelectAllOnFocus(true);   // renaming usually means replacing: one tap of a key does it
        FrameLayout f = new FrameLayout(a);
        f.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0);
        f.addView(e);
        final AlertDialog dlg = dialog().setTitle(title).setView(f)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { h.done(e.getText().toString()); }
                }).setNegativeButton("Cancel", null).create();
        // the keyboard comes up with the dialog, and its Done key saves, like tapping OK
        if (dlg.getWindow() != null) dlg.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, KeyEvent ev) {
                if (!dlg.isShowing()) return true;
                dlg.dismiss();
                h.done(e.getText().toString());
                return true;
            }
        });
        dlg.show();
        e.requestFocus();
    }

    private View flashChip;

    /** A short label above the bar, e.g. the tab you just swiped to. */
    void flash(String text) {
        if (flashChip != null) MainActivity.detach(flashChip);
        // longer messages wrap onto a second line instead of being cut off
        final TextView t = Ui.text(a, text, 14, Ui.TEXT, true);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setMaxWidth(Math.min(Ui.dp(340), a.getResources().getDisplayMetrics().widthPixels - Ui.dp(32)));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(40));
        t.setPadding(Ui.dp(18), Ui.dp(9), Ui.dp(18), Ui.dp(9));
        t.setBackground(Ui.glass(20, 0.94f));
        t.setElevation(Ui.dp(10));
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);   // read out by TalkBack, not just shown
        FrameLayout.LayoutParams lp = Ui.flp(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        // never on top of a snackbar: sit just above it
        lp.bottomMargin = a.barInset() + Ui.dp(4) + (snack != null && snack.getParent() != null ? Math.max(snack.getHeight(), Ui.dp(52)) + Ui.dp(8) : 0);
        a.chipLayer.addView(t, lp);
        flashChip = t;
        t.setAlpha(0f);
        t.setTranslationY(Ui.dp(10));
        t.animate().alpha(1f).translationY(0).setDuration(Ui.d(160)).start();
        Ui.materialize(t, 0);
        a.ui.postDelayed(new Runnable() {
            public void run() {
                if (flashChip != t) return;
                t.animate().alpha(0f).setDuration(Ui.d(220)).withEndAction(new Runnable() { public void run() { MainActivity.detach(t); } }).start();
                flashChip = null;
            }
        }, Math.min(3500, 1100 + Math.max(0, text.length() - 18) * 45));   // time to read it: short ones go quickly
    }

    private ImageView iconImage(Bitmap b, int sizeDp) {
        ImageView iv = new ImageView(a);
        iv.setImageBitmap(b);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setClipToOutline(true);
        iv.setBackground(Ui.round(0x00000000, sizeDp / 4f));
        return iv;
    }

    View favicon(String url, String name, final int sizeDp) {
        String host = Ui.host(url);
        Bitmap b = host.isEmpty() ? null : a.iconFor(host);
        if (b != null) {
            ImageView iv = iconImage(b, sizeDp);
            iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(sizeDp), Ui.dp(sizeDp)));
            return iv;
        }
        String key = host.isEmpty() ? name : host;
        TextView t = Ui.letterTile(a, name == null || name.isEmpty() ? key : name, sizeDp, sizeDp / 3.5f);
        t.setBackground(Ui.round(Ui.tileColor(key), sizeDp / 3.5f));
        if (host.isEmpty() || !url.startsWith("http")) return t;
        // show the letter now and swap in the site's real icon once it has downloaded
        final FrameLayout holder = new FrameLayout(a);
        holder.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(sizeDp), Ui.dp(sizeDp)));
        holder.addView(t, new FrameLayout.LayoutParams(-1, -1));
        a.fetchIcon(host, new MainActivity.IconReady() {
            public void ready(Bitmap bm) {
                holder.removeAllViews();
                holder.addView(iconImage(bm, sizeDp), new FrameLayout.LayoutParams(-1, -1));
            }
        });
        return holder;
    }

    private View dot(int color, int sizeDp) {
        View d = new View(a);
        d.setBackground(Ui.round(color, sizeDp / 2f));
        d.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(sizeDp), Ui.dp(sizeDp)));
        return d;
    }

    private Toggle toggle(boolean on) {
        Toggle s = new Toggle(a, a.accent());
        s.setChecked(on);
        return s;
    }

    interface Toggled { void set(boolean on); }

    View switchRow(String title, String sub, boolean on, final Toggled t) {
        LinearLayout r = Ui.row(a);
        r.setMinimumHeight(Ui.dp(56));
        r.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
        LinearLayout tx = Ui.col(a);
        tx.addView(Ui.text(a, title, 16, Ui.TEXT, false));
        if (sub != null) {
            TextView s = Ui.text(a, sub, 13, Ui.MUTED, false);
            s.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(s);
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        final Toggle sw = toggle(on);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean c) { t.set(c); }
        });
        r.addView(sw);
        click(r, new Runnable() { public void run() { sw.toggle(); } });
        return r;
    }

    View valueRow(String title, String value, Runnable r) {
        LinearLayout row = Ui.row(a);
        row.setMinimumHeight(Ui.dp(56));
        row.addView(Ui.text(a, title, 16, Ui.TEXT, false), new LinearLayout.LayoutParams(0, -2, 1f));
        if (value != null) { TextView v = Ui.single(Ui.text(a, value, 16, Ui.MUTED, false)); v.setMaxWidth(Ui.dp(200)); v.setPadding(Ui.dp(8), 0, Ui.dp(6), 0); row.addView(v); }
        row.addView(Ui.icon(a, R.drawable.ic_forward, Ui.dark ? 0xFF5A5A5F : 0xFFC4C4C7, 15));
        row.setBackground(Ui.ripple(null));
        if (r != null) click(row, r);
        return row;
    }

    View actionRow(int icon, String title, String sub, Runnable r) {
        LinearLayout row = Ui.row(a);
        row.setMinimumHeight(Ui.dp(52));
        row.setPadding(Ui.dp(12), Ui.dp(4), Ui.dp(12), Ui.dp(4));
        row.setBackground(Ui.ripple(Ui.round(0x00000000, 14)));
        FrameLayout ib = new FrameLayout(a);
        ib.setBackground(Ui.round(Ui.SURFACE, 10));
        ImageView ic = Ui.icon(a, icon, a.accent(), 18);
        ib.addView(ic, Ui.flp(Ui.dp(18), Ui.dp(18), Gravity.CENTER));
        row.addView(ib, Ui.lp(Ui.dp(34), Ui.dp(34)));
        LinearLayout tx = Ui.col(a);
        tx.setPadding(Ui.dp(14), 0, 0, 0);
        tx.addView(Ui.single(Ui.text(a, title, 15, Ui.TEXT, false)));
        if (sub != null && !sub.isEmpty()) {
            TextView s = Ui.single(Ui.text(a, sub, 12, Ui.MUTED, false));
            s.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(s);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        click(row, r);
        return row;
    }

    View section(String title) {
        TextView t = Ui.label(a, title);
        t.setPadding(Ui.dp(16), Ui.dp(26), 0, Ui.dp(7));
        t.setTag("section");
        return t;
    }

    /** One UI / iOS style: everything under a section heading sits in its own rounded card. */
    private void groupIntoCards(LinearLayout body) {
        boolean any = false;
        for (int i = 0; i < body.getChildCount(); i++) if ("section".equals(body.getChildAt(i).getTag())) { any = true; break; }
        if (!any) return;
        java.util.List<View> kids = new java.util.ArrayList<>();
        for (int i = 0; i < body.getChildCount(); i++) kids.add(body.getChildAt(i));
        body.removeAllViews();
        LinearLayout card = null;
        for (View v : kids) {
            if ("section".equals(v.getTag())) {
                body.addView(v);
                card = Ui.col(a);
                card.setPadding(Ui.dp(16), Ui.dp(2), Ui.dp(16), Ui.dp(2));
                card.setBackground(Ui.round(Ui.CARD, 22 * Ui.cornerScale));
                body.addView(card, Ui.lp(-1, -2));
                continue;
            }
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            boolean isDivider = v.getClass() == View.class && lp != null && lp.height > 0 && lp.height <= Ui.dp(1);
            if (card == null) { if (!isDivider) body.addView(v, lp != null ? lp : Ui.lp(-1, -2)); continue; }
            if (isDivider) continue; // dividers are added below, the same way everywhere
            if (card.getChildCount() > 0) {
                View d = new View(a);
                d.setBackgroundColor(Ui.DIVIDER);
                card.addView(d, Ui.lp(-1, Math.max(1, Ui.dp(0.7f))));
            }
            if (lp instanceof LinearLayout.LayoutParams) card.addView(v, lp); else card.addView(v, Ui.lp(-1, -2));
        }
    }

    /** A setting with its name on the left and a compact segmented control on the right. */
    View segRow(String label, View seg) {
        LinearLayout r = Ui.row(a);
        r.setMinimumHeight(Ui.dp(56));
        r.addView(Ui.text(a, label, 16, Ui.TEXT, false), new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(seg, Ui.lp(Ui.dp(a.wide ? 280 : 210), -2));
        return r;
    }

    /** iOS segmented control: a grey track with the chosen option on a raised thumb. */
    View segmented(String[] labels, int selected, final ChoiceHandler h) {
        LinearLayout seg = Ui.row(a);
        seg.setBackground(Ui.round(Ui.dark ? 0xFF2C2C2E : 0xFFE3E3E8, 9));
        seg.setPadding(Ui.dp(2), Ui.dp(2), Ui.dp(2), Ui.dp(2));
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            boolean on = i == selected;
            if (i > 0) {
                View sep = new View(a);
                boolean hideSep = on || i - 1 == selected;
                sep.setBackgroundColor(hideSep ? 0x00000000 : (Ui.dark ? 0xFF48484A : 0xFFC7C7CC));
                LinearLayout.LayoutParams sl = Ui.lp(Math.max(1, Ui.dp(1)), Ui.dp(16));
                sl.gravity = Gravity.CENTER_VERTICAL;
                seg.addView(sep, sl);
            }
            TextView b = Ui.text(a, labels[i], 13.5f, Ui.TEXT, on);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            if (on) {
                b.setBackground(Ui.round(Ui.dark ? 0xFF636366 : 0xFFFFFFFF, 7));
                b.setElevation(Ui.dp(1.5f));
            } else b.setBackground(Ui.ripple(Ui.round(0x00000000, 7)));
            b.setContentDescription(labels[i] + (on ? ", selected" : ""));
            final TextView bb = b;
            click(b, new Runnable() { public void run() { bb.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); h.pick(k); } });
            seg.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(32), 1f));
        }
        return seg;
    }

    /** Whether this phone can play Widevine video, and at what quality. */
    String drmStatus() {
        try {
            java.util.UUID wv = new java.util.UUID(0xEDEF8BA979D64ACEL, 0xA3C827DCD51D21EDL);
            if (!android.media.MediaDrm.isCryptoSchemeSupported(wv)) return "This phone doesn't support Widevine.";
            android.media.MediaDrm d = new android.media.MediaDrm(wv);
            String level = d.getPropertyString("securityLevel");
            if (Build.VERSION.SDK_INT >= 28) d.close(); else d.release();
            return "Widevine " + level + (level.contains("1") ? ": HD playback supported." : ": playback works, some sites limit quality.");
        } catch (Throwable e) { return ""; }
    }

    /** The most recent tab open on another of your devices: [device, title, url], or null. */
    String[] latestOtherTab() {
        for (Object[] d : a.sync.otherDevices()) {
            if (System.currentTimeMillis() - (Long) d[1] > 6 * 3600000L) continue;
            org.json.JSONArray tabs = (org.json.JSONArray) d[2];
            if (tabs == null || tabs.length() == 0) continue;
            org.json.JSONObject best = null;
            for (int i = 0; i < tabs.length(); i++) { org.json.JSONObject o = tabs.optJSONObject(i); if (o != null && (best == null || o.optLong("time") > best.optLong("time"))) best = o; }
            if (best == null) continue;
            String url = best.optString("u");
            if (a.findOpen(url, null) != null) return null;
            return new String[]{(String) d[0], Ui.prettyName(best.optString("t"), url), url};
        }
        return null;
    }

    /** Tabs open on your other devices, grouped by device. */
    void otherDevices() {
        final View[] holder = new View[1];
        LinearLayout c = Ui.col(a);
        TextView h = Ui.text(a, "Tabs on your other devices", 20, Ui.TEXT, true);
        h.setPadding(Ui.dp(4), 0, 0, Ui.dp(10));
        c.addView(h);
        if (!a.sync.on()) {
            TextView t = Ui.text(a, "Turn on Sync to see what's open on your other devices running Tern, and pick up where you left off.", 14, Ui.MUTED, false);
            t.setPadding(Ui.dp(4), 0, Ui.dp(4), Ui.dp(14));
            c.addView(t);
            c.addView(actionRow(R.drawable.ic_sync, "Start syncing", "First device: choose a passphrase and a cloud folder", new Runnable() { public void run() { a.removeOverlay(holder[0]); a.sync.startSetup(true); } }));
            c.addView(actionRow(R.drawable.ic_sync, "Join from another device", "Pick the sync file your other device made", new Runnable() { public void run() { a.removeOverlay(holder[0]); a.sync.startSetup(false); } }));
        } else {
            List<Object[]> devs = a.sync.otherDevices();
            if (devs.isEmpty()) {
                TextView t = Ui.text(a, "No other devices yet. On your other device, open Settings › Sync › Join from another device and pick the same file. " + a.sync.status() + ".", 14, Ui.MUTED, false);
                t.setPadding(Ui.dp(4), 0, Ui.dp(4), Ui.dp(14));
                c.addView(t);
            }
            for (Object[] d : devs) {
                final org.json.JSONArray tabs = (org.json.JSONArray) d[2];
                TextView dn = Ui.text(a, d[0] + "  ·  " + android.text.format.DateUtils.getRelativeTimeSpanString((Long) d[1], System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS), 13, Ui.MUTED, true);
                dn.setPadding(Ui.dp(4), Ui.dp(12), 0, Ui.dp(6));
                c.addView(dn);
                if (tabs == null || tabs.length() == 0) { TextView e = Ui.text(a, "No open tabs", 14, Ui.MUTED, false); e.setPadding(Ui.dp(4), 0, 0, Ui.dp(6)); c.addView(e); continue; }
                for (int i = 0; i < tabs.length() && i < 60; i++) {
                    org.json.JSONObject o = tabs.optJSONObject(i);
                    if (o == null) continue;
                    final String url = o.optString("u");
                    c.addView(actionRow(o.optBoolean("pin") ? R.drawable.ic_pin : R.drawable.ic_page, Ui.prettyName(o.optString("t"), url), Ui.host(url), new Runnable() {
                        public void run() { a.removeOverlay(holder[0]); a.openTab(url, false); }
                    }));
                }
                if (tabs.length() > 1) {
                    c.addView(actionRow(R.drawable.ic_plus, "Open all " + tabs.length(), null, new Runnable() {
                        public void run() { a.removeOverlay(holder[0]); for (int i = 0; i < tabs.length(); i++) a.openTab(tabs.optJSONObject(i).optString("u"), true); a.refreshChrome(); flash("Opened " + tabs.length() + " tabs"); }
                    }));
                }
            }
            c.addView(actionRow(R.drawable.ic_sync, "Sync now", a.sync.status(), new Runnable() { public void run() { a.removeOverlay(holder[0]); a.sync.syncNow(true); } }));
        }
        holder[0] = sheet(c);
    }

    /** Bottom sheet on phones, centred card on wide screens. */
    View sheet(View content) {
        final FrameLayout wrap = new FrameLayout(a);
        final View scrim = new View(a);
        scrim.setBackgroundColor(Ui.dark ? 0x99000000 : 0x59000000);
        wrap.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        scrim.setClickable(true);
        scrim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { a.removeOverlay(wrap); } });
        final float[] downY = {0};
        final long[] downAt = {0};
        ScrollView sv = new ScrollView(a) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                // remember where every touch starts, even when a row inside the sheet takes the touch first
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downY[0] = e.getRawY(); downAt[0] = System.currentTimeMillis(); }
                return super.dispatchTouchEvent(e);
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        sv.setFillViewport(false);
        LinearLayout card = Ui.col(a);
        // each style's own sheet: Safari's grabber, Chrome's drag handle, Nothing's dots, Glass OS's orb in its scoop…
        card.setPadding(Ui.dp(20), Ui.dp(Ui.style == Ui.LIQUID ? 1 : Ui.style == Ui.MATERIAL ? 4 : 12), Ui.dp(20), Ui.dp(24));
        LinearLayout.LayoutParams[] hpo = new LinearLayout.LayoutParams[1];
        View handle = Styles.sheetHandle(a, hpo);
        card.addView(handle, hpo[0]);
        card.addView(content, Ui.lp(-1, -2));
        sv.addView(card);
        FrameLayout.LayoutParams lp;
        sv.setBackground(Styles.sheetBackground(a.wide));
        sv.setElevation(Ui.dp(18));
        sv.setClipToOutline(true);
        if (a.wide) {
            lp = Ui.flp(Ui.dp(560), -2, Gravity.CENTER);
            lp.topMargin = lp.bottomMargin = Ui.dp(32);
        } else {
            lp = Ui.flp(-1, -2, Gravity.BOTTOM);
            Styles.sheetMargins(lp);
        }
        wrap.addView(sv, lp);
        // iOS sheet: rises from the bottom edge on a soft spring (a centred card on wide screens scales up instead)
        Styles.enter(sv, a.wide, a.getResources().getDisplayMetrics().heightPixels);
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(Ui.d(280)).setInterpolator(Ui.iosEase()).start();
        sv.setClickable(true);
        if (!a.wide) {
            // drag the sheet down (from its top, or anywhere once its list is scrolled to the top) to close it
            final ScrollView fsv = sv;
            sv.setOnTouchListener(new View.OnTouchListener() {
                float y0, last, off; long t0; boolean dragging;
                public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN: dragging = false; return false;
                        case MotionEvent.ACTION_MOVE: {
                            y0 = downY[0];
                            t0 = downAt[0];
                            float raw = e.getRawY() - y0;
                            // the sheet follows from where the drag began, instead of jumping down by the start distance
                            if (!dragging && raw > Ui.dp(10) && fsv.getScrollY() == 0) { dragging = true; off = raw; }
                            float dy = raw - off;
                            if (dragging) {
                                fsv.setTranslationY(Math.max(0, dy));
                                // the dimmed page behind brightens as the sheet goes, like iOS
                                scrim.setAlpha(1f - Math.min(1f, Math.max(0, dy) / Math.max(1f, fsv.getHeight())));
                                last = e.getRawY();
                                return true;
                            }
                            return false;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            if (!dragging) return false;
                            dragging = false;
                            float dy = e.getRawY() - y0;
                            float speed = dy / Math.max(1, System.currentTimeMillis() - t0);
                            if (dy > Ui.dp(110) || (speed > 0.9f && dy > Ui.dp(30))) {
                                scrim.animate().alpha(0f).setDuration(Ui.d(220)).start();
                                fsv.animate().translationY(fsv.getHeight() + Ui.dp(40)).setDuration(Ui.d(220)).setInterpolator(Ui.iosOut())
                                        .withEndAction(new Runnable() { public void run() { a.removeOverlayNow(wrap); } }).start();
                            } else {
                                scrim.animate().alpha(1f).setDuration(Ui.d(240)).start();
                                fsv.animate().translationY(0).setDuration(Ui.d(380)).setInterpolator(Ui.spring()).start();
                            }
                            return true;
                    }
                    return false;
                }
            });
        }
        a.pushOverlay(wrap);
        a.sheetOpened(wrap);
        if (Ui.rich() && content instanceof ViewGroup) Ui.stagger((ViewGroup) content, 8, 22, 90);
        return wrap;
    }

    private String lastHomeAnim;

    /** Chrome's and Edge's big search box on the start page: tap to search. */
    private View homeSearchBox(final Store.Tab tab) {
        LinearLayout b = Ui.row(a);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(Ui.dp(18), 0, Ui.dp(10), 0);
        b.setBackground(Ui.round(Ui.style == Ui.MATERIAL ? Ui.SURFACE2 : Ui.CARD, 28));
        if (Ui.style == Ui.FLUENT) b.setBackground(Ui.roundStroke(Ui.CARD, 8, Ui.LINE2, 0.8f));
        b.addView(Ui.icon(a, R.drawable.ic_search, Ui.MUTED, 20), Ui.lp(Ui.dp(20), Ui.dp(20)));
        TextView t = Ui.text(a, "Search or type URL", 16, Ui.MUTED, false);
        t.setPadding(Ui.dp(12), 0, 0, 0);
        b.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton mic = Ui.iconButton(a, R.drawable.ic_mic, Ui.TEXT2, 0, 40, "Search by voice");
        click(mic, new Runnable() { public void run() { a.voiceSearch(); } });
        b.addView(mic, Ui.lp(Ui.dp(40), Ui.dp(40)));
        click(b, new Runnable() { public void run() { commandBar(""); } });
        return b;
    }

    /** Full-screen page with a back button. */
    View page(String title, View body, View extra) {
        final LinearLayout p = Ui.col(a);
        p.setBackgroundColor(Ui.BG);
        p.setClickable(true);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(6), Ui.dp(8), Ui.dp(12), Ui.dp(8));
        ImageButton back = Ui.iconButton(a, R.drawable.ic_back, a.accent(), 0, 48, "Back");
        click(back, new Runnable() { public void run() { a.removeOverlay(p); } });
        head.addView(back);
        final TextView t = Ui.single(Ui.text(a, title, 17, Ui.TEXT, true));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, Ui.dp(extra == null ? 48 : 0), 0);
        t.setAlpha(0f);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (extra != null) head.addView(extra);
        p.addView(head, Ui.lp(-1, -2));
        final View line = Ui.divider(a);
        line.setAlpha(0f);
        p.addView(line);
        final ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        FrameLayout center = new FrameLayout(a);
        LinearLayout column = Ui.col(a);
        // big title that shrinks into the header as you scroll (One UI / iOS)
        final TextView big = Ui.text(a, title, 34, Ui.TEXT, true);
        big.setLetterSpacing(-0.015f);
        // folded, one-handed: the big title sits a third of the way down, so the content starts within reach
        // of your thumb (One UI); it shrinks into the header as you scroll
        int reach = a.wide ? Ui.dp(4) : (int) (a.getResources().getDisplayMetrics().heightPixels * 0.17f);
        big.setPadding(Ui.dp(20), reach, Ui.dp(20), Ui.dp(6));
        column.addView(big);
        if (body instanceof LinearLayout) groupIntoCards((LinearLayout) body);
        if (body instanceof ViewGroup) Ui.stagger((ViewGroup) body, 10, 28, 140);
        body.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(16), Ui.dp(48));
        column.addView(body, Ui.lp(-1, -2));
        // unfolded: use more of the screen (but keep lines a comfortable length)
        int maxW = Math.min(Ui.dp(900), a.getResources().getDisplayMetrics().widthPixels - Ui.dp(48));
        center.addView(column, Ui.flp(a.wide ? maxW : -1, -2, Gravity.CENTER_HORIZONTAL));
        sv.addView(center);
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            public void onScrollChange(View v, int x, int y, int ox, int oy) {
                float f = Math.max(0f, Math.min(1f, (y - big.getPaddingTop() - Ui.dp(14)) / (float) Ui.dp(26)));
                t.setAlpha(f);
                line.setAlpha(f);
                big.setAlpha(1f - f);
                big.setTranslationY(y * 0.35f);
            }
        });
        p.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        a.pushOverlay(p);
        if (!quietPage) a.slideIn(p);
        return p;
    }

    void onOverlayClosed(View v) {
        a.assistant.overlayClosed(v);
        if (v == findWrap) {
            if (findWeb != null) { findWeb.clearMatches(); findWeb.setFindListener(null); }
            findWrap = null;
            findWeb = null;
        }
        if (v == categoryView) { categoryView = null; openCategory = null; }
        if (v.getTag() instanceof Object[] && ((Object[]) v.getTag()).length == 2 && "ext".equals(((Object[]) v.getTag())[0])) {
            a.extRt.closePage((WebView) ((Object[]) v.getTag())[1]);
            return;
        }
        if (v == drawerOverlay) { drawerOverlay = null; drawerHolder = null; }
        if (v == readerOverlay) { stopListening(); readerOverlay = null; if (readerWeb != null) { readerWeb.destroy(); readerWeb = null; } }
        if (v.getTag() instanceof WebView) {
            WebView w = (WebView) v.getTag();
            // a Peek that was not promoted to a tab
            String id = null;
            for (java.util.Map.Entry<String, WebView> e : a.webviews.entrySet()) if (e.getValue() == w) id = e.getKey();
            if (id != null && a.store.findTab(id) == null) a.destroyWebView(id);
        }
    }

    void shutdown() {
        if (tts != null) tts.shutdown();
        a.ui.removeCallbacks(ttPoll);
    }

    // ------------------------------------------------------------------ bars

    private View shieldButton() {
        LinearLayout c = Ui.row(a);
        c.setPadding(Ui.dp(10), 0, Ui.dp(8), 0);
        c.setBackground(Ui.ripple(null));
        c.addView(Ui.icon(a, R.drawable.ic_shield, a.accent(), 18));
        shieldCount = Ui.text(a, "", 12.5f, a.accent(), true);
        shieldCount.setPadding(Ui.dp(4), 0, 0, 0);
        c.addView(shieldCount);
        c.setContentDescription("Shield for this site");
        click(c, new Runnable() { public void run() { shieldSheet(); } });
        shieldChip = c;
        return c;
    }

    private ImageButton pillReload;
    private long lastPillTap;
    private Ring readRing;

    /** A tiny ring that fills as you read down the page (shown in the small capsule while scrolling). */
    static final class Ring extends View {
        private final android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF box = new android.graphics.RectF();
        float f;
        int color = 0xFF0A84FF;
        Ring(android.content.Context c) { super(c); pt.setStyle(android.graphics.Paint.Style.STROKE); pt.setStrokeCap(android.graphics.Paint.Cap.ROUND); }
        void set(float v, int col) { if (Math.abs(v - f) < 0.004f && col == color) return; f = v; color = col; invalidate(); }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float sw = Ui.dp(2.2f), r = Math.min(getWidth(), getHeight()) / 2f - sw;
            box.set(getWidth() / 2f - r, getHeight() / 2f - r, getWidth() / 2f + r, getHeight() / 2f + r);
            pt.setStrokeWidth(sw);
            pt.setColor(Ui.alpha(Ui.FG, 0.18f));
            c.drawOval(box, pt);
            pt.setColor(color);
            c.drawArc(box, -90, 360 * f, false, pt);
        }
    }

    /**
     * Safari's address field: the page menu on the left, the site in the middle, reload (or a smart button,
     * like Reader, when the page has one) on the right. Tap to search, swipe sideways to switch tabs.
     */
    private View urlPill() {
        LinearLayout p = Ui.row(a);
        p.setPadding(Ui.dp(2), 0, Ui.dp(2), 0);
        p.setBackground(Styles.pill(false));
        urlPillView = p;
        shieldChip = null;
        shieldCount = null;
        ImageButton pm = Ui.iconButton(a, R.drawable.ic_page, Ui.TEXT, 0, 40, "Page menu");
        pm.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        click(pm, new Runnable() { public void run() { menuSheet(); } });
        p.addView(pm, Ui.lp(Ui.dp(40), Ui.dp(40)));
        urlText = Ui.single(Ui.text(a, "", 15.5f, Ui.TEXT, false));
        urlText.setGravity(Gravity.CENTER);
        p.addView(urlText, new LinearLayout.LayoutParams(0, -2, 1f));
        readRing = new Ring(a);
        readRing.setVisibility(View.GONE);
        p.addView(readRing, Ui.margins(Ui.lp(Ui.dp(14), Ui.dp(14)), 6, 0, 8, 0));
        loadOrb = null;
        if (Ui.style == Ui.LIQUID) {
            loadOrb = new Ui.Orb(a);
            loadOrb.setVisibility(loading ? View.VISIBLE : View.GONE);
            p.addView(loadOrb, 1, Ui.lp(Ui.dp(22), Ui.dp(22)));
        }
        pillMini = Ui.single(Ui.text(a, "", 13, Ui.TEXT, false));
        pillMini.setMaxWidth(Ui.dp(220));
        pillMini.setVisibility(View.GONE);
        p.addView(pillMini, Ui.lp(-2, -2));
        pillMini.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { addressMenu(); return true; } });
        pillMini.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { setBarCollapsed(false); } });
        smartBox = Ui.row(a);
        p.addView(smartBox);
        final ImageButton rel = Ui.iconButton(a, R.drawable.ic_refresh, Ui.TEXT, 0, 40, "Reload");
        rel.setPadding(Ui.dp(11), Ui.dp(11), Ui.dp(11), Ui.dp(11));
        click(rel, new Runnable() { public void run() { WebView w = a.currentWebView(); if (w == null) return; if (loading) w.stopLoading(); else w.reload(); } });
        p.addView(rel, Ui.lp(Ui.dp(40), Ui.dp(40)));
        reloadBtn = rel;
        pillReload = rel;
        longClick(rel, new Runnable() { public void run() { reloadMenu(); } });
        setSmart(lastSmart);
        final GestureDetector gd = a.swipeDetector(new Runnable() {
            public void run() {
                long now = System.currentTimeMillis();
                if (now - lastPillTap < 350) {      // double-tap the address: back to the top of the page
                    lastPillTap = 0;
                    WebView w = a.currentWebView();
                    if (w != null) w.evaluateJavascript("window.scrollTo({top:0,behavior:'smooth'})", null);
                    setBarCollapsed(false);
                    return;
                }
                lastPillTap = now;
                if (barCollapsed) setBarCollapsed(false); else commandBar(editableUrl());
            }
        });
        gd.setIsLongpressEnabled(true);
        final GestureDetector hold = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            public boolean onDown(MotionEvent e) { return true; }
            public void onLongPress(MotionEvent e) { urlText.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); addressMenu(); }
        });
        urlText.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) { hold.onTouchEvent(e); return gd.onTouchEvent(e); }
        });
        p.setContentDescription("Address bar. Tap to search, swipe to switch tabs, hold for copy and paste");
        return p;
    }

    /** (47) Hold the address bar: the things you'd want from it without opening search. */
    void addressMenu() {
        final Store.Tab t = a.currentTab();
        final boolean onPage = t != null && !Store.HOME.equals(t.url);
        final String clip = a.feat.copiedLink() != null ? a.feat.copiedLink() : a.feat.copiedText();
        final List<String> names = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        if (onPage) { names.add("Copy link"); acts.add(new Runnable() { public void run() { a.copy(t.url); flash("Link copied"); } }); }
        if (onPage) { names.add("Copy title and link"); acts.add(new Runnable() { public void run() { a.copy(Ui.prettyName(t.title, t.url) + "\n" + t.url); flash("Copied"); } }); }
        if (clip != null) { names.add("Paste and go: " + (clip.length() > 34 ? clip.substring(0, 34) + "…" : clip)); acts.add(new Runnable() { public void run() { a.go(clip); } }); }
        if (onPage) { names.add("Edit address"); acts.add(new Runnable() { public void run() { commandBar(t.url + " "); } }); }
        if (onPage) { names.add("Share"); acts.add(new Runnable() { public void run() { a.share(t.url, t.title); } }); }
        if (names.isEmpty()) { commandBar(""); return; }
        choose(onPage ? Ui.host(t.url) : "Address", names.toArray(new String[0]), new ChoiceHandler() { public void pick(int w) { acts.get(w).run(); } });
    }

    /** Hold reload (like Safari): reload without content blockers just this once, or skip the cache. */
    void reloadMenu() {
        final WebView w = a.currentWebView();
        final Store.Tab t = a.currentTab();
        if (w == null || t == null || Store.HOME.equals(t.url)) return;
        final String host = Ui.host(t.url);
        boolean off = a.store.shieldAllow.contains(host);
        final boolean desk = a.desktopTabs.contains(t.id);
        choose("Reload", new String[]{off ? "Reload" : "Reload without Shield (just this time)", "Reload from the network (skip cache)", desk ? "Reload as mobile site" : "Reload as desktop site"}, new ChoiceHandler() {
            public void pick(int k) {
                if (k == 0) { a.oneShotAllow(host); w.reload(); }
                else if (k == 1) { w.clearCache(false); w.reload(); flash("Reloaded fresh"); }
                else a.setDesktop(t, !desk);
            }
        });
    }

    /** Folded, a smart button (Reader, Translate…) takes reload's place, so the bar never gets crowded. */
    private void fitPill() {
        if (pillReload == null || barCollapsed) return;
        boolean smart = smartBox != null && smartBox.getChildCount() > 0;
        pillReload.setVisibility(!a.wide && smart ? View.GONE : View.VISIBLE);
    }

    /** Square showing how many tabs are open in this Space; opens the sidebar. */
    private int lastTabCount = -1;
    private long lastTabsTap;

    private View tabsButton() {
        final FrameLayout f = new FrameLayout(a);
        f.setBackground(Ui.ripple(null));
        int count = a.store.space().tabs.size();
        TextView n = Ui.text(a, count > 99 ? "99+" : String.valueOf(count), count > 99 ? 8.5f : count > 9 ? 10.5f : 12, Ui.TEXT, true);
        n.setGravity(Gravity.CENTER);
        if (lastTabCount >= 0 && count != lastTabCount) {
            // the count pops when tabs are added or closed
            n.setScaleX(count > lastTabCount ? 1.35f : 0.7f);
            n.setScaleY(count > lastTabCount ? 1.35f : 0.7f);
            n.animate().scaleX(1f).scaleY(1f).setDuration(Ui.d(420)).setInterpolator(Ui.bouncy()).start();
        }
        lastTabCount = count;
        n.setBackground(Styles.tabsFrame());
        f.addView(n, Ui.flp(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
        f.setContentDescription("Tabs and Spaces. Long-press for a new tab");
        click(f, new Runnable() {
            public void run() {
                long now = System.currentTimeMillis();
                if (now - lastTabsTap < 300) { lastTabsTap = 0; a.removeTopOverlayIfOverview(); a.previousTab(); return; }   // double-tap: previous tab
                lastTabsTap = now;
                if (a.store.tabsGrid) a.feat.tabOverview(); else openDrawer();
            }
        });
        longClick(f, new Runnable() { public void run() { newTabMenu(); } }); // new tab, private tab, paste and go…
        // flick down on the tabs button to close the tab you're on (Undo appears)
        final GestureDetector flick = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2.getY() - e1.getY() < Ui.dp(28) || Math.abs(vy) < Math.abs(vx)) return false;
                Store.Tab cur = a.currentTab();
                if (cur != null) { f.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM); a.closeTab(cur); }
                return true;
            }
        });
        f.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) { return flick.onTouchEvent(e) && e.getActionMasked() == MotionEvent.ACTION_UP; }
        });
        return f;
    }

    String editableUrl() {
        String u = a.currentUrl();
        if (Store.HOME.equals(u)) return "";
        String term = searchTerm(u);
        return term != null ? term + " " : u;
    }

    /** The words you searched for, when this is a search results page (else null). */
    static String searchTerm(String u) {
        try {
            android.net.Uri x = android.net.Uri.parse(u);
            String h = x.getHost() == null ? "" : x.getHost();
            if (!h.matches(".*(google\\.|bing\\.com|duckduckgo\\.com|ecosia\\.org|search\\.brave\\.com|startpage\\.com|kagi\\.com|qwant\\.com)$")) return null;
            if (!(x.getPath() == null || x.getPath().equals("/") || x.getPath().startsWith("/search"))) return null;
            String t = x.getQueryParameter("q");
            if (t == null) t = x.getQueryParameter("query");
            return t == null || t.trim().isEmpty() ? null : t.trim();
        } catch (Exception e) { return null; }
    }

    private LinearLayout liquidBar;
    private View urlPillView;
    private TextView pillMini;
    private TextView collapsedLabel;
    boolean barCollapsed;
    private int scrollAcc;

    /** True when the bottom toolbar (folded) already has an address bar. */
    boolean barHasSearch() { return !a.wide && (!"sidebar".equals(a.store.searchPos) || foldedSearch()); }

    /** On large screens with search in the sidebar, the top bar shows the page title instead of a second search box. */
    boolean searchInDockedSidebar() {
        // with the toolbar at the bottom, the search bar lives in the toolbar (within thumb reach) instead
        return a.wide && a.store.sidebarDocked && "sidebar".equals(a.store.searchPos) && !a.isTabletop() && !a.wideBarBottom();
    }

    private TextView pageTitle;
    private final java.util.List<View> navBack = new ArrayList<>(), navFwd = new ArrayList<>();

    /** The folded toolbar always has the search bar now. */
    boolean foldedSearch() { return true; }

    View bottomBar() {
        final FrameLayout wrap = new FrameLayout(a);
        wrap.setClipChildren(false);
        wrap.setClipToPadding(false);
        final LinearLayout bar = new Gestures.SwipeBar(a, new Gestures.BarSwipe() {
            public void horizontal(int dir) { a.swipeTab(dir); }
            public void up() { a.feat.tabOverview(); }
            public void down() { setBarCollapsed(true); }
        });
        bar.setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
        bar.setBackground(Ui.glassTint(30, Ui.dark ? 0.78f : 0.72f, a.accent()));
        bar.setElevation(Ui.dp(14));
        liquidBar = bar;
        barCollapsed = false;
        collapsedLabel = Ui.single(Ui.text(a, "", 13, Ui.TEXT, true));
        collapsedLabel.setPadding(Ui.dp(18), 0, Ui.dp(18), 0);
        collapsedLabel.setVisibility(View.GONE);
        // Safari (iOS 26): back · address field · tabs. Forward, share, bookmarks and the rest live in the page
        // menu (the icon at the left of the address field); swipe the bar sideways for other tabs, up for all tabs.
        pillReload = null;
        reloadBtn = null;
        navBack.clear(); navFwd.clear();
        // your buttons, in your order (Settings › Toolbar & gestures › Toolbar); folded and unfolded can differ
        List<String> ids = barItems(a.wide);
        int extra = 0;
        for (String id : ids) if (!"address".equals(id)) extra++;
        int sz = extra <= 2 ? 48 : extra <= 4 ? 44 : 40;
        for (String id : ids) {
            if ("address".equals(id)) { bar.addView(urlPill(), Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(44), 1f), 2, 0, 2, 0)); continue; }
            View b = barButton(id, sz, Ui.TEXT);
            if (b != null) bar.addView(b, Ui.lp(Ui.dp(sz), Ui.dp(48)));
        }
        wrap.addView(bar, Ui.flp(-1, Ui.dp(58), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        chromeView = wrap;
        return wrap;
    }

    /** The toolbar that's on screen now (bottom bar, top bar or side column), for Zen view. */
    View chromeView;
    View liquidBarView() { return chromeView != null && chromeView.getParent() != null ? chromeView : null; }

    /**
     * iPhone Duo landscape: a slim column of controls on the right edge. The site icon at the top opens search,
     * then back, forward, reload, tabs, new tab and the page menu, all in reach of your right thumb.
     */
    View sideToolbar() {
        LinearLayout col = Ui.col(a);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        col.setBackground(Ui.round(Ui.dark ? 0xFF1C1C1E : 0xFFFFFFFF, 26));
        col.setElevation(Ui.dp(6));
        liquidBar = null;
        urlPillView = null;
        pillReload = null;
        pageTitle = null;
        shieldCount = null;
        // the current site: tap to search (the address field lives in the search card here)
        Store.Tab t = a.currentTab();
        FrameLayout site = new FrameLayout(a);
        site.setBackground(Ui.ripple(Ui.round(Ui.dark ? 0xFF2C2C2E : 0xFFE9E9EB, 14)));
        if (t == null || Store.HOME.equals(t.url)) site.addView(Ui.icon(a, R.drawable.ic_search, Ui.TEXT2, 20), Ui.flp(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
        else site.addView(favicon(t.url, Ui.prettyName(t.title, t.url), 22), Ui.flp(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
        site.setContentDescription("Search or enter website");
        click(site, new Runnable() { public void run() { commandBar(editableUrl()); } });
        col.addView(site, Ui.margins(Ui.lp(Ui.dp(46), Ui.dp(46)), 0, 0, 0, 6));
        urlText = Ui.single(Ui.text(a, "", 9.5f, Ui.MUTED, false));
        urlText.setGravity(Gravity.CENTER);
        urlText.setMaxWidth(Ui.dp(56));
        col.addView(urlText, Ui.margins(Ui.lp(-1, -2), 2, 0, 2, 0));
        col.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
        ImageButton back = Ui.iconButton(a, R.drawable.ic_back, a.accent(), 0, 46, "Back");
        click(back, new Runnable() { public void run() { a.toolbarBack(); } });
        longClick(back, new Runnable() { public void run() { historyMenu(true); } });
        ImageButton fwd = Ui.iconButton(a, R.drawable.ic_forward, a.accent(), 0, 46, "Forward");
        click(fwd, new Runnable() { public void run() { WebView w = a.currentWebView(); if (w != null && w.canGoForward()) w.goForward(); } });
        longClick(fwd, new Runnable() { public void run() { historyMenu(false); } });
        navBack.clear(); navFwd.clear(); navBack.add(back); navFwd.add(fwd);
        final ImageButton rel = Ui.iconButton(a, R.drawable.ic_refresh, a.accent(), 0, 46, "Reload");
        click(rel, new Runnable() { public void run() { WebView w = a.currentWebView(); if (w == null) return; if (loading) w.stopLoading(); else w.reload(); } });
        reloadBtn = rel;
        smartBox = Ui.col(a);
        col.addView(smartBox);
        setSmart(lastSmart);
        col.addView(back);
        col.addView(fwd);
        col.addView(rel);
        col.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
        col.addView(tabsButton(), Ui.lp(Ui.dp(46), Ui.dp(46)));
        ImageButton plus = Ui.iconButton(a, R.drawable.ic_plus, a.accent(), 0, 46, "New tab");
        click(plus, new Runnable() { public void run() { a.newTab(); } });
        longClick(plus, new Runnable() { public void run() { newTabMenu(); } });
        col.addView(plus);
        ImageButton pm = Ui.iconButton(a, R.drawable.ic_page, a.accent(), 0, 46, "Page menu");
        click(pm, new Runnable() { public void run() { menuSheet(); } });
        col.addView(pm);
        chromeView = col;
        return col;
    }

    /** Scrolling down melts the bar into a small capsule; scrolling up brings it back. */
    void onPageScroll(WebView w, int y, int dy) {
        if (w == a.currentWebView()) a.more.onScroll(w, y, dy);
        if (readRing != null && w == a.currentWebView() && w instanceof Gestures.NavWebView) {
            readRing.set(((Gestures.NavWebView) w).readFraction(), a.accent());
            readRing.setVisibility(barCollapsed && ((Gestures.NavWebView) w).scrollsFar() ? View.VISIBLE : View.GONE);
        }
        if (liquidBar == null || w != a.currentWebView() || a.wide) return;
        if (y < Ui.dp(48)) { scrollAcc = 0; setBarCollapsed(false); return; }
        // reached the end of the page: the toolbar comes back, like Safari, so the next step is in reach
        if (dy > 0 && !w.canScrollVertically(1)) { scrollAcc = 0; setBarCollapsed(false); return; }
        if ((dy > 0) != (scrollAcc > 0)) scrollAcc = 0;
        scrollAcc += dy;
        if (scrollAcc > Ui.dp(28)) setBarCollapsed(true);
        else if (scrollAcc < -Ui.dp(28)) setBarCollapsed(false);
    }

    private boolean typingInPage;

    /** Hides the floating toolbar while the keyboard is up for something on the page, and brings it back after. */
    void setTypingInPage(boolean on) {
        if (on == typingInPage || liquidBar == null || !(liquidBar.getParent() instanceof View)) return;
        typingInPage = on;
        final View bar = (View) liquidBar.getParent();
        if (on) bar.animate().alpha(0f).translationY(Ui.dp(30)).setDuration(Ui.d(160)).withEndAction(new Runnable() { public void run() { if (typingInPage) bar.setVisibility(View.INVISIBLE); } }).start();
        else { bar.setVisibility(View.VISIBLE); bar.animate().alpha(1f).translationY(0).setDuration(Ui.d(260)).setInterpolator(Ui.spring()).start(); }
    }

    void setBarCollapsed(boolean c) {
        if (liquidBar == null || c == barCollapsed || liquidBar.getParent() == null) return;
        barCollapsed = c;
        android.transition.TransitionSet t = new android.transition.TransitionSet()
                .addTransition(new android.transition.ChangeBounds())
                .addTransition(new android.transition.Fade())
                .setOrdering(android.transition.TransitionSet.ORDERING_TOGETHER)
                .setDuration(Ui.d(c ? 220 : 260))
                .setInterpolator(Ui.liquidEase());
        android.transition.TransitionManager.beginDelayedTransition((ViewGroup) liquidBar.getParent(), t);
        for (int i = 0; i < liquidBar.getChildCount(); i++) {
            View ch = liquidBar.getChildAt(i);
            if (ch == urlPillView || ch == collapsedLabel) continue;
            ch.setVisibility(c ? View.GONE : View.VISIBLE);
        }
        if (urlPillView == null) {
            Store.Tab t2 = a.currentTab();
            collapsedLabel.setText(t2 == null || Store.HOME.equals(t2.url) ? "Tern" : Ui.host(t2.url));
            collapsedLabel.setVisibility(c ? View.VISIBLE : View.GONE);
        } else {
            if (shieldChip != null) shieldChip.setVisibility(c ? View.GONE : View.VISIBLE);
            for (int i = 0; i < ((ViewGroup) urlPillView).getChildCount(); i++) {
                View ch = ((ViewGroup) urlPillView).getChildAt(i);
                if (ch != urlText && ch != pillMini && ch != readRing) ch.setVisibility(c || (ch == loadOrb && !loading) ? View.GONE : View.VISIBLE);
            }
            urlPillView.setBackground(c ? null : Ui.round(Ui.alpha(Ui.FG, Ui.dark ? 0.07f : 0.05f), 24));
            LinearLayout.LayoutParams pl = (LinearLayout.LayoutParams) urlPillView.getLayoutParams();
            pl.width = c ? -2 : 0;
            pl.weight = c ? 0 : 1f;
            pl.height = c ? -1 : Ui.dp(44);
            urlPillView.setPadding(c ? Ui.dp(16) : Ui.dp(4), 0, c ? Ui.dp(16) : Ui.dp(16), 0);
            urlPillView.setLayoutParams(pl);
            // The small capsule uses its own fresh label: reusing the big bar's label left the name drawn at its
            // old position (shifted right and clipped) after the shrink animation.
            urlText.setVisibility(c ? View.GONE : View.VISIBLE);
            if (c) {
                Store.Tab ct = a.currentTab();
                String u = ct == null ? "" : ct.url;
                pillMini.setText(Store.HOME.equals(u) ? "Tern" : (Ui.host(u).isEmpty() ? String.valueOf(urlText.getText()) : Ui.host(u)));
            }
            pillMini.setVisibility(c ? View.VISIBLE : View.GONE);
            if (readRing != null) {
                WebView cw = a.currentWebView();
                readRing.setVisibility(c && cw instanceof Gestures.NavWebView && ((Gestures.NavWebView) cw).scrollsFar() ? View.VISIBLE : View.GONE);
                if (c && cw instanceof Gestures.NavWebView) readRing.set(((Gestures.NavWebView) cw).readFraction(), a.accent());
            }
            final View pv = urlPillView;
            a.ui.postDelayed(new Runnable() { public void run() { pv.requestLayout(); } }, 300);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) liquidBar.getLayoutParams();
        lp.width = c ? -2 : -1;
        lp.height = Ui.dp(c ? 36 : 58);
        liquidBar.setLayoutParams(lp);
        liquidBar.setBackground(Ui.glassTint(c ? 18 : 30, Ui.dark ? 0.78f : 0.72f, a.accent()));
        if (!c) fitPill();
        a.updatePageInset();
    }

    View topBar() {
        LinearLayout bar = new Gestures.SwipeBar(a, new Gestures.BarSwipe() {
            public void horizontal(int dir) { a.swipeTab(dir); }
            public void up() { a.feat.tabOverview(); }
            public void down() { if (!a.wideBarBottom()) a.feat.tabOverview(); }
        });
        bar.setPadding(Ui.dp(8), Ui.dp(4), Ui.dp(8), Ui.dp(4));
        bar.setBackground(Ui.glassTint(28, Ui.dark ? 0.72f : 0.66f, a.accent()));
        bar.setElevation(Ui.dp(6));
        // iPad Safari by default (sidebar · back · forward · address · share · new tab · tabs); yours to change
        pillReload = null;
        reloadBtn = null;
        navBack.clear(); navFwd.clear();
        boolean addrDone = false;
        final List<String> topIds = barItems(true);
        for (String id : topIds) {
            if (!"address".equals(id)) {
                View b = barButton(id, 44, a.accent());
                if (b != null) bar.addView(b, Ui.lp(Ui.dp(44), Ui.dp(44)));
                continue;
            }
            addrDone = true;
            if (searchInDockedSidebar()) {
                pageTitle = Ui.single(Ui.text(a, "", 14, Ui.TEXT2, true));
                pageTitle.setGravity(Gravity.CENTER);
                click(pageTitle, new Runnable() { public void run() { commandBar(editableUrl()); } });
                bar.addView(pageTitle, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(44), 1f), 8, 0, 8, 0));
                smartBox = Ui.row(a);
                bar.addView(smartBox);
                setSmart(lastSmart);
                // the search lives in the sidebar here, so reload and the page menu sit beside the title
                if (!topIds.contains("reload")) { View r = barButton("reload", 44, a.accent()); bar.addView(r, Ui.lp(Ui.dp(44), Ui.dp(44))); }
                if (!topIds.contains("menu")) {
                    ImageButton pm = Ui.iconButton(a, R.drawable.ic_page, a.accent(), 0, 44, "Page menu");
                    click(pm, new Runnable() { public void run() { menuSheet(); } });
                    bar.addView(pm);
                }
                urlText = null;
                shieldCount = null;
                urlPillView = null;
            } else {
                pageTitle = null;
                // the field is centred, iPad-style, and never wider than it needs to be
                bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 0.15f));
                bar.addView(urlPill(), Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(40), 1f), 8, 0, 8, 0));
                bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 0.15f));
            }
        }
        if (!addrDone) pageTitle = null;
        chromeView = bar;
        return bar;
    }

    /** Drag the edge of the docked sidebar to resize it; double-tap to reset. */
    /** Shown at the left edge while the sidebar is hidden on a large screen: tap it, or drag it right, to bring the sidebar back. */
    View sidebarPeek() {
        final FrameLayout h = new FrameLayout(a);
        View grip = new View(a);
        grip.setBackground(Ui.round(Ui.alpha(a.accent(), 0.7f), 2));
        h.addView(grip, Ui.flp(Ui.dp(4), Ui.dp(48), Gravity.CENTER));
        h.setContentDescription("Show sidebar");
        h.setOnTouchListener(new View.OnTouchListener() {
            float x0;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: x0 = e.getRawX(); return true;
                    case MotionEvent.ACTION_MOVE:
                        if (e.getRawX() - x0 > Ui.dp(24)) { x0 = Float.MAX_VALUE; a.toggleSidebar(); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (x0 != Float.MAX_VALUE) a.toggleSidebar();
                        return true;
                }
                return true;
            }
        });
        return h;
    }

    View sidebarHandle(final View side) {
        final FrameLayout h = new FrameLayout(a);
        final View grip = new View(a);
        grip.setBackground(Ui.round(Ui.LINE2, 2));
        grip.setAlpha(0.6f);
        h.addView(grip, Ui.flp(Ui.dp(4), Ui.dp(40), Gravity.CENTER));
        h.setContentDescription("Drag to resize the sidebar");
        final GestureDetector dbl = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            public boolean onDoubleTap(MotionEvent e) {
                setRail(!railMode()); // double-tap the edge: compact icons-only sidebar, and back
                return true;
            }
        });
        h.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                dbl.onTouchEvent(e);
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        grip.setBackground(Ui.round(a.accent(), 2));
                        grip.setAlpha(1f);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int[] loc = new int[2];
                        side.getLocationOnScreen(loc);
                        int w = (int) (e.getRawX() - loc[0]);
                        if (railMode()) { if (w > Ui.dp(150)) setRail(false); return true; }
                        a.store.sidebarWidth = Math.round(w / Ui.density);
                        side.getLayoutParams().width = a.sidebarWidthPx();
                        side.setAlpha(w < Ui.dp(64) ? 0.4f : w < Ui.dp(150) ? 0.7f : 1f); // let go: icons only, or hidden right at the edge
                        side.requestLayout();
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        int[] loc = new int[2];
                        side.getLocationOnScreen(loc);
                        float dragged = e.getRawX() - loc[0];
                        boolean hide = !railMode() && e.getActionMasked() == MotionEvent.ACTION_UP && dragged < Ui.dp(64);
                        if (railMode()) return true;
                        if (!hide && e.getActionMasked() == MotionEvent.ACTION_UP && dragged < Ui.dp(150)) {
                            // like Safari: narrow it right down and it becomes icons only
                            a.store.sidebarWidth = 280;
                            side.setAlpha(1f);
                            setRail(true);
                            return true;
                        }
                        a.store.sidebarWidth = hide ? 280 : Math.round(a.sidebarWidthPx() / Ui.density);
                        grip.setBackground(Ui.round(Ui.LINE2, 2));
                        grip.setAlpha(0.6f);
                        side.setAlpha(1f);
                        if (hide) { side.getLayoutParams().width = a.sidebarWidthPx(); a.toggleSidebar(); }
                        return true;
                    }
                }
                return true;
            }
        });
        return h;
    }

    View splitHandle(final LinearLayout panes) {
        FrameLayout h = new FrameLayout(a);
        View grip = new View(a);
        grip.setBackground(Ui.round(Ui.DIM, 2));
        h.addView(grip, Ui.flp(Ui.dp(4), Ui.dp(48), Gravity.CENTER));
        h.setContentDescription("Drag to resize split view");
        h.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    int[] loc = new int[2];
                    panes.getLocationOnScreen(loc);
                    float r = (e.getRawX() - loc[0]) / Math.max(1f, panes.getWidth());
                    r = Math.max(0.25f, Math.min(0.75f, r));
                    a.store.splitRatio = r;
                    ((LinearLayout.LayoutParams) a.paneFrames[0].getLayoutParams()).weight = r;
                    ((LinearLayout.LayoutParams) a.paneFrames[1].getLayoutParams()).weight = 1f - r;
                    panes.requestLayout();
                }
                return true;
            }
        });
        return h;
    }

    /** Updates bar text, counters, sidebar and store chip after page or state changes. */
    void refresh() {
        Store.Tab t = a.currentTab();
        String url = t == null ? "" : t.url;
        Ext.Extension extPage = a.ext.forUrl(url);
        if (pillMini != null) pillMini.setText(Store.HOME.equals(url) ? "Tern" : (Ui.host(url).isEmpty() ? url : Ui.host(url)));
        boolean priv = a.store.space().isPrivate;
        boolean insecure = url != null && url.startsWith("http:");
        String term = url == null ? null : searchTerm(url);
        if (urlText != null) Ui.swapText(urlText, Store.HOME.equals(url) ? (priv ? "Private · Search or type URL" : "Search or type URL")
                : extPage != null ? extPage.name : term != null ? "🔍 " + term : (insecure ? "Not secure · " : "") + (Ui.host(url).isEmpty() ? url : Ui.host(url)));
        if (urlText != null) urlText.setTextColor(Store.HOME.equals(url) ? Ui.MUTED : insecure ? 0xFFFF453A : Ui.TEXT);
        if (urlPillView != null && urlPillView.getBackground() != null)
            urlPillView.setBackground(Styles.pill(priv));
        int[] s = t == null ? new int[3] : a.statsFor(t.id);
        boolean allowed = a.store.shieldAllow.contains(Ui.host(url)) || a.store.shieldLevel == 0;
        if (shieldCount != null) {
            int blockedHere = s[0] + s[1] + s[2];
            shieldCount.setText(allowed ? "off" : blockedHere == 0 ? "" : String.valueOf(blockedHere));
            shieldCount.setTextColor(allowed ? Ui.MUTED : a.accent());
        }
        // sidebar
        String sig = sidebarSignature();
        if (!sig.equals(sidebarSig)) {
            sidebarSig = sig;
            if (dockedSidebar != null && dockedSidebar.getParent() != null) fillSidebar(dockedSidebar, true);
            if (drawerHolder != null) fillSidebar(drawerHolder, false);
        }
        // home pages show live stats
        String hs = sig + "|" + (a.store.statAds + a.store.statTrackers) / 25;
        if (!hs.equals(homeSig)) {
            homeSig = hs;
            for (int i = 0; i < 2; i++) {
                FrameLayout f = a.paneFrames[i];
                if (f.getChildCount() == 1 && "home".equals(f.getChildAt(0).getTag())) {
                    Store.Tab ht = a.store.findTab(a.paneTab[i]);
                    if (ht != null) { f.removeAllViews(); f.addView(home(ht), new FrameLayout.LayoutParams(-1, -1)); }
                }
            }
        }
        updateStoreChip(url);
        // back / forward fade when there's nowhere to go
        WebView nw = a.currentWebView();
        MainActivity.Opener ro = navBack.isEmpty() ? null : a.returnOpener();
        Store.Tab ot = ro == null && !navBack.isEmpty() ? a.openerTab() : null;
        boolean cb = nw != null && (nw.canGoBack() || ro != null || ot != null), cf = nw != null && nw.canGoForward();
        String backTo = ro == null ? null : ro.label;
        for (View v : navBack) { v.setAlpha(cb ? 1f : 0.32f); v.setContentDescription(ro != null ? (backTo == null ? "Back to the app" : "Back to " + backTo) : ot != null ? "Back to " + Ui.prettyName(ot.title, ot.url) : cb ? "Back" : "Back (nothing to go back to)"); }
        for (View v : navFwd) v.setAlpha(cf ? 1f : 0.32f);
        if (pageTitle != null) pageTitle.setText(t == null || Store.HOME.equals(url) ? "New tab" : Ui.prettyName(t.title, t.url));
        if (ttTitle != null) {
            ttTitle.setText(t == null ? "" : Ui.prettyName(t.title, t.url));
            ttInfo.setText(allowed ? "Shield is off for this site" : "Shield blocked " + (s[0] + s[1]) + " ads and trackers here");
        }
    }

    private String sidebarSignature() {
        StringBuilder b = new StringBuilder();
        Store.Space s = a.store.space();
        b.append(a.store.currentSpace).append(s.name).append(s.color).append(a.store.searchPos).append(a.paneTab[0]).append(a.paneTab[1]);
        for (Store.Tab t : s.tabs) b.append(t.id).append(t.title).append(t.pinned).append(Ui.host(t.url)).append(a.favicons.containsKey(Ui.host(t.url))).append(a.mediaPlaying.get(t.id));
        b.append(railMode()).append(byTopic()).append(a.store.spaces.size());
        for (Store.Fav f : s.favs) b.append(f.url).append(a.favicons.containsKey(Ui.host(f.url)));
        for (Store.Space x : a.store.spaces) b.append(x.name).append(x.locked).append(a.unlocked.contains(x.id));
        return b.toString();
    }

    // ------------------------------------------------------------------ sidebar

    View sidebar(boolean docked) {
        LinearLayout l = Ui.col(a);
        if (docked) dockedSidebar = l;
        fillSidebar(l, docked);
        return l;
    }

    void openDrawer() {
        final FrameLayout wrap = new FrameLayout(a);
        View scrim = new View(a);
        scrim.setBackgroundColor(Ui.dark ? 0x99000000 : 0x59000000);
        wrap.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        scrim.setClickable(true);
        scrim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { a.removeOverlay(wrap); } });
        LinearLayout l = Ui.col(a);
        l.setClickable(true);
        drawerHolder = l;
        fillSidebar(l, false);
        int w = Math.min(Ui.dp(340), (int) (a.getResources().getDisplayMetrics().widthPixels * 0.86f));
        l.setElevation(Ui.dp(18));
        l.setClipToOutline(true);
        FrameLayout.LayoutParams dl = Ui.flp(w, -1, Gravity.START);
        dl.setMargins(Ui.dp(8), Ui.dp(8), 0, Ui.dp(8));
        wrap.addView(l, dl);
        l.setTranslationX(-w);
        l.animate().translationX(0).setDuration(Ui.d(440)).setInterpolator(Ui.iosEase()).start();
        drawerOverlay = wrap;
        a.pushOverlay(wrap);
    }

    private int sidebarBg() { return Ui.dark ? 0xFF0B0B0D : Ui.blend(Ui.BG, a.accent(), 0.05f); }

    private void closeDrawer() { if (drawerOverlay != null) a.removeOverlay(drawerOverlay); }

    boolean railMode() { return a.getSharedPreferences("ui", 0).getBoolean("sideRail", false); }

    void setRail(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("sideRail", on).apply(); a.layoutChrome(); }

    // ------------------------------------------------------------------ Safari-style sidebar (iOS 27.3 vertical tabs)

    /** Safari's sidebar colour: a calm grouped grey, not tinted. */
    static int safariBgColor() { return Ui.dark ? 0xFF1C1C1E : 0xFFF2F2F7; }

    private int safariBg() { return safariBgColor(); }

    private int safariSel() { return Ui.dark ? 0xFF3A3A3C : 0xFFFFFFFF; }

    private boolean collapsed(String key) { return a.getSharedPreferences("ui", 0).getBoolean("sideFold_" + key, false); }

    private void setCollapsed(String key, boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("sideFold_" + key, on).apply(); sidebarSig = ""; a.refreshChrome(); }

    boolean byTopic() { return a.getSharedPreferences("ui", 0).getBoolean("sideTopics", true); }

    /** Like Safari's Topics: tabs sorted into groups by what they are, worked out on the phone. */
    static String topicOf(Store.Tab t) {
        String h = Ui.host(t.url).toLowerCase(Locale.ROOT), x = (h + " " + t.url + " " + t.title).toLowerCase(Locale.ROOT);
        if (h.matches(".*(youtube|youtu\\.be|netflix|twitch|spotify|vimeo|disneyplus|primevideo|iplayer|soundcloud|music\\.apple|tv\\.apple|dailymotion|crunchyroll).*")) return "Watch & listen";
        if (h.matches(".*(facebook|instagram|twitter|x\\.com|reddit|tiktok|threads|linkedin|bsky|mastodon|whatsapp|discord|telegram|snapchat|pinterest|tumblr).*")) return "Social";
        if (h.matches(".*(amazon|ebay|argos|etsy|aliexpress|temu|currys|johnlewis|asos|zalando|ikea|tesco|sainsburys|asda|very\\.co|shein|bestbuy|walmart|vinted|depop|backmarket).*")
                || x.matches(".*(/buy/|/shop/|/cart|/checkout|/product/|\\bbuy now\\b|\\bbasket\\b|£\\d|\\$\\d|€\\d).*")) return "Shopping";
        if (h.matches(".*(bbc|guardian|cnn|reuters|skynews|news\\.|telegraph|independent|theverge|techcrunch|engadget|macrumors|9to5|tuttoandroid|arstechnica|wired|gsmarena|androidauthority|androidpolice|nytimes|ft\\.com|economist|bloomberg|apnews|corriere|repubblica|ansa|sammobile|appleinsider).*")) return "News";
        if (h.matches(".*(skysports|espn|premierleague|uefa|fifa|transfermarkt|goal\\.com|football|fotmob|sofascore|onefootball|nba|formula1|bbc\\.co\\.uk/sport).*") || x.contains("/sport")) return "Sport";
        if (h.matches(".*(github|gitlab|stackoverflow|stackexchange|developer\\.|docs\\.|notion|slack|figma|atlassian|jira|trello|claude\\.ai|chatgpt|openai|gemini\\.google|vercel|npmjs|pypi|android\\.com|apple\\.com/developer|medium|dev\\.to|kotlinlang|swift\\.org|outlook|mail\\.google|calendar\\.google|drive\\.google).*")) return "Work & code";
        if (h.matches(".*(booking|airbnb|expedia|skyscanner|trainline|tripadvisor|ryanair|easyjet|britishairways|nationalrail|tfl\\.gov|maps\\.|hotels\\.).*")) return "Travel";
        if (h.matches(".*(wikipedia|wiktionary|britannica|translate\\.|dictionary|merriam|imdb|fandom|quora|wikihow).*")) return "Reference";
        if (h.matches(".*(bbcgoodfood|allrecipes|recipe|deliveroo|ubereats|justeat|giallozafferano).*") || x.contains("recipe")) return "Food";
        return "Other";
    }

    /** Safari's section header: bold title, an optional count, and a chevron to fold it away. */
    private View safariHeader(final String title, String count, final String key, Runnable extra, String extraLabel) {
        final boolean fold = collapsed(key);
        LinearLayout h = Ui.row(a);
        h.setPadding(Ui.dp(8), Ui.dp(16), Ui.dp(2), Ui.dp(4));
        TextView t = Ui.text(a, title, 16, Ui.TEXT, true);
        h.addView(t);
        if (count != null) {
            TextView c = Ui.text(a, count, 14, Ui.MUTED, false);
            c.setPadding(Ui.dp(6), 0, 0, 0);
            h.addView(c);
        }
        h.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        if (extra != null) {
            TextView e = Ui.text(a, extraLabel, 13, a.accent(), false);
            e.setPadding(Ui.dp(10), Ui.dp(6), Ui.dp(6), Ui.dp(6));
            click(e, extra);
            h.addView(e);
        }
        ImageView chev = Ui.icon(a, R.drawable.ic_forward, a.accent(), 16);
        chev.setRotation(fold ? 0 : 90);
        FrameLayout cf = new FrameLayout(a);
        cf.addView(chev, Ui.flp(Ui.dp(16), Ui.dp(16), Gravity.CENTER));
        h.addView(cf, Ui.lp(Ui.dp(32), Ui.dp(28)));
        h.setContentDescription(title + (fold ? ", folded. Tap to show" : ". Tap to fold"));
        click(h, new Runnable() { public void run() { setCollapsed(key, !fold); } });
        return h;
    }

    /** Compact sidebar: like Safari's default vertical tabs, just site icons. Drag the edge out to show titles. */
    private void fillRail(final LinearLayout l) {
        final Store.Space s = a.store.space();
        l.setPadding(Ui.dp(6), Ui.dp(10), Ui.dp(6), Ui.dp(8));
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        // just your tabs: new tab is on the toolbar, and long-pressing the toolbar's sidebar button shows titles
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = Ui.col(a);
        // tabs sit at the bottom of the sidebar, within reach of your thumb
        col.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sv.setFillViewport(true);
        boolean pinnedAny = false;
        for (int pass = 0; pass < 2; pass++) {
            for (final Store.Tab t : s.tabs) {
                if (t.pinned != (pass == 0)) continue;
                if (pass == 0) pinnedAny = true;
                if (pass == 1 && pinnedAny) {
                    View d = new View(a);
                    d.setBackgroundColor(Ui.DIVIDER);
                    col.addView(d, Ui.margins(Ui.lp(Ui.dp(28), Math.max(1, Ui.dp(1))), 0, 6, 0, 6));
                    pinnedAny = false;
                }
                col.addView(railTile(t), Ui.margins(Ui.lp(Ui.dp(44), Ui.dp(44)), 0, 3, 0, 3));
            }
        }
        sv.addView(col);
        final ScrollView fsv = sv;
        sv.post(new Runnable() { public void run() { fsv.fullScroll(View.FOCUS_DOWN); } });
        // only tabs here: switch Space from the tabs button (hold it) or the tab overview; Settings is in the page menu
        l.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    /** Tells you once how to close tabs now that they have no × button. */
    private void closeHint() {
        android.content.SharedPreferences sp = a.getSharedPreferences("ui", 0);
        if (sp.getBoolean("hintDragClose", false)) return;
        sp.edit().putBoolean("hintDragClose", true).apply();
        a.ui.postDelayed(new Runnable() { public void run() { flash("Tip: drag a tab sideways to close it"); } }, 900);
    }

    private View railTile(final Store.Tab t) {
        boolean active = t.id.equals(a.paneTab[0]) || (a.splitActive() && t.id.equals(a.paneTab[1]));
        FrameLayout cell = new FrameLayout(a);
        cell.setBackground(Ui.ripple(active ? Ui.roundStroke(safariSel(), 12, a.accent(), 2f) : Ui.round(Ui.alpha(Ui.FG, Ui.dark ? 0.06f : 0.045f), 12)));
        cell.setElevation(active ? Ui.dp(1) : 0);
        boolean home = Store.HOME.equals(t.url);
        if (home) cell.addView(Ui.icon(a, R.drawable.ic_plus, Ui.MUTED, 18), Ui.flp(Ui.dp(18), Ui.dp(18), Gravity.CENTER));
        else cell.addView(favicon(t.url, Ui.prettyName(t.title, t.url), 22), Ui.flp(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
        if (Boolean.TRUE.equals(a.mediaPlaying.get(t.id))) cell.addView(dot(a.accent(), 8), Ui.flp(Ui.dp(8), Ui.dp(8), Gravity.TOP | Gravity.END));
        cell.setContentDescription((home ? "New tab" : Ui.prettyName(t.title, t.url)) + (active ? ", current tab" : "") + ". Drag sideways to close, hold for options");
        click(cell, new Runnable() { public void run() { a.selectTab(t); } });
        longClick(cell, new Runnable() { public void run() { tabMenu(t); } });
        Gestures.swipeAway(cell, new Runnable() { public void run() { a.closeTab(t); } });
        return cell;
    }

    /** A Space shown like a Safari tab group: a little rounded square in its colour (a lock when locked). */
    private View spaceIcon(Store.Space x, int sizeDp) {
        boolean isLocked = x.locked && !a.unlocked.contains(x.id);
        int col = Ui.accent(x.color);
        if (isLocked) return Ui.icon(a, R.drawable.ic_lock, col, sizeDp);
        View v = new View(a);
        v.setBackground(Ui.roundStroke(Ui.alpha(col, 0.25f), 4, col, 1.6f));
        v.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(sizeDp), Ui.dp(sizeDp)));
        return v;
    }

    private void fillSidebar(final LinearLayout l, final boolean docked) {
        l.removeAllViews();
        final Store.Space s = a.store.space();
        if (docked) { l.setBackground(null); l.setElevation(0); }
        else l.setBackground(Ui.round(safariBg(), 30 * Ui.cornerScale));
        if (docked) closeHint();
        if (docked && railMode()) { fillRail(l); return; }
        l.setGravity(Gravity.NO_GRAVITY);
        l.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(12), Ui.dp(6));

        // docked: no buttons here, just your tabs (new tab and the sidebar switch are on the toolbar).
        // The phone drawer keeps a close button and new tab.
        LinearLayout bar = Ui.row(a);
        if (docked) {
            bar.setVisibility(View.GONE);
        } else {
            ImageButton close = Ui.iconButton(a, R.drawable.ic_sidebar, a.accent(), 0, 44, "Close sidebar");
            click(close, new Runnable() { public void run() { closeDrawer(); } });
            bar.addView(close);
        }
        bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        ImageButton plus = Ui.iconButton(a, R.drawable.ic_plus, a.accent(), 0, 44, "New tab");
        click(plus, new Runnable() { public void run() { closeDrawer(); a.newTab(); } });
        longClick(plus, new Runnable() { public void run() { newTabMenu(); } });
        bar.addView(plus);
        l.addView(bar, Ui.lp(-1, -2));

        // large title: the Space you're in (tap for options, swipe for the next Space)
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(8), 0, 0, Ui.dp(4));
        TextView name = Ui.single(Ui.text(a, s.name, 26, Ui.TEXT, true));
        name.setLetterSpacing(-0.01f);
        head.addView(name, new LinearLayout.LayoutParams(-2, -2));
        ImageView down = Ui.icon(a, R.drawable.ic_forward, Ui.MUTED, 14);
        down.setRotation(90);
        FrameLayout df = new FrameLayout(a);
        df.addView(down, Ui.flp(Ui.dp(14), Ui.dp(14), Gravity.CENTER));
        head.addView(df, Ui.lp(Ui.dp(26), Ui.dp(26)));
        final GestureDetector spaceSwipe = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            public boolean onDown(MotionEvent e) { return true; }
            public boolean onSingleTapUp(MotionEvent e) { spaceMenu(s); return true; }
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || Math.abs(e2.getX() - e1.getX()) < Ui.dp(40) || Math.abs(vx) < Math.abs(vy)) return false;
                int n = a.store.spaces.size();
                if (n < 2) return false;
                int next = (a.store.currentSpace + (vx < 0 ? 1 : -1) + n) % n;
                a.switchSpace(next);
                flash(a.store.spaces.get(next).name);
                return true;
            }
        });
        head.setOnTouchListener(new View.OnTouchListener() { public boolean onTouch(View v, MotionEvent e) { return spaceSwipe.onTouchEvent(e); } });
        head.setContentDescription(s.name + ". Tap for Space options, swipe for the next Space");
        l.addView(head, Ui.lp(-1, -2));

        // iOS search field
        if (docked ? searchInDockedSidebar() : !barHasSearch()) {
            LinearLayout sp = Ui.row(a);
            sp.setPadding(Ui.dp(2), 0, Ui.dp(12), 0);
            sp.setBackground(Ui.round(Ui.dark ? 0xFF2C2C2E : 0xFFE3E3E8, 12));
            sp.addView(shieldButton(), Ui.lp(-2, -1));
            Store.Tab ctab = a.currentTab();
            boolean onHome = ctab == null || Store.HOME.equals(ctab.url);
            TextView st = Ui.single(Ui.text(a, onHome ? "Search or enter website" : Ui.host(ctab.url), 15, onHome ? Ui.MUTED : Ui.TEXT, false));
            sp.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));
            click(st, new Runnable() { public void run() { closeDrawer(); commandBar(editableUrl()); } });
            l.addView(sp, Ui.margins(Ui.lp(-1, Ui.dp(40)), 0, 4, 0, 4));
        }

        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = Ui.col(a);
        body.setPadding(0, 0, 0, Ui.dp(12));
        sv.addView(body);
        l.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // pinned: favourites and pinned tabs as tiles at the top, like Safari's pinned tabs
        List<Store.Tab> pinned = new ArrayList<>(), open = new ArrayList<>();
        for (Store.Tab t : s.tabs) (t.pinned ? pinned : open).add(t);
        int tiles = s.favs.size() + pinned.size();
        if (tiles > 0) {
            LinearLayout grid = Ui.col(a);
            grid.setPadding(0, Ui.dp(8), 0, Ui.dp(2));
            LinearLayout rowL = null;
            for (int i = 0; i < tiles; i++) {
                if (i % 4 == 0) { rowL = Ui.row(a); grid.addView(rowL, Ui.margins(Ui.lp(-1, Ui.dp(52)), 0, i == 0 ? 0 : 6, 0, 0)); }
                FrameLayout cell = new FrameLayout(a);
                if (i < s.favs.size()) {
                    final Store.Fav f = s.favs.get(i);
                    cell.setBackground(Ui.ripple(Ui.round(safariSel(), 14)));
                    cell.addView(favIcon(f, 24), Ui.flp(Ui.dp(26), Ui.dp(26), Gravity.CENTER));
                    cell.setContentDescription(f.title);
                    click(cell, new Runnable() { public void run() { closeDrawer(); openFav(f); } });
                    longClick(cell, new Runnable() { public void run() { favMenu(s, f); } });
                } else {
                    final Store.Tab t = pinned.get(i - s.favs.size());
                    boolean active = t.id.equals(a.paneTab[0]) || (a.splitActive() && t.id.equals(a.paneTab[1]));
                    cell.setBackground(Ui.ripple(active ? Ui.roundStroke(safariSel(), 14, a.accent(), 2f) : Ui.round(safariSel(), 14)));
                    cell.addView(favicon(t.url, Ui.prettyName(t.title, t.url), 24), Ui.flp(Ui.dp(26), Ui.dp(26), Gravity.CENTER));
                    if (Boolean.TRUE.equals(a.mediaPlaying.get(t.id))) cell.addView(dot(a.accent(), 8), Ui.flp(Ui.dp(8), Ui.dp(8), Gravity.TOP | Gravity.END));
                    cell.setContentDescription("Pinned: " + Ui.prettyName(t.title, t.url));
                    click(cell, new Runnable() { public void run() { closeDrawer(); a.selectTab(t); } });
                    longClick(cell, new Runnable() { public void run() { tabMenu(t); } });
                }
                rowL.addView(cell, Ui.margins(new LinearLayout.LayoutParams(0, -1, 1f), i % 4 == 0 ? 0 : 3, 0, i % 4 == 3 ? 0 : 3, 0));
            }
            if (rowL != null) for (int k = tiles % 4; k != 0 && k < 4; k++)
                rowL.addView(new View(a), Ui.margins(new LinearLayout.LayoutParams(0, -1, 1f), 3, 0, 0, 0));
            body.addView(grid);
        }

        // tabs: grouped by Topic when they cover more than one, otherwise one list
        java.util.LinkedHashMap<String, List<Store.Tab>> topics = new java.util.LinkedHashMap<>();
        if (byTopic()) {
            String[] order = {"Shopping", "News", "Social", "Watch & listen", "Sport", "Work & code", "Travel", "Reference", "Food", "Other"};
            for (String o : order) topics.put(o, new ArrayList<Store.Tab>());
            for (Store.Tab t : open) if (!Store.HOME.equals(t.url)) topics.get(topicOf(t)).add(t);
            java.util.Iterator<Map.Entry<String, List<Store.Tab>>> it = topics.entrySet().iterator();
            while (it.hasNext()) if (it.next().getValue().isEmpty()) it.remove();
        }
        final List<Store.Tab> newTabs = new ArrayList<>();
        for (Store.Tab t : open) if (Store.HOME.equals(t.url)) newTabs.add(t);
        if (topics.size() >= 2) {
            body.addView(safariHeader("Tabs", String.valueOf(open.size()), "tabs", new Runnable() { public void run() { tabsMenu(s); } }, "Edit"));
            if (!collapsed("tabs")) {
                for (Store.Tab t : newTabs) body.addView(tabRow(t, docked));
                for (Map.Entry<String, List<Store.Tab>> e : topics.entrySet()) {
                    final String key = "topic_" + e.getKey();
                    final boolean fold = collapsed(key);
                    LinearLayout th = Ui.row(a);
                    th.setPadding(Ui.dp(8), Ui.dp(10), Ui.dp(2), Ui.dp(2));
                    th.addView(Ui.text(a, e.getKey().toUpperCase(Locale.ROOT), 11.5f, Ui.MUTED, true));
                    TextView n = Ui.text(a, "  " + e.getValue().size(), 11.5f, Ui.MUTED, false);
                    th.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
                    ImageView chev = Ui.icon(a, R.drawable.ic_forward, Ui.MUTED, 12);
                    chev.setRotation(fold ? 0 : 90);
                    FrameLayout cf = new FrameLayout(a);
                    cf.addView(chev, Ui.flp(Ui.dp(12), Ui.dp(12), Gravity.CENTER));
                    th.addView(cf, Ui.lp(Ui.dp(32), Ui.dp(20)));
                    click(th, new Runnable() { public void run() { setCollapsed(key, !fold); } });
                    final List<Store.Tab> group = e.getValue();
                    final String gname = e.getKey();
                    longClick(th, new Runnable() {
                        public void run() {
                            choose(gname, new String[]{"Close these " + group.size() + " tabs", "Move them to another Space"}, new ChoiceHandler() {
                                public void pick(int w) {
                                    if (w == 0) a.closeTabs(group, "Closed " + group.size() + " " + gname + " tabs");
                                    else for (Store.Tab gt : group) { moveTab(gt); break; }
                                }
                            });
                        }
                    });
                    body.addView(th);
                    if (!fold) for (Store.Tab t : e.getValue()) body.addView(tabRow(t, docked));
                }
            }
        } else {
            body.addView(safariHeader("Tabs", String.valueOf(open.size()), "tabs", new Runnable() { public void run() { tabsMenu(s); } }, "Edit"));
            boolean onlyBlank = true;
            for (Store.Tab ot : open) if (!Store.HOME.equals(ot.url)) { onlyBlank = false; break; }
            if (onlyBlank) {
                TextView hint = Ui.text(a, "Pages you open show up here. Drag one sideways to close it, hold it for more.", 13, Ui.MUTED, false);
                hint.setPadding(Ui.dp(8), Ui.dp(6), Ui.dp(8), Ui.dp(6));
                body.addView(hint);
            }
            if (!collapsed("tabs")) {
                final LinearLayout rows = Ui.col(a);
                final List<Store.Tab> openF = open;
                if (open.size() >= 8) {
                    final android.widget.EditText find = new android.widget.EditText(a);
                    find.setHint("Find a tab");
                    find.setSingleLine(true);
                    find.setTextSize(14);
                    find.setTextColor(Ui.TEXT);
                    find.setHintTextColor(Ui.MUTED);
                    find.setBackground(Ui.round(Ui.dark ? 0xFF2C2C2E : 0xFFE3E3E8, 10));
                    find.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
                    find.addTextChangedListener(new android.text.TextWatcher() {
                        public void beforeTextChanged(CharSequence x, int st, int c2, int af) {}
                        public void onTextChanged(CharSequence x, int st, int b2, int c2) {}
                        public void afterTextChanged(android.text.Editable e) {
                            String q = e.toString().trim().toLowerCase(Locale.ROOT);
                            rows.removeAllViews();
                            for (Store.Tab t : openF) {
                                String hay = (Ui.prettyName(t.title, t.url) + " " + t.url).toLowerCase(Locale.ROOT);
                                if (q.isEmpty() || hay.contains(q)) rows.addView(tabRow(t, docked));
                            }
                        }
                    });
                    body.addView(find, Ui.margins(Ui.lp(-1, Ui.dp(36)), 2, 4, 2, 6));
                }
                for (Store.Tab t : open) rows.addView(tabRow(t, docked));
                body.addView(rows);
            }
        }

        // Spaces, shown like Safari's Tab Groups
        body.addView(safariHeader("Spaces", null, "spaces", new Runnable() { public void run() { newSpace(); } }, "New"));
        if (!collapsed("spaces")) {
            for (int i = 0; i < a.store.spaces.size(); i++) {
                final int idx = i;
                final Store.Space x = a.store.spaces.get(i);
                boolean cur = idx == a.store.currentSpace;
                LinearLayout r = Ui.row(a);
                r.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
                r.setBackground(Ui.ripple(Ui.round(cur ? safariSel() : 0x00000000, 12)));
                r.addView(spaceIcon(x, 16));
                TextView nm = Ui.single(Ui.text(a, x.name, 15, Ui.TEXT, cur));
                nm.setPadding(Ui.dp(14), 0, Ui.dp(6), 0);
                r.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
                boolean isLocked = x.locked && !a.unlocked.contains(x.id);
                r.addView(Ui.text(a, isLocked ? "Locked" : String.valueOf(x.tabs.size()), 13.5f, Ui.MUTED, false));
                r.setContentDescription("Switch to " + x.name);
                click(r, new Runnable() { public void run() { a.switchSpace(idx); } });
                longClick(r, new Runnable() { public void run() { spaceMenu(x); } });
                body.addView(r, Ui.margins(Ui.lp(-1, Ui.dp(44)), 0, 2, 0, 0));
            }
        }

        // footer
        LinearLayout foot = Ui.row(a);
        foot.setPadding(0, Ui.dp(2), 0, 0);
        ImageButton lib = Ui.iconButton(a, R.drawable.ic_archive, a.accent(), 0, 44, "Library");
        click(lib, new Runnable() { public void run() { closeDrawer(); libraryPage(0); } });
        foot.addView(lib);
        ImageButton hist = Ui.iconButton(a, R.drawable.ic_history, a.accent(), 0, 44, "History");
        click(hist, new Runnable() { public void run() { closeDrawer(); libraryPage(3); } });
        foot.addView(hist);
        foot.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        ImageButton set = Ui.iconButton(a, R.drawable.ic_settings, a.accent(), 0, 44, "Settings");
        click(set, new Runnable() { public void run() { closeDrawer(); settingsPage(); } });
        foot.addView(set);
        l.addView(foot, Ui.lp(-1, -2));
    }

    private View tabRow(final Store.Tab t, final boolean docked) {
        LinearLayout r = Ui.row(a);
        r.setPadding(Ui.dp(12), 0, Ui.dp(2), 0);
        boolean active = t.id.equals(a.paneTab[0]) || (a.splitActive() && t.id.equals(a.paneTab[1]));
        r.setBackground(Ui.ripple(Ui.round(active ? safariSel() : 0x00000000, 12)));
        if (active && !Ui.dark) r.setElevation(Ui.dp(0.5f));
        boolean home = Store.HOME.equals(t.url);
        if (home) r.addView(Ui.icon(a, R.drawable.ic_plus, Ui.MUTED, 18));
        else r.addView(favicon(t.url, Ui.prettyName(t.title, t.url), 18));
        String label = home ? "New tab" : Ui.prettyName(t.title, t.url);
        if (!home) {
            Store.Space ts2 = a.store.spaceOf(t);
            if (ts2 != null) for (Store.Tab o : ts2.tabs) if (o != t && label.equals(Ui.prettyName(o.title, o.url)) && !Ui.host(o.url).equals("")) { label = label + " · " + Ui.host(t.url); break; }
        }
        TextView title = Ui.single(Ui.text(a, label, 15, Ui.TEXT, active));
        title.setPadding(Ui.dp(14), 0, Ui.dp(4), 0);
        r.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        if (a.mediaPlaying.containsKey(t.id)) {
            final boolean playing = Boolean.TRUE.equals(a.mediaPlaying.get(t.id));
            ImageButton m = Ui.iconButton(a, playing ? R.drawable.ic_pause : R.drawable.ic_play, a.accent(), 0, 36, playing ? "Pause media" : "Play media");
            m.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
            click(m, new Runnable() {
                public void run() {
                    WebView w = a.webviews.get(t.id);
                    if (w == null) return;
                    w.onResume();
                    w.evaluateJavascript("window.__bastionToggle&&__bastionToggle()", null);
                }
            });
            r.addView(m);
        }
        View endPad = new View(a);
        r.addView(endPad, Ui.lp(Ui.dp(10), 1));
        r.setContentDescription((home ? "New tab" : Ui.prettyName(t.title, t.url)) + ". Drag sideways to close, hold for options");
        click(r, new Runnable() { public void run() { if (!docked) closeDrawer(); a.selectTab(t); } });
        longClick(r, new Runnable() { public void run() { tabMenu(t); } });
        Gestures.swipeAway(r, new Runnable() { public void run() { a.closeTab(t); } }); // swipe sideways to close
        LinearLayout.LayoutParams lp = Ui.lp(-1, Ui.dp(48));
        lp.topMargin = Ui.dp(1);
        r.setLayoutParams(lp);
        return r;
    }

    /** Hold a tab: an iOS-style menu with quick actions on top and the rest below. */
    void tabMenu(final Store.Tab t) {
        final View[] holder = new View[1];
        final boolean home = Store.HOME.equals(t.url);
        final Store.Space ts = a.store.spaceOf(t);
        LinearLayout c = Ui.col(a);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(4), 0, 0, Ui.dp(12));
        head.addView(home ? Ui.icon(a, R.drawable.ic_plus, Ui.MUTED, 24) : favicon(t.url, Ui.prettyName(t.title, t.url), 28), Ui.lp(Ui.dp(30), Ui.dp(30)));
        LinearLayout ht = Ui.col(a);
        ht.setPadding(Ui.dp(12), 0, 0, 0);
        ht.addView(Ui.single(Ui.text(a, home ? "New tab" : Ui.prettyName(t.title, t.url), 16, Ui.TEXT, true)));
        String when = t.lastActive > 0 && t != a.currentTab() ? " · viewed " + android.text.format.DateUtils.getRelativeTimeSpanString(t.lastActive, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS) : "";
        if (!home || !when.isEmpty()) ht.addView(Ui.single(Ui.text(a, (home ? "" : Ui.host(t.url)) + when, 13, Ui.MUTED, false)));
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(head, Ui.lp(-1, -2));

        // quick actions
        final List<Object[]> quick = new ArrayList<>();
        quick.add(new Object[]{R.drawable.ic_pin, t.pinned ? "Unpin" : "Pin", new Runnable() { public void run() { t.pin(!t.pinned); a.refreshChrome(); } }});
        if (t.pinned && t.pinnedUrl != null && !Ui.host(t.pinnedUrl).equals(Ui.host(t.url)) || t.pinned && t.pinnedUrl != null && !t.pinnedUrl.equals(t.url))
            quick.add(new Object[]{R.drawable.ic_home, "Pinned page", new Runnable() { public void run() { a.backToPinned(t); } }});
        if (!home) {
            quick.add(new Object[]{R.drawable.ic_plus, "Duplicate", new Runnable() {
                public void run() {
                    Store.Tab d = a.openTab(t.url, true);
                    if (ts != null && d != null) { ts.tabs.remove(d); ts.tabs.add(Math.min(ts.tabs.indexOf(t) + 1, ts.tabs.size()), d); }
                    a.refreshChrome();
                    flash("Duplicated");
                }
            }});
            quick.add(new Object[]{R.drawable.ic_refresh, "Reload", new Runnable() { public void run() { WebView w = a.webviews.get(t.id); if (w != null) w.reload(); else a.selectTab(t); } }});
            quick.add(new Object[]{R.drawable.ic_share, "Share", new Runnable() { public void run() { a.share(t.url, t.title); } }});
        }
        LinearLayout qr = Ui.row(a);
        for (final Object[] q : quick) {
            LinearLayout tile = Ui.col(a);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(0, Ui.dp(12), 0, Ui.dp(10));
            tile.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 14)));
            tile.addView(Ui.icon(a, (Integer) q[0], a.accent(), 20));
            TextView tl = Ui.single(Ui.text(a, (String) q[1], 12, Ui.TEXT2, false));
            tl.setPadding(Ui.dp(2), Ui.dp(6), Ui.dp(2), 0);
            tl.setGravity(Gravity.CENTER);
            tile.addView(tl, Ui.lp(-1, -2));
            click(tile, new Runnable() { public void run() { a.removeOverlay(holder[0]); ((Runnable) q[2]).run(); } });
            qr.addView(tile, Ui.margins(new LinearLayout.LayoutParams(0, -2, 1f), 3, 0, 3, 0));
        }
        c.addView(qr, Ui.margins(Ui.lp(-1, -2), -3, 0, -3, 10));

        LinearLayout list = Ui.col(a);
        list.setBackground(Ui.round(Ui.CARD2, 14));
        list.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
        final List<Object[]> rows = new ArrayList<>();
        if (a.wide) rows.add(new Object[]{R.drawable.ic_split, "Open in split view", new Runnable() {
            public void run() {
                a.store.splitOn = true;
                if (!a.splitActive()) a.paneTab[0] = a.currentTab().id;
                if (!t.id.equals(a.paneTab[0])) { a.paneTab[1] = t.id; a.focusPane = 1; }
                a.layoutChrome();
            }
        }});
        if (!home) {
            rows.add(new Object[]{R.drawable.ic_copy, "Copy link", new Runnable() { public void run() { a.copy(t.url); flash("Link copied"); } }});
            rows.add(new Object[]{R.drawable.ic_copy, "Copy title and link", new Runnable() { public void run() { a.copy(Ui.prettyName(t.title, t.url) + "\n" + t.url); flash("Copied"); } }});
            boolean isBm = bookmarked(t.url);
            rows.add(new Object[]{R.drawable.ic_star, isBm ? "Remove bookmark" : "Bookmark", new Runnable() {
                public void run() {
                    for (Store.Item b : a.store.bookmarks) if (b.url.equals(t.url)) { a.store.bookmarks.remove(b); flash("Bookmark removed"); return; }
                    a.store.bookmarks.add(0, new Store.Item(Ui.prettyName(t.title, t.url), t.url, null, System.currentTimeMillis()));
                    flash("Bookmarked");
                }
            }});
            rows.add(new Object[]{R.drawable.ic_reader, "Add to reading list", new Runnable() { public void run() { a.extras.addToReadingList(t.title, t.url); } }});
            rows.add(new Object[]{R.drawable.ic_history, "Snooze…", new Runnable() { public void run() { a.more.snooze(t); } }});
        }
        if (a.mediaPlaying.containsKey(t.id)) {
            final boolean muted = a.mutedTabs.contains(t.id);
            rows.add(new Object[]{R.drawable.ic_play, muted ? "Unmute tab" : "Mute tab", new Runnable() { public void run() { a.setMuted(t, !muted); } }});
        }
        if (a.store.spaces.size() > 1) rows.add(new Object[]{R.drawable.ic_sidebar, "Move to another Space", new Runnable() { public void run() { moveTab(t); } }});
        final int pos = ts == null ? -1 : ts.tabs.indexOf(t);
        if (ts != null) {
            final List<Store.Tab> others = new ArrayList<>(), below = new ArrayList<>(), sameSite = new ArrayList<>();
            for (int i2 = 0; i2 < ts.tabs.size(); i2++) {
                Store.Tab o = ts.tabs.get(i2);
                if (o == t || o.pinned) continue;
                others.add(o);
                if (i2 > pos) below.add(o);
                if (!home && Ui.host(o.url).equals(Ui.host(t.url))) sameSite.add(o);
            }
            if (!sameSite.isEmpty()) {
                sameSite.add(t);
                rows.add(new Object[]{R.drawable.ic_close, "Close all " + sameSite.size() + " " + Ui.host(t.url) + " tabs", new Runnable() { public void run() { a.closeTabs(sameSite, "Closed " + sameSite.size() + " tabs"); } }});
            }
            if (!below.isEmpty()) rows.add(new Object[]{R.drawable.ic_close, "Close tabs below (" + below.size() + ")", new Runnable() { public void run() { a.closeTabs(below, "Closed " + below.size() + " tabs"); } }});
            if (!others.isEmpty()) rows.add(new Object[]{R.drawable.ic_close, "Close other tabs (" + others.size() + ")", new Runnable() { public void run() { a.closeTabs(others, "Closed " + others.size() + " tabs"); } }});
        }
        for (int i2 = 0; i2 < rows.size(); i2++) {
            final Object[] r = rows.get(i2);
            if (i2 > 0) {
                View d = new View(a);
                d.setBackgroundColor(Ui.DIVIDER);
                list.addView(d, Ui.margins(Ui.lp(-1, Math.max(1, Ui.dp(0.7f))), 48, 0, 0, 0));
            }
            list.addView(menuRow((Integer) r[0], (String) r[1], Ui.TEXT, new Runnable() { public void run() { a.removeOverlay(holder[0]); ((Runnable) r[2]).run(); } }));
        }
        if (!rows.isEmpty()) c.addView(list, Ui.lp(-1, -2));
        View close = menuRow(R.drawable.ic_close, "Close tab", 0xFFFF453A, new Runnable() { public void run() { a.removeOverlay(holder[0]); a.closeTab(t); } });
        close.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 14)));
        c.addView(close, Ui.margins(Ui.lp(-1, -2), 0, 10, 0, 0));
        holder[0] = sheet(c);
    }

    /** One row of an iOS menu: label on the left, icon on the right. */
    private View menuRow(int icon, String title, int color, Runnable r) {
        LinearLayout row = Ui.row(a);
        row.setMinimumHeight(Ui.dp(48));
        row.setPadding(Ui.dp(16), 0, Ui.dp(16), 0);
        row.setBackground(Ui.ripple(null));
        row.addView(Ui.single(Ui.text(a, title, 16, color, false)), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(Ui.icon(a, icon, color == Ui.TEXT ? Ui.TEXT2 : color, 19));
        click(row, r);
        return row;
    }

    /** The sidebar's Edit menu: tidy up many tabs at once. */
    private void tabsMenu(final Store.Space s) {
        final List<Store.Tab> open = new ArrayList<>(), dupes = new ArrayList<>(), old = new ArrayList<>(), blank = new ArrayList<>();
        java.util.Set<String> seen = new HashSet<>();
        long day = System.currentTimeMillis() - 24L * 3600 * 1000;
        String cur = a.paneTab[0];
        for (Store.Tab t : s.tabs) {
            if (t.pinned) continue;
            open.add(t);
            if (Store.HOME.equals(t.url)) { if (!t.id.equals(cur)) blank.add(t); continue; }
            if (!seen.add(t.url)) dupes.add(t);
            if (t.lastActive < day && !t.id.equals(cur)) old.add(t);
        }
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        if (!dupes.isEmpty()) { labels.add("Close duplicate tabs (" + dupes.size() + ")"); acts.add(new Runnable() { public void run() { a.closeTabs(dupes, "Closed " + dupes.size() + " duplicates"); } }); }
        if (!blank.isEmpty()) { labels.add("Close empty new tabs (" + blank.size() + ")"); acts.add(new Runnable() { public void run() { a.closeTabs(blank, "Closed " + blank.size() + " new tabs"); } }); }
        if (!old.isEmpty()) { labels.add("Close tabs not viewed today (" + old.size() + ")"); acts.add(new Runnable() { public void run() { a.closeTabs(old, "Closed " + old.size() + " older tabs"); } }); }
        final List<Store.Tab> pages = new ArrayList<>();
        for (Store.Tab t : s.tabs) if (!Store.HOME.equals(t.url)) pages.add(t);
        if (!pages.isEmpty()) {
            labels.add("Copy all links (" + pages.size() + ")");
            acts.add(new Runnable() { public void run() { StringBuilder b = new StringBuilder(); for (Store.Tab t : pages) b.append(Ui.prettyName(t.title, t.url)).append('\n').append(t.url).append("\n\n"); a.copy(b.toString().trim()); flash("Copied " + pages.size() + " links"); } });
            labels.add("Share all links");
            acts.add(new Runnable() { public void run() { StringBuilder b = new StringBuilder(); for (Store.Tab t : pages) b.append(Ui.prettyName(t.title, t.url)).append('\n').append(t.url).append("\n\n"); a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, b.toString().trim()), "Share tabs")); } });
            labels.add("Add all to reading list");
            acts.add(new Runnable() { public void run() { for (Store.Tab t : pages) a.extras.addToReadingList(t.title, t.url); flash("Added " + pages.size() + " to your reading list"); } });
        }
        labels.add("Sort by site"); acts.add(new Runnable() { public void run() { sortTabs(s, 0); } });
        labels.add("Sort by title"); acts.add(new Runnable() { public void run() { sortTabs(s, 1); } });
        labels.add("Sort by most recent"); acts.add(new Runnable() { public void run() { sortTabs(s, 2); } });
        labels.add(byTopic() ? "Don't group by topic" : "Group by topic");
        acts.add(new Runnable() { public void run() { a.getSharedPreferences("ui", 0).edit().putBoolean("sideTopics", !byTopic()).apply(); sidebarSig = ""; a.refreshChrome(); } });
        if (!open.isEmpty()) {
            labels.add("Close all tabs (" + open.size() + ")");
            acts.add(new Runnable() {
                public void run() {
                    dialog().setTitle("Close all " + open.size() + " tabs?").setMessage("Pinned tabs stay. You can bring them back from the Undo button or the Archive.")
                            .setPositiveButton("Close all", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { a.closeTabs(open, "Closed " + open.size() + " tabs"); } })
                            .setNegativeButton("Cancel", null).show();
                }
            });
        }
        choose("Tabs", labels.toArray(new String[0]), new ChoiceHandler() { public void pick(int w) { acts.get(w).run(); } });
    }

    private void sortTabs(Store.Space s, final int how) {
        List<Store.Tab> pinned = new ArrayList<>(), rest = new ArrayList<>();
        for (Store.Tab t : s.tabs) (t.pinned ? pinned : rest).add(t);
        java.util.Collections.sort(rest, new java.util.Comparator<Store.Tab>() {
            public int compare(Store.Tab x, Store.Tab y) {
                if (how == 2) return Long.compare(y.lastActive, x.lastActive);
                String kx = how == 0 ? Ui.host(x.url) : Ui.prettyName(x.title, x.url), ky = how == 0 ? Ui.host(y.url) : Ui.prettyName(y.title, y.url);
                return kx.compareToIgnoreCase(ky);
            }
        });
        s.tabs.clear();
        s.tabs.addAll(pinned);
        s.tabs.addAll(rest);
        sidebarSig = "";
        a.refreshChrome();
    }

    private void moveTab(final Store.Tab t) {
        final List<Store.Space> others = new ArrayList<>();
        for (Store.Space s : a.store.spaces) if (s != a.store.spaceOf(t)) others.add(s);
        String[] names = new String[others.size()];
        for (int i = 0; i < names.length; i++) names[i] = others.get(i).name;
        choose("Move to", names, new ChoiceHandler() {
            public void pick(int w) {
                Store.Space from = a.store.spaceOf(t);
                from.tabs.remove(t);
                if (from.tabs.isEmpty()) a.store.newTab(from, Store.HOME);
                if (t.id.equals(from.currentTab)) from.currentTab = from.tabs.get(0).id;
                others.get(w).tabs.add(t);
                a.sleepWebView(t.id);   // keeps its back history in the new Space
                a.paneTab[0] = from.current().id;
                a.paneTab[1] = null;
                a.layoutChrome();
                a.toast("Moved to " + others.get(w).name);
            }
        });
    }

    private void clearToday(Store.Space s) {
        List<Store.Tab> keep = new ArrayList<>();
        for (Store.Tab t : new ArrayList<>(s.tabs)) {
            if (t.pinned) { keep.add(t); continue; }
            if (!s.isPrivate && !Store.HOME.equals(t.url))
                a.store.archive.add(0, new Store.Item(Ui.prettyName(t.title, t.url), t.url, s.name, System.currentTimeMillis()));
            a.destroyWebView(t.id);
        }
        s.tabs.clear();
        s.tabs.addAll(keep);
        Store.Tab n = a.store.newTab(s, Store.HOME);
        a.paneTab[0] = n.id;
        a.paneTab[1] = null;
        a.layoutChrome();
    }

    private void spaceMenu(final Store.Space s) {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        labels.add("Rename");
        acts.add(new Runnable() {
            public void run() {
                prompt("Rename Space", s.name, "Name", new TextHandler() {
                    public void done(String t) { if (!t.trim().isEmpty()) { s.name = t.trim(); a.layoutChrome(); } }
                });
            }
        });
        labels.add("Change colour");
        acts.add(new Runnable() {
            public void run() {
                choose("Colour", new String[]{"Mint", "Blue", "Orange", "Lavender", "Coral", "Yellow"}, new ChoiceHandler() {
                    public void pick(int w) { s.color = Ui.SPACE_COLORS[w]; a.layoutChrome(); }
                });
            }
        });
        labels.add(s.locked ? "Remove lock" : "Lock with screen lock");
        acts.add(new Runnable() {
            public void run() {
                s.locked = !s.locked;
                if (s.locked) a.unlocked.add(s.id);
                a.toast(s.locked ? "This Space will lock when you leave Tern" : "Lock removed");
                a.refreshChrome();
            }
        });
        labels.add("New Space");
        acts.add(new Runnable() { public void run() { newSpace(); } });
        if (a.store.spaces.size() > 1) {
            labels.add("Delete Space");
            acts.add(new Runnable() {
                public void run() {
                    dialog().setTitle("Delete " + s.name + "?").setMessage("Its tabs and favourites will be removed.")
                            .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d, int w) {
                                    for (Store.Tab t : s.tabs) a.destroyWebView(t.id);
                                    a.store.spaces.remove(s);
                                    a.store.currentSpace = a.firstOpenSpace();
                                    a.switchSpace(a.store.currentSpace);
                                }
                            }).setNegativeButton("Cancel", null).show();
                }
            });
        }
        choose(s.name, labels.toArray(new String[0]), new ChoiceHandler() { public void pick(int w) { acts.get(w).run(); } });
    }

    void newSpacePublic() { newSpace(); }

    private void newSpace() {
        prompt("New Space", "", "Name, e.g. Travel", new TextHandler() {
            public void done(String t) {
                if (t.trim().isEmpty()) return;
                Store.Space s = new Store.Space();
                s.name = t.trim();
                s.color = Ui.SPACE_COLORS[a.store.spaces.size() % Ui.SPACE_COLORS.length];
                a.store.newTab(s, Store.HOME);
                a.store.spaces.add(s);
                a.switchSpace(a.store.spaces.size() - 1);
            }
        });
    }

    private void openFav(Store.Fav f) {
        Store.Tab t = a.currentTab();
        if (t != null && Store.HOME.equals(t.url)) a.load(t, f.url);
        else a.openTab(f.url, false);
    }

    private void favMenu(final Store.Space s, final Store.Fav f) {
        choose(f.title, new String[]{"Open in new tab", "Rename", "Remove from favourites", "Change icon"}, new ChoiceHandler() {
            public void pick(int w) {
                if (w == 3) { pinIconPicker(f); return; }
                if (w == 0) a.openTab(f.url, false);
                else if (w == 1) prompt("Rename", f.title, "Name", new TextHandler() {
                    public void done(String t) { if (!t.trim().isEmpty()) { f.title = t.trim(); a.refreshChrome(); a.renderPanes(); } }
                });
                else { s.favs.remove(f); a.refreshChrome(); a.renderPanes(); }
            }
        });
    }

    void toggleFavourite() {
        Store.Tab t = a.currentTab();
        if (t == null || Store.HOME.equals(t.url)) { addFavouriteDialog(); return; }
        Store.Space s = a.store.space();
        for (Store.Fav f : s.favs) if (f.url.equals(t.url)) { s.favs.remove(f); a.toast("Removed from favourites"); a.refreshChrome(); return; }
        s.favs.add(new Store.Fav(Ui.prettyName(t.title, t.url), t.url));
        a.toast("Added to favourites");
        a.refreshChrome();
    }

    private void addFavouriteDialog() {
        prompt("Add favourite", "", "Website address", new TextHandler() {
            public void done(String t) {
                if (t.trim().isEmpty()) return;
                String url = a.toUrl(t);
                a.store.space().favs.add(new Store.Fav(Ui.host(url), url));
                a.refreshChrome();
                a.renderPanes();
            }
        });
    }

    // ------------------------------------------------------------------ home

    private View homeChip(int icon, String text, Runnable r) {
        LinearLayout chip = Ui.row(a);
        chip.setPadding(Ui.dp(12), 0, Ui.dp(14), 0);
        chip.setBackground(Ui.ripple(Ui.round(Ui.CARD, 18)));
        chip.addView(Ui.icon(a, icon, a.accent(), 16));
        TextView t = Ui.single(Ui.text(a, text, 13.5f, Ui.TEXT, false));
        t.setMaxWidth(Ui.dp(240));
        t.setPadding(Ui.dp(8), 0, 0, 0);
        chip.addView(t);
        click(chip, r);
        LinearLayout.LayoutParams lp = Ui.lp(-2, Ui.dp(38));
        lp.rightMargin = Ui.dp(8);
        chip.setLayoutParams(lp);
        return chip;
    }

    View home(final Store.Tab tab) {
        ScrollView sv = new ScrollView(a);
        sv.setTag("home");
        sv.setBackground(a.feat.homeBackground());
        sv.setVerticalScrollBarEnabled(false);
        FrameLayout center = new FrameLayout(a);
        LinearLayout c = Ui.col(a);
        int side = a.wide ? 40 : 22;
        c.setPadding(Ui.dp(side), Ui.dp(a.wide ? 40 : 28), Ui.dp(side), Ui.dp(a.wide ? 28 : 110));
        // folded, one-handed: the new tab page sits at the bottom of the screen, near your thumb
        center.addView(c, Ui.flp(-1, -2, a.wide ? Gravity.CENTER_HORIZONTAL : Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        sv.setFillViewport(true);
        sv.addView(center);
        final Store.Space s = a.store.space();
        final int acc = a.accent();

        // Space name, quietly
        LinearLayout sp = Ui.row(a);
        sp.setPadding(Ui.dp(4), 0, Ui.dp(10), 0);
        sp.setBackground(Ui.ripple(null));
        sp.addView(dot(acc, 9));
        TextView sn = Ui.text(a, s.name, 14, Ui.TEXT2, true);
        sn.setPadding(Ui.dp(8), 0, 0, 0);
        sp.addView(sn);
        click(sp, new Runnable() { public void run() { if (a.wide && a.store.sidebarDocked) spaceMenu(s); else openDrawer(); } });
        boolean sideShowing = a.wide && a.store.sidebarDocked && !a.isTabletop();
        LinearLayout spRow = Ui.row(a);
        spRow.addView(sp, Ui.lp(-2, Ui.dp(36)));
        if (!sideShowing) c.addView(spRow);
        // greeting, like a phone's own home screen
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int hr = cal.get(java.util.Calendar.HOUR_OF_DAY);
        String greet = hr < 5 ? "Good night" : hr < 12 ? "Good morning" : hr < 18 ? "Good afternoon" : "Good evening";
        // each browser's own start page header:
        //   Safari: "Favourites"   Samsung Internet: a big centred title low in the "view area"   Chrome: a centred
        //   wordmark over a big search box   Edge: a search box, then a smaller greeting   Nothing: a dot-matrix clock
        final int sty = Ui.style;
        boolean centred = sty == Ui.ONEUI || sty == Ui.MATERIAL || sty == Ui.NOTHING;
        String head = sty == Ui.IOS ? "Favourites" : sty == Ui.MATERIAL ? "Tern"
                : sty == Ui.NOTHING ? new java.text.SimpleDateFormat("HH:mm", Locale.UK).format(cal.getTime()) : greet;
        TextView hello = Ui.text(a, head, sty == Ui.IOS ? 24 : sty == Ui.MATERIAL ? 46 : sty == Ui.NOTHING ? 64 : sty == Ui.ONEUI ? 32 : sty == Ui.FLUENT ? 24 : 30,
                sty == Ui.MATERIAL ? a.accent() : Ui.TEXT, sty != Ui.MATERIAL);
        if (sty == Ui.NOTHING) hello.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD));
        hello.setLetterSpacing(sty == Ui.MATERIAL ? -0.02f : -0.01f);
        if (centred) hello.setGravity(Gravity.CENTER);
        int topPad = sideShowing ? 4 : sty == Ui.ONEUI ? 64 : sty == Ui.MATERIAL || sty == Ui.NOTHING ? 40 : 14;
        hello.setPadding(Ui.dp(4), Ui.dp(topPad), 0, 0);
        LinearLayout helloRow = Ui.row(a);
        helloRow.setGravity(Gravity.CENTER_VERTICAL);
        if (centred) helloRow.addView(new View(a), Ui.lp(Ui.dp(40), 1));   // balances the gear so the title stays centred
        if (hs("greeting")) helloRow.addView(hello, new LinearLayout.LayoutParams(0, -2, 1f));
        else helloRow.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        ImageButton homeGear = Ui.iconButton(a, R.drawable.ic_settings, Ui.MUTED, 0, 40, "Settings");
        click(homeGear, new Runnable() { public void run() { settingsPage(); } });
        helloRow.addView(homeGear, Ui.lp(Ui.dp(40), Ui.dp(40)));
        if (sty == Ui.FLUENT) c.addView(homeSearchBox(tab), Ui.margins(Ui.lp(-1, Ui.dp(48)), 0, 18, 0, 6));
        c.addView(helloRow, Ui.lp(-1, -2));
        String dateText = new java.text.SimpleDateFormat(sty == Ui.NOTHING ? "EEE d MMM" : "EEEE d MMMM", Locale.UK).format(cal.getTime());
        TextView today = Ui.text(a, sty == Ui.NOTHING ? "● " + dateText.toUpperCase(Locale.UK) : dateText, sty == Ui.NOTHING ? 13 : 14, Ui.MUTED, false);
        if (sty == Ui.NOTHING) {
            today.setTypeface(android.graphics.Typeface.MONOSPACE);
            today.setLetterSpacing(0.1f);
            android.text.SpannableString ds = new android.text.SpannableString(today.getText());
            ds.setSpan(new android.text.style.ForegroundColorSpan(0xFFD71921), 0, 1, 0);
            today.setText(ds);
        }
        today.setPadding(Ui.dp(4), Ui.dp(4), 0, 0);
        if (centred) today.setGravity(Gravity.CENTER);
        if (hs("greeting") && sty != Ui.IOS && sty != Ui.MATERIAL) c.addView(today, Ui.lp(-1, -2));
        if (sty == Ui.MATERIAL) c.addView(homeSearchBox(tab), Ui.margins(Ui.lp(-1, Ui.dp(56)), 0, 22, 0, 4));
        // quick picks for right now: a link you just copied, a tab you just closed, or a note that you're offline
        LinearLayout quick = Ui.row(a);
        final String copiedNow = a.feat.copiedLink();
        if (copiedNow != null) quick.addView(homeChip(R.drawable.ic_copy, "Open copied link", new Runnable() { public void run() { a.load(tab, copiedNow); } }));
        if (!a.store.archive.isEmpty() && System.currentTimeMillis() - a.store.archive.get(0).time < 10 * 60000) {
            final Store.Item last = a.store.archive.get(0);
            quick.addView(homeChip(R.drawable.ic_history, "Reopen " + Ui.prettyName(last.title, last.url), new Runnable() { public void run() { a.store.archive.remove(last); a.load(tab, last.url); } }));
        }
        final String[] fromOther = a.sync.on() ? latestOtherTab() : null;
        if (fromOther != null) quick.addView(homeChip(R.drawable.ic_sync, "From " + fromOther[0] + ": " + fromOther[1], new Runnable() { public void run() { a.load(tab, fromOther[2]); } }));
        if (!a.isOnline()) quick.addView(homeChip(R.drawable.ic_info, "You're offline: your reading list still works", new Runnable() { public void run() { libraryPage(6); } }));
        if (quick.getChildCount() > 0 && hs("quick")) {
            HorizontalScrollView qs = new HorizontalScrollView(a);
            qs.setHorizontalScrollBarEnabled(false);
            qs.addView(quick);
            c.addView(qs, Ui.margins(Ui.lp(-1, -2), 0, 14, 0, 0));
        }

        if (!a.wide && !barHasSearch()) {
            LinearLayout search = Ui.row(a);
            search.setPadding(Ui.dp(18), 0, Ui.dp(18), 0);
            search.setBackground(Ui.glass(26));
            search.setElevation(Ui.dp(6));
            search.addView(Ui.icon(a, R.drawable.ic_search, Ui.MUTED, 18));
            TextView st = Ui.text(a, "Search or type URL", 16, Ui.MUTED, false);
            st.setPadding(Ui.dp(12), 0, 0, 0);
            search.addView(st);
            click(search, new Runnable() { public void run() { commandBar(""); } });
            c.addView(search, Ui.margins(Ui.lp(-1, Ui.dp(52)), 0, 20, 0, 0));
        }

        // Favourites, in one card
        LinearLayout favCard = Ui.col(a);
        favCard.setPadding(Ui.dp(8), Ui.dp(16), Ui.dp(8), Ui.dp(16));
        favCard.setBackground(Ui.round(Ui.CARD, 26 * Ui.cornerScale));
        c.addView(favCard, Ui.margins(Ui.lp(-1, -2), 0, 22, 0, 0));
        if (!hs("favourites")) favCard.setVisibility(View.GONE);
        LinearLayout rowL = null;
        int n = s.favs.size() + 1;
        for (int i = 0; i < n; i++) {
            if (i % 4 == 0) { rowL = Ui.row(a); rowL.setGravity(Gravity.TOP); favCard.addView(rowL, Ui.margins(Ui.lp(-1, -2), 0, i == 0 ? 0 : 16, 0, 0)); }
            final Store.Fav f = i < s.favs.size() ? s.favs.get(i) : null;
            LinearLayout tile = Ui.col(a);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setBackground(Ui.ripple(null));
            FrameLayout ic = new FrameLayout(a);
            ic.setBackground(Ui.round(Ui.CHIP, 18 * Ui.cornerScale));
            if (f != null) ic.addView(favIcon(f, 28), Ui.flp(Ui.dp(30), Ui.dp(30), Gravity.CENTER));
            else ic.addView(Ui.icon(a, R.drawable.ic_plus, Ui.MUTED, 22), Ui.flp(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
            tile.addView(ic, Ui.lp(Ui.dp(56), Ui.dp(56)));
            TextView tn = Ui.single(Ui.text(a, f != null ? f.title : "Add", 12, Ui.TEXT2, false));
            tn.setGravity(Gravity.CENTER);
            tn.setPadding(Ui.dp(2), Ui.dp(8), Ui.dp(2), 0);
            tile.addView(tn, Ui.lp(-1, -2));
            if (f != null) {
                click(tile, new Runnable() { public void run() { a.load(tab, f.url); } });
                longClick(tile, new Runnable() { public void run() { favMenu(s, f); } });
                tile.setContentDescription(f.title);
            } else {
                click(tile, new Runnable() { public void run() { addFavouriteDialog(); } });
                tile.setContentDescription("Add favourite");
            }
            rowL.addView(tile, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        if (rowL != null) for (int k = n % 4; k != 0 && k < 4; k++) rowL.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));

        // Most visited (from history, not already favourites)
        List<String[]> mv = hs("mostVisited") ? a.feat.mostVisited(4) : new ArrayList<String[]>();
        if (!mv.isEmpty()) {
            TextView ml = Ui.label(a, "Most visited");
            ml.setPadding(Ui.dp(4), Ui.dp(28), 0, Ui.dp(10));
            c.addView(ml);
            // small chips, so this row reads differently from the favourites grid above
            HorizontalScrollView mhs = new HorizontalScrollView(a);
            mhs.setHorizontalScrollBarEnabled(false);
            LinearLayout mr = Ui.row(a);
            for (final String[] site : mv) {
                LinearLayout chip = Ui.row(a);
                chip.setPadding(Ui.dp(10), 0, Ui.dp(14), 0);
                chip.setBackground(Ui.glass(18, Ui.dark ? 0.55f : 0.62f));
                chip.addView(favicon(site[1], site[0], 18));
                TextView tn = Ui.single(Ui.text(a, site[0], 13, Ui.TEXT2, false));
                tn.setMaxWidth(Ui.dp(140));
                tn.setPadding(Ui.dp(8), 0, 0, 0);
                chip.addView(tn);
                click(chip, new Runnable() { public void run() { a.load(tab, site[1]); } });
                longClick(chip, new Runnable() {
                    public void run() {
                        choose(site[0], new String[]{"Open in new tab", "Remove from Most visited"}, new ChoiceHandler() {
                            public void pick(int w) {
                                if (w == 0) { a.openTab(site[1], false); return; }
                                android.content.SharedPreferences sp = a.getSharedPreferences("ui", 0);
                                java.util.Set<String> hid = new HashSet<>(sp.getStringSet("hiddenMost", new HashSet<String>()));
                                hid.add(Ui.host(site[1]));
                                sp.edit().putStringSet("hiddenMost", hid).apply();
                                a.renderPanes();
                            }
                        });
                    }
                });
                mr.addView(chip, Ui.margins(Ui.lp(-2, Ui.dp(38)), 0, 0, 8, 0));
            }
            mhs.addView(mr);
            c.addView(mhs);
        }

        // Recent tabs
        List<Store.Tab> others = new ArrayList<>();
        for (Store.Tab t : s.tabs) if (t != tab && !Store.HOME.equals(t.url)) others.add(t);
        if (!others.isEmpty() && !sideShowing && hs("recent")) {
            TextView rl = Ui.label(a, "Recent");
            rl.setPadding(Ui.dp(4), Ui.dp(34), 0, Ui.dp(6));
            c.addView(rl);
            int shown = 0;
            for (int i = others.size() - 1; i >= 0 && shown < 5; i--, shown++) {
                final Store.Tab t = others.get(i);
                LinearLayout r = Ui.row(a);
                r.setPadding(Ui.dp(4), 0, Ui.dp(4), 0);
                r.setMinimumHeight(Ui.dp(48));
                r.setBackground(Ui.ripple(Ui.round(0x00000000, 12)));
                r.addView(favicon(t.url, Ui.prettyName(t.title, t.url), 18));
                TextView tt = Ui.single(Ui.text(a, Ui.prettyName(t.title, t.url), 15, Ui.TEXT, false));
                tt.setPadding(Ui.dp(14), 0, Ui.dp(8), 0);
                r.addView(tt, new LinearLayout.LayoutParams(0, -2, 1f));
                r.addView(Ui.text(a, Ui.ago(t.lastActive), 12, Ui.MUTED, false));
                click(r, new Runnable() { public void run() { a.selectTab(t); } });
                c.addView(r);
            }
        }

        // One quiet line for Shield
        // continue reading: unread items from the reading list
        int shownR = 0;
        for (final Store.Item it : a.store.reading) {
            if ("read".equals(it.extra) || shownR >= 3 || !hs("reading")) continue;
            if (shownR == 0) {
                TextView rl2 = Ui.label(a, "Continue reading");
                rl2.setPadding(Ui.dp(4), Ui.dp(30), 0, Ui.dp(8));
                c.addView(rl2);
            }
            shownR++;
            LinearLayout r = Ui.row(a);
            r.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
            r.setMinimumHeight(Ui.dp(56));
            r.setBackground(Ui.ripple(Ui.round(Ui.CARD, 18 * Ui.cornerScale)));
            r.addView(favicon(it.url, it.title, 20));
            LinearLayout rt = Ui.col(a);
            rt.setPadding(Ui.dp(12), 0, 0, 0);
            rt.addView(Ui.single(Ui.text(a, it.title, 14.5f, Ui.TEXT, false)));
            TextView rh = Ui.single(Ui.text(a, Ui.host(it.url), 12, Ui.MUTED, false));
            rh.setPadding(0, Ui.dp(2), 0, 0);
            rt.addView(rh);
            r.addView(rt, new LinearLayout.LayoutParams(0, -2, 1f));
            click(r, new Runnable() { public void run() { it.extra = "read"; a.load(tab, it.url); } });
            c.addView(r, Ui.margins(Ui.lp(-1, -2), 0, 0, 0, 6));
        }

        LinearLayout sh = Ui.row(a);
        sh.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        sh.setBackground(Ui.ripple(Ui.round(Ui.CARD, 18 * Ui.cornerScale)));
        FrameLayout shi = new FrameLayout(a);
        shi.setBackground(Ui.round(Ui.alpha(acc, 0.16f), 16));
        shi.addView(Ui.icon(a, R.drawable.ic_shield, acc, 16), Ui.flp(Ui.dp(16), Ui.dp(16), Gravity.CENTER));
        sh.addView(shi, Ui.lp(Ui.dp(32), Ui.dp(32)));
        long total = a.store.statAds + a.store.statTrackers;
        String line = a.store.shieldLevel == 0 ? "Shield is off"
                : total == 0 ? "Shield is on — ads and trackers will be blocked as you browse"
                : String.format(Locale.UK, "%,d ads and trackers blocked · %.1f MB saved", total, a.store.statBytes / 1048576f);
        TextView shl = Ui.text(a, line, 13, Ui.TEXT2, false);
        shl.setPadding(Ui.dp(12), 0, 0, 0);
        sh.addView(shl, new LinearLayout.LayoutParams(0, -2, 1f));
        click(sh, new Runnable() { public void run() { shieldSheet(); } });
        if (hs("shield")) c.addView(sh, Ui.margins(Ui.lp(-1, -2), 0, 26, 0, 0));
        // a new tab's page settles in, section by section (once per tab, not on every refresh)
        if (!tab.id.equals(lastHomeAnim)) { lastHomeAnim = tab.id; Ui.stagger(c, 12, 35, 40); Styles.headline(hello); }
        TextView edit = Ui.text(a, "Customise", 13, Ui.MUTED, false);
        edit.setGravity(Gravity.CENTER);
        edit.setPadding(0, Ui.dp(18), 0, Ui.dp(6));
        click(edit, new Runnable() { public void run() { startPageSheet(); } });
        c.addView(edit, Ui.lp(-1, -2));
        return sv;
    }

    private View stat(String value, String label, int color) {
        LinearLayout v = Ui.col(a);
        v.addView(Ui.text(a, value, 21, color, true));
        TextView l = Ui.text(a, label, 12, Ui.MUTED, false);
        l.setPadding(0, Ui.dp(4), 0, 0);
        v.addView(l);
        return v;
    }

    // ------------------------------------------------------------------ command bar

    static final class Cmd {
        final String title, sub, url;
        final int icon;
        final Runnable run;
        Runnable hold;     // optional: what holding the row does
        String fill;       // optional: text the ↖ button puts in the search box
        Cmd hold(Runnable r) { hold = r; return this; }
        Cmd fill(String f) { fill = f; return this; }
        Cmd(int icon, String title, String sub, String url, Runnable run) {
            this.icon = icon; this.title = title; this.sub = sub; this.url = url; this.run = run;
        }
    }

    List<Cmd> actions() {
        final Store.Tab t = a.currentTab();
        final String host = t == null ? "" : Ui.host(t.url);
        boolean onPage = t != null && !Store.HOME.equals(t.url);
        List<Cmd> l = new ArrayList<>();
        l.add(new Cmd(R.drawable.ic_plus, "New tab", null, null, new Runnable() { public void run() { a.newTab(); } }));
        if (t != null && t.pinned && t.pinnedUrl != null && !t.pinnedUrl.equals(t.url)) l.add(new Cmd(R.drawable.ic_home, "Back to pinned page", Ui.host(t.pinnedUrl), null, new Runnable() { public void run() { a.backToPinned(t); } }));
        l.add(new Cmd(R.drawable.ic_sync, "Tabs on your other devices", a.sync.on() ? a.sync.status() : "Set up sync to see them", null, new Runnable() { public void run() { otherDevices(); } }));
        if (a.sync.on()) l.add(new Cmd(R.drawable.ic_sync, "Sync now", a.sync.status(), null, new Runnable() { public void run() { a.sync.syncNow(true); } }));
        if (t != null) l.add(new Cmd(R.drawable.ic_pin, t.pinned ? "Unpin tab" : "Pin tab", "Pinned tabs stay at the top and never close by accident", null, new Runnable() {
            public void run() { t.pin(!t.pinned); a.refreshChrome(); flash(t.pinned ? "Pinned" : "Unpinned"); }
        }));
        if (t != null && a.mediaPlaying.containsKey(t.id)) l.add(new Cmd(R.drawable.ic_play, a.mutedTabs.contains(t.id) ? "Unmute tab" : "Mute tab", null, null, new Runnable() {
            public void run() { a.setMuted(t, !a.mutedTabs.contains(t.id)); }
        }));
        if (Build.VERSION.SDK_INT >= 33) l.add(new Cmd(R.drawable.ic_moon, a.store.darkPages ? "Dark pages off" : "Dark pages on", "Darken sites that have no dark theme", null, new Runnable() {
            public void run() { a.store.darkPages = !a.store.darkPages; a.store.save(); a.applySettingsToAll(); WebView w = a.currentWebView(); if (w != null) w.reload(); flash(a.store.darkPages ? "Dark pages on" : "Dark pages off"); }
        }));

        if (onPage) l.add(new Cmd(R.drawable.ic_play, listening() ? "Stop reading aloud" : "Listen to this page", "Reads the article out loud", null, new Runnable() { public void run() { if (listening()) stopPageListen(); else listenPage(); } }));
        if (onPage) l.add(new Cmd(R.drawable.ic_sparkle, "Summarise this page", "Ask Tern for the key points", null, new Runnable() {
            public void run() { a.assistant.open("Summarise this page in a few short bullet points.", null); }
        }));
        if (onPage) l.add(new Cmd(R.drawable.ic_share, "Share a screenshot", "Of what's on screen now", null, new Runnable() { public void run() { a.shareScreenshot(); } }));
        if (onPage && t != null && a.mediaPlaying.containsKey(t.id)) l.add(new Cmd(R.drawable.ic_play, "Playback speed", "For the video or audio on this page", null, new Runnable() {
            public void run() {
                final String[] sp = {"0.5×", "0.75×", "Normal", "1.25×", "1.5×", "1.75×", "2×"};
                final double[] v = {0.5, 0.75, 1, 1.25, 1.5, 1.75, 2};
                choose("Playback speed", sp, new ChoiceHandler() {
                    public void pick(int k) {
                        WebView w = a.currentWebView();
                        if (w != null) w.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.playbackRate=" + v[k] + "})", null);
                        flash("Speed " + sp[k]);
                    }
                });
            }
        }));
        if (onPage) l.add(new Cmd(R.drawable.ic_reader, "Text size", "Make this site's text bigger or smaller", null, new Runnable() { public void run() { textSizeSheet(); } }));
        if (onPage) l.add(new Cmd(R.drawable.ic_shield, "Fix this site", "Site not working? Quick fixes for just this site", null, new Runnable() { public void run() { fixSite(); } }));
        if (onPage) l.add(new Cmd(R.drawable.ic_history, "Time Machine", "See this page as it was, from the Internet Archive", null, new Runnable() { public void run() { timeMachine(); } }));
        if (onPage) l.add(new Cmd(R.drawable.ic_eye, "Zen view", "Just the page: hide the toolbar and status bar", null, new Runnable() { public void run() { a.setZen(true); } }));
        l.add(new Cmd(R.drawable.ic_fire, "Burn", "Close tabs and erase recent browsing in one go", null, new Runnable() { public void run() { fireSheet(); } }));
        l.add(new Cmd(R.drawable.ic_home, "Customise start page", null, null, new Runnable() { public void run() { startPageSheet(); } }));
        if (onPage) l.add(new Cmd(R.drawable.ic_refresh, "Unstick this page", "Page won't scroll or respond to taps? Removes the layer in the way", null, new Runnable() {
            public void run() {
                WebView w = a.currentWebView();
                if (w == null) return;
                w.evaluateJavascript("window.__ternUnstick?window.__ternUnstick(false):0", new android.webkit.ValueCallback<String>() {
                    public void onReceiveValue(String v) { flash("0".equals(v) || "null".equals(v) ? "Nothing was in the way. Try reloading" : "Page unstuck"); }
                });
            }
        }));
        l.add(new Cmd(R.drawable.ic_sparkle, "Ask Tern", onPage ? "Chat about this page and your tabs" : "Your assistant, with Skills", null, new Runnable() { public void run() { a.assistant.open(null, null); } }));
        if (a.wide) l.add(new Cmd(R.drawable.ic_split, a.splitActive() ? "Close split view" : "Split view", null, null, new Runnable() { public void run() { a.toggleSplit(); } }));
        if (onPage) {
            l.add(new Cmd(R.drawable.ic_reader, "Reader mode", "Clean layout with Listen", null, new Runnable() { public void run() { openReader(); } }));
            l.add(new Cmd(R.drawable.ic_search, "Find in page", null, null, new Runnable() { public void run() { findBar(); } }));
            l.add(new Cmd(R.drawable.ic_sparkle, "Boost this site", host, null, new Runnable() { public void run() { boostEditor(host); } }));
            final boolean allowed = a.store.shieldAllow.contains(host);
            l.add(new Cmd(R.drawable.ic_shield, allowed ? "Turn Shield on for this site" : "Turn Shield off for this site", host, null, new Runnable() {
                public void run() { setSiteShield(host, allowed); }
            }));
            l.add(new Cmd(R.drawable.ic_copy, "Copy link", null, null, new Runnable() { public void run() { a.copy(t.url); } }));
            l.add(new Cmd(R.drawable.ic_share, "Share", null, null, new Runnable() { public void run() { a.share(t.url, t.title); } }));
            l.add(new Cmd(R.drawable.ic_download, "Save for offline", null, null, new Runnable() { public void run() { a.saveOffline(); } }));
            boolean isFav = false;
            for (Store.Fav f : a.store.space().favs) if (f.url.equals(t.url)) { isFav = true; break; }
            l.add(new Cmd(R.drawable.ic_star, isFav ? "Remove from favourites" : "Add to favourites", null, null, new Runnable() { public void run() { toggleFavourite(); } }));
            final Store.Tab rt = t;
            l.add(new Cmd(R.drawable.ic_reader, "Add to reading list", "Read it later, even offline in Reader", null, new Runnable() { public void run() { a.extras.addToReadingList(rt.title, rt.url); } }));
            l.add(new Cmd(R.drawable.ic_star, bookmarked(t.url) ? "Remove bookmark" : "Bookmark this page", null, null, new Runnable() { public void run() { toggleBookmark(); } }));
            l.add(new Cmd(R.drawable.ic_pin, t.pinned ? "Unpin tab" : "Pin tab", null, null, new Runnable() { public void run() { t.pin(!t.pinned); a.refreshChrome(); } }));
            if (Ui.dark) {
                final boolean light = a.lightSite(t.url);
                l.add(new Cmd(R.drawable.ic_moon, light ? "Show site in dark" : "Show site in light", light ? "Let " + host + " use its dark theme again" : "If this site looks broken in dark mode", null, new Runnable() { public void run() { a.setLightSite(t, !light); } }));
            }
            final boolean desk = a.desktopTabs.contains(t.id);
            l.add(new Cmd(R.drawable.ic_desktop, desk ? "Mobile site" : "Desktop site", null, null, new Runnable() { public void run() { a.setDesktop(t, !desk); } }));
            l.add(new Cmd(R.drawable.ic_pip, "Picture-in-picture", null, null, new Runnable() { public void run() { a.enterPip(); } }));
            boolean translated = MainActivity.untranslated(t.url) != null;
            l.add(new Cmd(R.drawable.ic_translate, translated ? "Show original" : "Translate page", translated ? null : "Into " + Locale.getDefault().getDisplayLanguage(), null, new Runnable() { public void run() { a.translate(); } }));
            l.add(new Cmd(R.drawable.ic_info, "Page info", "Connection, permissions and site settings", null, new Runnable() { public void run() { pageInfo(host); } }));
            l.add(new Cmd(R.drawable.ic_print, "Print or save as PDF", null, null, new Runnable() { public void run() { a.print(); } }));
            l.add(new Cmd(R.drawable.ic_addhome, "Add to Home screen", null, null, new Runnable() { public void run() { a.addToHomeScreen(); } }));
            l.add(new Cmd(R.drawable.ic_addhome, "Install as app", "Opens in its own window, like an app", null, new Runnable() { public void run() { a.feat.installWebApp(); } }));
            l.add(new Cmd(R.drawable.ic_lens, "Screenshot", "Save what's on screen to your photos", null, new Runnable() { public void run() { a.feat.screenshot(); } }));
            l.add(new Cmd(R.drawable.ic_share, "QR code", "Share this page as a QR code", null, new Runnable() { public void run() { a.feat.qrCode(); } }));
            l.add(new Cmd(R.drawable.ic_reader, "View page source", null, null, new Runnable() { public void run() { a.feat.viewSource(); } }));
            l.add(new Cmd(R.drawable.ic_settings, "Developer tools", "Console, elements, network, storage", null, new Runnable() { public void run() { a.feat.devTools(); } }));
            if (a.account.signedIn() && a.account.devices.length() > 0)
                l.add(new Cmd(R.drawable.ic_share, "Send to your devices", null, null, new Runnable() { public void run() { sendToDevice(); } }));
        }
        l.add(new Cmd(R.drawable.ic_tabletop, a.isTabletop() ? "Exit Flex mode" : "Flex mode", "Page on top; touchpad and controls below", null, new Runnable() {
            public void run() { a.tabletopManual = !a.isTabletop(); a.layoutChrome(); }
        }));
        for (int i = 0; i < a.store.spaces.size(); i++) {
            if (i == a.store.currentSpace) continue;
            final int idx = i;
            l.add(new Cmd(R.drawable.ic_sidebar, "Switch to " + a.store.spaces.get(i).name, "Space", null, new Runnable() { public void run() { a.switchSpace(idx); } }));
        }
        l.add(new Cmd(R.drawable.ic_sidebar, "Tab overview", null, null, new Runnable() { public void run() { a.feat.tabOverview(); } }));
        if (t != null && a.store.space().tabs.size() > 1) l.add(new Cmd(R.drawable.ic_close, "Close other tabs", null, null, new Runnable() { public void run() { a.feat.closeOthers(t); } }));
        l.add(new Cmd(R.drawable.ic_close, "Close all tabs", "Pinned tabs stay", null, new Runnable() { public void run() { a.feat.closeAll(); } }));
        if (!a.store.archive.isEmpty()) l.add(new Cmd(R.drawable.ic_undo, "Reopen closed tab", a.store.archive.get(0).title, null, new Runnable() { public void run() { a.reopenClosedTab(); } }));
        l.add(new Cmd(R.drawable.ic_mic, "Voice search", null, null, new Runnable() { public void run() { a.voiceSearch(); } }));
        l.add(new Cmd(R.drawable.ic_report, "Privacy report", "What Shield has blocked", null, new Runnable() { public void run() { privacyReport(); } }));
        l.add(new Cmd(R.drawable.ic_archive, "Library", "Downloads, offline pages, archive, history", null, new Runnable() { public void run() { libraryPage(0); } }));
        l.add(new Cmd(R.drawable.ic_history, "History", null, null, new Runnable() { public void run() { libraryPage(3); } }));
        l.add(new Cmd(R.drawable.ic_puzzle, "Extensions", null, null, new Runnable() { public void run() { if (a.ext.list.isEmpty()) extensionsPage(); else extensionsSheet(); } }));
        for (final Ext.Extension ex : a.ext.list) {
            if (!ex.enabled) continue;
            l.add(new Cmd(R.drawable.ic_puzzle, ex.name, "Extension", null, new Runnable() { public void run() { a.extRt.actionClicked(ex); } }));
        }
        l.add(new Cmd(R.drawable.ic_settings, "Settings", null, null, new Runnable() { public void run() { settingsPage(); } }));
        l.add(new Cmd(R.drawable.ic_lens, "Inspect", "Tap anything for its font, colours, contrast and size", null, new Runnable() { public void run() { inspect(); } }));
        l.add(new Cmd(R.drawable.ic_copy, "Copy as Markdown", "The article, ready for your notes", null, new Runnable() { public void run() { copyMarkdown(); } }));
        l.add(new Cmd(R.drawable.ic_lens, a.more.focusing() ? "End Focus" : "Focus mode", a.more.focusing() ? "Distracting sites are paused" : "Pause distracting sites for a while", null, new Runnable() { public void run() { focusSheet(); } }));
        l.add(new Cmd(R.drawable.ic_moon, "Night light", "Warm the screen to rest your eyes", null, new Runnable() { public void run() { a.more.setNight(a.more.nightActive() ? 0 : 1); } }));
        l.add(new Cmd(R.drawable.ic_history, "Browsing insights", "Time spent on each site", null, new Runnable() { public void run() { insightsPage(); } }));
        l.add(new Cmd(R.drawable.ic_star, "Highlights", "Text you saved from pages", null, new Runnable() { public void run() { libraryPage(7); } }));
        final Store.Tab snt = a.currentTab();
        if (snt != null && !Store.HOME.equals(snt.url)) l.add(new Cmd(R.drawable.ic_history, "Snooze tab", "Close it now, bring it back later", null, new Runnable() { public void run() { a.more.snooze(snt); } }));
        l.add(new Cmd(R.drawable.ic_reader, "Reading list", a.extras.unreadCount() + " unread", null, new Runnable() { public void run() { libraryPage(6); } }));
        l.add(new Cmd(R.drawable.ic_history, "Quick delete", "Delete the last 15 minutes", null, new Runnable() { public void run() { a.extras.quickDelete(); } }));
        l.add(new Cmd(R.drawable.ic_shield, "Safety check", "Passwords, Safe Browsing and more", null, new Runnable() { public void run() { safetyCheck(); } }));
        if (onPage) l.add(new Cmd(R.drawable.ic_close, "Close tab", null, null, new Runnable() { public void run() { a.closeTab(t); } }));
        return l;
    }

    private String draft = "";

    void clearDraft() { draft = ""; }
    private long draftAt;

    private final java.util.Set<String> warmed = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    /** Looks up a site's address while you're still typing, so the page starts loading sooner when you press Go. */
    void warm(String url) {
        final String host = Ui.host(url);
        if (host.isEmpty() || host.indexOf('.') < 0 || !warmed.add(host) || warmed.size() > 200) return;
        new Thread(new Runnable() {
            public void run() { try { java.net.InetAddress.getAllByName(host); } catch (Throwable ignored) {} }
        }, "warm-dns").start();
    }

    void commandBar(String initial) {
        // a floating card over the page (not full screen): tap outside to close
        final FrameLayout wrap = new FrameLayout(a);
        wrap.setTag("noblur");
        View scrim = new View(a);
        scrim.setBackgroundColor(Ui.dark ? 0x66000000 : 0x33000000);
        scrim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { a.removeOverlay(wrap); } });
        wrap.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        final LinearLayout p = Ui.col(a);
        p.setBackground(Ui.round(Ui.SURFACE, 28 * Ui.cornerScale));
        p.setElevation(Ui.dp(16));
        p.setClipToOutline(true);
        p.setClickable(true);
        warm(a.store.engineUrl());
        final LinearLayout results = Ui.col(a);
        results.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(12), Ui.dp(8));
        final ScrollView sv = new ScrollView(a) {
            @Override
            protected void onMeasure(int w, int h) {
                // results take at most about half the screen, so the page stays in view
                int cap = (int) (a.getResources().getDisplayMetrics().heightPixels * (a.wide ? 0.6f : 0.45f));
                int mode = MeasureSpec.getMode(h), size = MeasureSpec.getSize(h);
                int max = mode == MeasureSpec.UNSPECIFIED ? cap : Math.min(cap, size);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(results);
        final EditText in = new EditText(a);
        in.setSingleLine(true);
        in.setHint("Search, URL or command");
        in.setHintTextColor(Ui.MUTED);
        in.setTextColor(Ui.TEXT);
        in.setTextSize(16);
        in.setBackground(null);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        in.setImeOptions(EditorInfo.IME_ACTION_GO);
        in.setSelectAllOnFocus(!initial.endsWith(" "));
        // (10) closed it by accident? what you typed comes back if you reopen within a minute
        final String startText = initial;
        if (initial.isEmpty() && !draft.isEmpty() && System.currentTimeMillis() - draftAt < 60000) { in.setText(draft); in.setSelection(draft.length()); }
        LinearLayout box = Ui.row(a);
        box.setPadding(Ui.dp(16), 0, Ui.dp(6), 0);
        box.setBackground(Ui.style == Ui.LIQUID ? new Ui.GlassShape(Ui.alpha(Ui.CARD, 0.92f), Ui.dp(26), 0, true) : Ui.glassTint(26, Ui.dark ? 0.8f : 0.76f, a.accent()));
        box.setElevation(Ui.dp(8));
        box.addView(Ui.icon(a, R.drawable.ic_search, Ui.MUTED, 18));
        box.addView(in, Ui.margins(new LinearLayout.LayoutParams(0, -2, 1f), 10, 0, 0, 0));
        final ImageButton clear = Ui.iconButton(a, R.drawable.ic_close, Ui.MUTED, 0, 36, "Clear");
        clear.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        clear.setVisibility(initial.isEmpty() ? View.GONE : View.VISIBLE);
        click(clear, new Runnable() { public void run() { in.setText(""); in.requestFocus(); } });
        box.addView(clear);
        final ImageButton mic = Ui.iconButton(a, R.drawable.ic_mic, Ui.MUTED, 0, 40, "Voice search");
        mic.setPadding(Ui.dp(9), Ui.dp(9), Ui.dp(9), Ui.dp(9));
        mic.setVisibility(initial.isEmpty() ? View.VISIBLE : View.GONE);
        click(mic, new Runnable() { public void run() { a.voiceSearch(); } });
        box.addView(mic);
        TextView cancel = Ui.text(a, "Cancel", 14, a.accent(), true);
        cancel.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        click(cancel, new Runnable() { public void run() { a.removeOverlay(wrap); } });
        box.addView(cancel);
        LinearLayout inputRow = Ui.col(a);
        inputRow.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(14));
        // your pinned sites, right above the keyboard (like Lens)
        final Store.Space ps = a.store.space();
        HorizontalScrollView pins = null;
        if (!ps.favs.isEmpty()) {
            pins = new HorizontalScrollView(a);
            pins.setHorizontalScrollBarEnabled(false);
            LinearLayout pr = Ui.row(a);
            for (final Store.Fav f : ps.favs) {
                LinearLayout chip = Ui.row(a);
                chip.setPadding(Ui.dp(10), 0, Ui.dp(14), 0);
                chip.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 18)));
                chip.addView(favIcon(f, 18), Ui.lp(Ui.dp(20), Ui.dp(20)));
                TextView pn = Ui.single(Ui.text(a, f.title, 13, Ui.TEXT2, false));
                pn.setMaxWidth(Ui.dp(120));
                pn.setPadding(Ui.dp(8), 0, 0, 0);
                chip.addView(pn);
                click(chip, new Runnable() { public void run() { a.removeOverlay(wrap); Store.Tab ct = a.currentTab(); if (ct != null) a.load(ct, f.url); else a.openTab(f.url, false); } });
                pr.addView(chip, Ui.margins(Ui.lp(-2, Ui.dp(36)), 0, 0, 8, 0));
            }
            pins.addView(pr);
        }
        // the card opens where the address bar is: at the bottom when folded, and unfolded with the toolbar at the bottom
        final boolean atBottom = !a.wide || (a.wideBarBottom() && !a.isTabletop());
        boolean pinsFirst = a.wide ? atBottom : !"sidebar".equals(a.store.searchPos);
        if (pins != null && pinsFirst) inputRow.addView(pins, Ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));
        inputRow.addView(box, Ui.lp(-1, Ui.dp(52)));
        if (pins != null && !pinsFirst) inputRow.addView(pins, Ui.margins(Ui.lp(-1, -2), 0, 10, 0, 0));
        final List<Cmd> current = new ArrayList<>();
        sv.setOnTouchListener(new View.OnTouchListener() {
            float y0;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) y0 = e.getY();
                else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(e.getY() - y0) > Ui.dp(24)) a.hideKeyboard();
                return false;
            }
        });
        final Runnable rebuild = new Runnable() {
            public void run() {
                current.clear();
                current.addAll(commands(in.getText().toString()));
                results.removeAllViews();
                final String typedNow = in.getText().toString().trim();
                Store.Tab ctab = a.currentTab();
                final boolean showingPage = ctab != null && !Store.HOME.equals(ctab.url) && typedNow.equals(ctab.url);
                if (showingPage || (!typedNow.isEmpty() && !a.looksLikeUrl(typedNow))) {
                    HorizontalScrollView hs = new HorizontalScrollView(a);
                    hs.setHorizontalScrollBarEnabled(false);
                    LinearLayout chips = Ui.row(a);
                    chips.setPadding(Ui.dp(4), Ui.dp(6), Ui.dp(4), Ui.dp(6));
                    final Store.Tab pageTab = ctab;
                    String[][] list = showingPage
                            ? new String[][]{{"Copy link", ""}, {"Share", ""}, {"Bookmark", ""}}
                            : new String[][]{{"YouTube", "https://www.youtube.com/results?search_query="}, {"Images", "https://www.google.com/search?tbm=isch&q="},
                                    {"Maps", "https://www.google.com/maps/search/"}, {"News", "https://news.google.com/search?q="},
                                    {"Wikipedia", "https://en.wikipedia.org/w/index.php?search="}, {"Reddit", "https://www.reddit.com/search/?q="}, {"Shopping", "https://www.google.com/search?tbm=shop&q="}};
                    for (final String[] ch : list) {
                        TextView t = Ui.single(Ui.text(a, ch[0], 13.5f, Ui.TEXT, false));
                        t.setGravity(Gravity.CENTER);
                        t.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
                        t.setBackground(Ui.ripple(Ui.round(Ui.CHIP, 16)));
                        click(t, new Runnable() {
                            public void run() {
                                a.removeOverlay(wrap);
                                if (ch[1].isEmpty()) {
                                    if (ch[0].equals("Copy link")) { a.copy(pageTab.url); flash("Link copied"); }
                                    else if (ch[0].equals("Share")) a.share(pageTab.url, pageTab.title);
                                    else toggleBookmark();
                                } else a.go(ch[1] + Uri.encode(typedNow));
                            }
                        });
                        chips.addView(t, Ui.margins(Ui.lp(-2, Ui.dp(34)), 0, 0, 8, 0));
                    }
                    hs.addView(chips);
                    results.addView(hs);
                }
                String lastGroup = null;
                for (final Cmd c : current) {
                    String group = c.sub != null && c.sub.startsWith("§") ? c.sub.substring(1) : null;
                    if (group != null && !group.equals(lastGroup)) {
                        TextView g = Ui.label(a, group);
                        g.setPadding(Ui.dp(8), Ui.dp(14), 0, Ui.dp(6));
                        results.addView(g);
                        lastGroup = group;
                    }
                    View row;
                    if (c.url != null) {
                        LinearLayout r = Ui.row(a);
                        r.setMinimumHeight(Ui.dp(52));
                        r.setPadding(Ui.dp(12), Ui.dp(4), Ui.dp(12), Ui.dp(4));
                        r.setBackground(Ui.ripple(Ui.round(0x00000000, 14)));
                        FrameLayout ib = new FrameLayout(a);
                        ib.setBackground(Ui.round(Ui.SURFACE, 10));
                        ib.addView(favicon(c.url, c.title, 20), Ui.flp(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
                        r.addView(ib, Ui.lp(Ui.dp(34), Ui.dp(34)));
                        LinearLayout tx = Ui.col(a);
                        tx.setPadding(Ui.dp(14), 0, 0, 0);
                        tx.addView(Ui.single(Ui.text(a, c.title, 15, Ui.TEXT, false)));
                        TextView su = Ui.single(Ui.text(a, Ui.host(c.url), 12, Ui.MUTED, false));
                        su.setPadding(0, Ui.dp(3), 0, 0);
                        tx.addView(su);
                        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
                        click(r, new Runnable() { public void run() { a.removeOverlay(wrap); c.run.run(); } });
                        longClick(r, new Runnable() {   // hold: put it in the field to edit first
                            public void run() { in.setText(c.url); in.setSelection(in.getText().length()); in.requestFocus(); }
                        });
                        boolean starred = false;
                        for (Store.Item bm : a.store.bookmarks) if (bm.url.equals(c.url)) { starred = true; break; }
                        if (starred) { ImageView st = Ui.icon(a, R.drawable.ic_star, a.accent(), 14); r.addView(st, Ui.margins(Ui.lp(Ui.dp(14), Ui.dp(14)), 0, 0, 4, 0)); }
                        // (8) open it in a new tab instead, without leaving this one
                        ImageButton nt = Ui.iconButton(a, R.drawable.ic_plus, Ui.MUTED, 0, 40, "Open in new tab");
                        nt.setPadding(Ui.dp(11), Ui.dp(11), Ui.dp(11), Ui.dp(11));
                        final String cu = c.url;
                        click(nt, new Runnable() { public void run() { a.removeOverlay(wrap); a.openTab(cu, false); } });
                        r.addView(nt);
                        row = r;
                    } else {
                        row = actionRow(c.icon, c.title, group != null ? null : c.sub, new Runnable() {
                            public void run() { a.removeOverlay(wrap); c.run.run(); }
                        });
                        if (c.hold != null) longClick(row, new Runnable() { public void run() { a.removeOverlay(wrap); c.hold.run(); } });
                        if (c.fill != null && row instanceof LinearLayout) {
                            // (9) the ↖ arrow puts the suggestion in the box so you can keep typing
                            ImageButton fl = Ui.iconButton(a, R.drawable.ic_back, Ui.MUTED, 0, 40, "Use " + c.fill);
                            fl.setRotation(45);
                            fl.setPadding(Ui.dp(11), Ui.dp(11), Ui.dp(11), Ui.dp(11));
                            final String ff = c.fill;
                            click(fl, new Runnable() { public void run() { in.setText(ff + " "); in.setSelection(in.getText().length()); } });
                            ((LinearLayout) row).addView(fl);
                        }
                    }
                    results.addView(row);
                }
                if (atBottom) sv.post(new Runnable() { public void run() { sv.fullScroll(View.FOCUS_DOWN); } });
            }
        };
        // Safari / Chrome-style inline completion: type "yo" and "utube.com" appears selected after it;
        // keep typing to refine, delete to drop it, Go to open it
        final List<String> sites = completionSites();
        final boolean[] completing = {false};
        final boolean[] inserted = {false};
        in.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) { if (!completing[0]) inserted[0] = c > 0; }
            public void afterTextChanged(Editable e) {
                if (completing[0]) return;
                String typed = e.toString();
                clear.setVisibility(typed.isEmpty() ? View.GONE : View.VISIBLE);
                mic.setVisibility(typed.isEmpty() ? View.VISIBLE : View.GONE);   // like Safari: the mic makes way for ✕ while you type
                if (!typed.equals(startText)) { draft = typed; draftAt = System.currentTimeMillis(); }
                boolean grew = inserted[0];   // typed (or pasted) something, rather than deleting
                rebuild.run();
                fetchSuggestions(typed.trim(), in, rebuild);
                warm(a.toUrl(typed.trim()));
                if (!grew || typed.isEmpty() || typed.contains(" ") || in.getSelectionEnd() != typed.length()) return;
                String low = typed.toLowerCase(Locale.ROOT);
                String bare = low.startsWith("www.") ? low.substring(4) : low;
                if (bare.isEmpty()) return;
                if (bare.contains("/")) {
                    // typing a path ("github.com/an…"): complete to a page you've been to
                    for (Store.Item it : a.store.history) {
                        String u = it.url.replaceFirst("^https?://(www\\.)?", "");
                        if (u.length() > bare.length() && u.toLowerCase(Locale.ROOT).startsWith(bare)) {
                            completing[0] = true;
                            e.append(u.substring(bare.length()));
                            in.setSelection(typed.length(), e.length());
                            completing[0] = false;
                            return;
                        }
                    }
                    return;
                }
                for (String site : sites) {
                    if (site.length() > bare.length() && site.startsWith(bare)) {
                        completing[0] = true;
                        e.append(site.substring(bare.length()));
                        in.setSelection(typed.length(), e.length());
                        completing[0] = false;
                        warm("https://" + site);
                        break;
                    }
                }
            }
        });
        in.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                // a hardware keyboard's Enter arrives twice (key down and key up): act once
                if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
                String q = in.getText().toString().trim();
                if (q.isEmpty()) return true;
                a.removeOverlay(wrap);
                a.go(q);
                return true;
            }
        });
        in.setText(initial);
        rebuild.run();
        FrameLayout.LayoutParams cl;
        int cardW = Math.min(Ui.dp(680), a.getResources().getDisplayMetrics().widthPixels - Ui.dp(32));
        if (a.wide && !atBottom) {
            p.addView(inputRow, Ui.lp(-1, -2));
            p.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
            cl = Ui.flp(cardW, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            cl.topMargin = Ui.dp(28);
        } else if (a.wide) {
            p.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
            p.addView(Ui.divider(a));
            p.addView(inputRow, Ui.lp(-1, -2));
            cl = Ui.flp(cardW, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            cl.setMargins(0, Ui.dp(48), 0, Ui.dp(12));
        } else {
            p.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
            p.addView(Ui.divider(a));
            p.addView(inputRow, Ui.lp(-1, -2));
            cl = Ui.flp(-1, -2, Gravity.BOTTOM);
            cl.setMargins(Ui.dp(8), Ui.dp(48), Ui.dp(8), Ui.dp(8));
        }
        wrap.addView(p, cl);
        p.setTranslationY(atBottom ? Ui.dp(60) : -Ui.dp(20));
        p.setScaleX(0.96f);
        p.setScaleY(0.96f);
        p.setAlpha(0f);
        p.animate().translationY(0).scaleX(1f).scaleY(1f).alpha(1f).setDuration(Ui.d(420)).setInterpolator(Ui.spring()).start();
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(Ui.d(180)).start();
        a.pushOverlay(wrap);
        in.requestFocus();
        if (initial.endsWith(" ")) in.setSelection(in.getText().length()); else in.selectAll();
        in.postDelayed(new Runnable() {
            public void run() {
                InputMethodManager im = (InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (im != null) im.showSoftInput(in, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 120);
    }

    /** What you searched for recently (newest first), read from history's search-engine addresses. */
    List<String> recentSearches() {
        List<String> out = new ArrayList<>();
        java.util.Set<String> hidden = a.getSharedPreferences("ui", 0).getStringSet("hiddenSearches", new HashSet<String>());
        for (Store.Item it : a.store.history) {
            if (out.size() >= 8) break;
            try {
                android.net.Uri u = android.net.Uri.parse(it.url);
                String h = u.getHost() == null ? "" : u.getHost();
                if (!h.matches(".*(google\\.|bing\\.com|duckduckgo\\.com|ecosia\\.org|search\\.brave\\.com|startpage\\.com|yahoo\\.com|kagi\\.com|qwant\\.com).*")) continue;
                String t = u.getQueryParameter("q");
                if (t == null) t = u.getQueryParameter("p");
                if (t == null) t = u.getQueryParameter("query");
                if (t == null || t.trim().isEmpty() || out.contains(t.trim()) || hidden.contains(t.trim())) continue;
                out.add(t.trim());
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** (2) Common unit conversions, worked out on the phone. */
    static String convert(String q) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([0-9.,]+)\\s*([a-z°]+)\\s+(?:in|to|=)\\s+([a-z°]+)$").matcher(q.trim());
        if (!m.find()) return null;
        double v;
        try { v = Double.parseDouble(m.group(1).replace(",", "")); } catch (Exception e) { return null; }
        String f = unit(m.group(2)), t = unit(m.group(3));
        if (f == null || t == null || f.equals(t)) return null;
        double r;
        if (f.matches("c|f|k") && t.matches("c|f|k")) {
            double c = f.equals("c") ? v : f.equals("f") ? (v - 32) * 5 / 9 : v - 273.15;
            r = t.equals("c") ? c : t.equals("f") ? c * 9 / 5 + 32 : c + 273.15;
        } else {
            Double a1 = FACTOR.get(f), b1 = FACTOR.get(t);
            if (a1 == null || b1 == null || !KIND.get(f).equals(KIND.get(t))) return null;
            r = v * a1 / b1;
        }
        String rs = new java.math.BigDecimal(r).round(new java.math.MathContext(6)).stripTrailingZeros().toPlainString();
        return "= " + rs + " " + NAME.get(t);
    }

    private static final java.util.Map<String, Double> FACTOR = new java.util.HashMap<>();
    private static final java.util.Map<String, String> KIND = new java.util.HashMap<>(), NAME = new java.util.HashMap<>();
    private static void u(String key, String kind, double f, String name) { FACTOR.put(key, f); KIND.put(key, kind); NAME.put(key, name); }
    static {
        u("mm", "len", 0.001, "mm"); u("cm", "len", 0.01, "cm"); u("m", "len", 1, "m"); u("km", "len", 1000, "km");
        u("in", "len", 0.0254, "in"); u("ft", "len", 0.3048, "ft"); u("yd", "len", 0.9144, "yd"); u("mi", "len", 1609.344, "miles");
        u("g", "mass", 0.001, "g"); u("kg", "mass", 1, "kg"); u("oz", "mass", 0.0283495, "oz"); u("lb", "mass", 0.453592, "lb"); u("st", "mass", 6.35029, "stone");
        u("ml", "vol", 0.001, "ml"); u("l", "vol", 1, "litres"); u("floz", "vol", 0.0284131, "fl oz"); u("pt", "vol", 0.568261, "pints"); u("gal", "vol", 4.54609, "gallons");
        u("kmh", "speed", 1, "km/h"); u("mph", "speed", 1.609344, "mph");
        u("c", "temp", 1, "°C"); u("f", "temp", 1, "°F"); u("k", "temp", 1, "K");
    }
    private static String unit(String s) {
        switch (s) {
            case "mm": case "millimetre": case "millimetres": case "millimeter": case "millimeters": return "mm";
            case "cm": case "centimetre": case "centimetres": case "centimeter": case "centimeters": return "cm";
            case "m": case "metre": case "metres": case "meter": case "meters": return "m";
            case "km": case "kilometre": case "kilometres": case "kilometer": case "kilometers": return "km";
            case "in": case "inch": case "inches": return "in";
            case "ft": case "foot": case "feet": return "ft";
            case "yd": case "yard": case "yards": return "yd";
            case "mi": case "mile": case "miles": return "mi";
            case "g": case "gram": case "grams": return "g";
            case "kg": case "kilo": case "kilos": case "kilogram": case "kilograms": return "kg";
            case "oz": case "ounce": case "ounces": return "oz";
            case "lb": case "lbs": case "pound": case "pounds": return "lb";
            case "st": case "stone": case "stones": return "st";
            case "ml": case "millilitre": case "millilitres": return "ml";
            case "l": case "litre": case "litres": case "liter": case "liters": return "l";
            case "pint": case "pints": case "pt": return "pt";
            case "gallon": case "gallons": case "gal": return "gal";
            case "kmh": case "kph": return "kmh";
            case "mph": return "mph";
            case "c": case "°c": case "celsius": return "c";
            case "f": case "°f": case "fahrenheit": return "f";
            case "k": case "kelvin": return "k";
        }
        return null;
    }

    /** "days until christmas", "days until 25 dec", "days until 2027-03-01" */
    static String daysUntil(String q) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(?:how many )?days (?:until|till|to) (.+)$").matcher(q.trim());
        if (!m.find()) return null;
        String w = m.group(1).trim().replaceAll("[?.]$", "");
        java.util.Calendar now = java.util.Calendar.getInstance(), t = java.util.Calendar.getInstance();
        int y = now.get(java.util.Calendar.YEAR);
        String name = w;
        try {
            if (w.equals("christmas") || w.equals("xmas")) t.set(y, 11, 25);
            else if (w.equals("new year") || w.equals("new years") || w.equals("new year's day")) t.set(y + 1, 0, 1);
            else if (w.equals("halloween")) t.set(y, 9, 31);
            else if (w.equals("valentines") || w.equals("valentine's day")) t.set(y, 1, 14);
            else {
                java.util.Date d = null;
                for (String f : new String[]{"d MMM yyyy", "d MMMM yyyy", "d MMM", "d MMMM", "MMM d", "MMMM d", "yyyy-MM-dd", "d/M/yyyy", "d/M"}) {
                    try { java.text.SimpleDateFormat sf = new java.text.SimpleDateFormat(f, Locale.UK); sf.setLenient(false); d = sf.parse(w); break; } catch (Exception ignored) {}
                }
                if (d == null) return null;
                java.util.Calendar c = java.util.Calendar.getInstance();
                c.setTime(d);
                if (c.get(java.util.Calendar.YEAR) == 1970) c.set(java.util.Calendar.YEAR, y);
                t = c;
                name = null;   // worked out below, after any roll into next year
            }
        } catch (Exception e) { return null; }
        for (java.util.Calendar c : new java.util.Calendar[]{t, now}) { c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0); }
        if (t.before(now) && !w.matches(".*\\d{4}.*")) t.add(java.util.Calendar.YEAR, 1);
        if (name == null) name = new java.text.SimpleDateFormat("d MMMM yyyy", Locale.UK).format(t.getTime());
        else name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        long days = Math.round((t.getTimeInMillis() - now.getTimeInMillis()) / 86400000.0);
        if (days < 0) return Math.abs(days) + " days since " + name;
        return days == 0 ? "That's today" : days + (days == 1 ? " day" : " days") + " until " + name;
    }

    /** (3) "time in tokyo" / "time new york": the time there now. */
    static String timeIn(String q) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(?:what(?:'s| is) the )?time (?:in |at )?([a-z .'-]{3,30})$").matcher(q.trim());
        if (!m.find()) return null;
        String city = m.group(1).trim().replace(' ', '_');
        for (String id : java.util.TimeZone.getAvailableIDs()) {
            String last = id.substring(id.lastIndexOf('/') + 1);
            if (last.equalsIgnoreCase(city)) {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("HH:mm, EEE d MMM", Locale.UK);
                f.setTimeZone(java.util.TimeZone.getTimeZone(id));
                long diff = java.util.TimeZone.getTimeZone(id).getOffset(System.currentTimeMillis()) - java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis());
                float hrs = diff / 3600000f;
                String rel = hrs == 0 ? "same as here" : (hrs == Math.rint(hrs) ? String.valueOf((int) Math.abs(hrs)) : String.valueOf(Math.abs(hrs))) + (Math.abs(hrs) == 1 ? " hour " : " hours ") + (hrs > 0 ? "ahead" : "behind");
                return "It's " + f.format(new java.util.Date()) + " in " + last.replace('_', ' ') + " (" + rel + ")";
            }
        }
        return null;
    }

    /** A tiny, safe calculator: + - * / % ^ and brackets. */
    static String calc(String in) {
        final String s = in.replace(" ", "").replace(",", "").replace("sqrt", "√").replace("pi", "π").replace("×", "*").replace("x", "*").replace("÷", "/");
        try {
            final int[] i = {0};
            Object[] holder = new Object[1];
            double v = new Object() {
                double expr() { double v = term(); while (i[0] < s.length()) { char c = s.charAt(i[0]); if (c == '+') { i[0]++; v += term(); } else if (c == '-') { i[0]++; v -= term(); } else break; } return v; }
                double term() { double v = pow(); while (i[0] < s.length()) { char c = s.charAt(i[0]); if (c == '*') { i[0]++; v *= pow(); } else if (c == '/') { i[0]++; v /= pow(); } else if (c == '%') { i[0]++; v = v / 100 * (i[0] < s.length() && (Character.isDigit(s.charAt(i[0])) || s.charAt(i[0]) == '(') ? pow() : 1); } else break; } return v; }
                double pow() { double b = unary(); if (i[0] < s.length() && s.charAt(i[0]) == '^') { i[0]++; return Math.pow(b, pow()); } return b; }
                double unary() {
                    if (i[0] < s.length() && s.charAt(i[0]) == '-') { i[0]++; return -unary(); }
                    if (i[0] < s.length() && s.charAt(i[0]) == '√') { i[0]++; return Math.sqrt(unary()); }
                    if (i[0] < s.length() && s.charAt(i[0]) == 'π') { i[0]++; return Math.PI; }
                    return atom();
                }
                double atom() {
                    if (i[0] < s.length() && s.charAt(i[0]) == '(') { i[0]++; double v = expr(); if (i[0] >= s.length() || s.charAt(i[0]) != ')') throw new RuntimeException(); i[0]++; return v; }
                    int st = i[0];
                    while (i[0] < s.length() && (Character.isDigit(s.charAt(i[0])) || s.charAt(i[0]) == '.')) i[0]++;
                    if (st == i[0]) throw new RuntimeException();
                    return Double.parseDouble(s.substring(st, i[0]));
                }
                double run() { double v = expr(); if (i[0] != s.length()) throw new RuntimeException(); return v; }
            }.run();
            if (Double.isNaN(v) || Double.isInfinite(v)) return null;
            if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
            String r = new java.math.BigDecimal(v).round(new java.math.MathContext(10)).stripTrailingZeros().toPlainString();
            return r;
        } catch (Exception e) { return null; }
    }

    /** Sites to complete as you type: your favourites, open tabs and most-visited sites, best first. */
    private List<String> completionSites() {
        final java.util.HashMap<String, Integer> score = new java.util.HashMap<>();
        for (Store.Item it : a.store.history) {
            String h = Ui.host(it.url).replaceFirst("^(www|m|mobile)\\.", "");
            if (!h.isEmpty()) score.put(h, (score.containsKey(h) ? score.get(h) : 0) + 1);
        }
        for (Store.Space sp : a.store.spaces) {
            if (sp.isPrivate) continue;
            for (Store.Fav f : sp.favs) { String h = Ui.host(f.url).replaceFirst("^(www|m|mobile)\\.", ""); if (!h.isEmpty()) score.put(h, (score.containsKey(h) ? score.get(h) : 0) + 50); }
            for (Store.Tab t : sp.tabs) { String h = Ui.host(t.url).replaceFirst("^(www|m|mobile)\\.", ""); if (!h.isEmpty()) score.put(h, (score.containsKey(h) ? score.get(h) : 0) + 5); }
        }
        List<String> out = new ArrayList<>(score.keySet());
        java.util.Collections.sort(out, new java.util.Comparator<String>() {
            public int compare(String x, String y) {
                int d = score.get(y) - score.get(x);
                return d != 0 ? d : x.length() - y.length();
            }
        });
        return out;
    }

    List<Cmd> commands(String raw) {
        final String q = raw.trim();
        String ql = q.toLowerCase(Locale.ROOT);
        List<Cmd> out = new ArrayList<>();
        if (q.isEmpty()) {
            final String copied = a.feat.copiedLink();
            if (copied != null) out.add(new Cmd(0, "Link you copied", "§Clipboard", copied, new Runnable() { public void run() { a.go(copied); } }));
            final String copiedText = a.feat.copiedText();
            if (copiedText != null) out.add(new Cmd(R.drawable.ic_search, "Search for “" + copiedText + "”", "§Clipboard", null, new Runnable() { public void run() { a.go(copiedText); } }));
            int rs = 0;
            List<String> recents = recentSearches();
            if (!recents.isEmpty()) out.add(new Cmd(R.drawable.ic_close, "Clear recent searches", "§Recent searches", null, new Runnable() {
                public void run() {
                    android.content.SharedPreferences sp = a.getSharedPreferences("ui", 0);
                    java.util.Set<String> hid = new HashSet<>(sp.getStringSet("hiddenSearches", new HashSet<String>()));
                    hid.addAll(recentSearches());
                    sp.edit().putStringSet("hiddenSearches", hid).apply();
                    flash("Recent searches cleared");
                }
            }));
            for (final String term : recents) {
                if (rs++ >= 4) break;
                out.add(new Cmd(R.drawable.ic_history, term, "§Recent searches", null, new Runnable() { public void run() { a.go(term); } }).fill(term).hold(new Runnable() {
                    public void run() {
                        android.content.SharedPreferences sp = a.getSharedPreferences("ui", 0);
                        java.util.Set<String> hid = new HashSet<>(sp.getStringSet("hiddenSearches", new HashSet<String>()));
                        hid.add(term);
                        sp.edit().putStringSet("hiddenSearches", hid).apply();
                        flash("Removed from recent searches");
                    }
                }));
            }
            Store.Space s = a.store.space();
            List<Store.Tab> tabs = new ArrayList<>(s.tabs);
            java.util.Collections.sort(tabs, new java.util.Comparator<Store.Tab>() {
                public int compare(Store.Tab x, Store.Tab y) { return Long.compare(y.lastActive, x.lastActive); }
            });
            int n = 0;
            for (final Store.Tab t : tabs) {
                if (Store.HOME.equals(t.url) || n++ >= 5) continue;
                out.add(new Cmd(0, Ui.prettyName(t.title, t.url), "§Open tabs", t.url, new Runnable() { public void run() { a.selectTab(t); } }));
            }
            for (Cmd c : actions()) out.add(new Cmd(c.icon, c.title, "§Actions", null, c.run));
            return out;
        }
        // (2) unit conversions: "10 km in miles", "180 lb to kg", "21 c to f"
        final String conv = convert(ql);
        if (conv != null) out.add(new Cmd(R.drawable.ic_copy, conv, "§Conversion", null, new Runnable() { public void run() { a.copy(conv.replaceFirst("^= ", "")); } }).fill(conv.replaceFirst("^= ", "")));
        // "15% of 80"
        java.util.regex.Matcher pm = java.util.regex.Pattern.compile("^([0-9.]+)\\s*%\\s*of\\s*([0-9.,]+)$").matcher(ql);
        if (pm.find()) {
            try {
                final String pv = calc(pm.group(1) + "*" + pm.group(2).replace(",", "") + "/100");
                if (pv != null) out.add(new Cmd(R.drawable.ic_copy, "= " + pv, "§Calculator", null, new Runnable() { public void run() { a.copy(pv); } }).fill(pv));
            } catch (Exception ignored) {}
        }
        // "days until christmas" / "days until 25 dec"
        final String du = daysUntil(ql);
        if (du != null) out.add(new Cmd(R.drawable.ic_history, du, "§Date", null, new Runnable() { public void run() { a.copy(du); } }));
        // a colour code: "#ff8800"
        if (q.matches("#?[0-9a-fA-F]{6}") && (q.startsWith("#") || q.matches(".*[a-fA-F].*"))) {
            final int col = (int) Long.parseLong(q.replace("#", ""), 16) | 0xFF000000;
            final String desc = "#" + q.replace("#", "").toUpperCase(Locale.ROOT) + " · rgb(" + ((col >> 16) & 255) + ", " + ((col >> 8) & 255) + ", " + (col & 255) + ")";
            out.add(new Cmd(R.drawable.ic_copy, "■ " + desc, "§Colour", null, new Runnable() { public void run() { a.copy(desc); } }));
        }
        // (3) "time in tokyo"
        final String tm = timeIn(ql);
        if (tm != null) out.add(new Cmd(R.drawable.ic_history, tm, "§Time", null, new Runnable() { public void run() { a.copy(tm); } }));
        // quick maths: "12*7+3" -> = 87 (tap to copy)
        if ((ql.matches("[0-9.,+\\-*/×÷x()%^ ]+") && ql.matches(".*[0-9].*[+\\-*/×÷x%^].*[0-9(].*")) || ql.matches(".*(sqrt|√|pi|π).*[0-9(].*|.*[0-9].*(pi|π).*|^(sqrt|√)\\s*\\(?[0-9.]+\\)?$")) {
            final String val = calc(ql);
            if (val != null) out.add(new Cmd(R.drawable.ic_copy, "= " + val, "§Calculator", null, new Runnable() { public void run() { a.copy(val); flash("Copied " + val); } }).fill(val));
        }
        // "? question" asks Tern's assistant straight away
        if (q.startsWith("?") && q.length() > 2) {
            final String question = q.substring(1).trim();
            out.add(new Cmd(R.drawable.ic_sparkle, "Ask Tern: " + question, "§Assistant", null, new Runnable() { public void run() { a.assistant.open(question, null); } }));
        }
        // @ shortcuts: "@yt", "@wiki cats" ...
        if ((q.startsWith("@") || q.startsWith("!")) && !q.contains(" ")) {
            String key = q.substring(1).toLowerCase(Locale.ROOT);
            for (final String[] sc : Store.SHORTCUTS) {
                if (!sc[0].startsWith(key) && !sc[1].toLowerCase(Locale.ROOT).startsWith(key)) continue;
                out.add(new Cmd(R.drawable.ic_search, "Search " + sc[1], "§Search shortcuts", null, new Runnable() {
                    public void run() { commandBar("@" + sc[0] + " "); }
                }));
            }
            if (!out.isEmpty()) return out;
        }
        final String url = a.toUrl(q);
        String[] sc = (q.startsWith("@") || q.startsWith("!")) && q.indexOf(' ') > 1 ? Store.shortcut(q.substring(1, q.indexOf(' '))) : null;
        boolean looksUrl = sc == null && !url.startsWith(a.store.engineUrl());
        String goTitle = sc != null ? "Search " + sc[1] + " for “" + q.substring(q.indexOf(' ') + 1).trim() + "”"
                : looksUrl ? "Go to " + q : "Search " + a.store.engineName() + " for “" + q + "”";
        Cmd goCmd = new Cmd(looksUrl ? R.drawable.ic_forward : R.drawable.ic_search, goTitle, "§Go", looksUrl ? url : null,
                new Runnable() { public void run() { a.go(q); } });
        // (7) hold "Search … for" to use a different search engine, just this once
        if (!looksUrl && sc == null) goCmd.hold(new Runnable() {
            public void run() {
                final String[] names = {"Google", "DuckDuckGo", "Bing", "Brave Search", "Ecosia", "YouTube", "Wikipedia"};
                final String[] bases = {"https://www.google.com/search?q=", "https://duckduckgo.com/?q=", "https://www.bing.com/search?q=", "https://search.brave.com/search?q=",
                        "https://www.ecosia.org/search?q=", "https://www.youtube.com/results?search_query=", "https://en.wikipedia.org/w/index.php?search="};
                choose("Search “" + q + "” with", names, new ChoiceHandler() { public void pick(int w) { a.go(bases[w] + Uri.encode(q)); } });
            }
        });
        out.add(goCmd);
        if (!looksUrl && sc == null && q.length() > 2) out.add(new Cmd(R.drawable.ic_sparkle, "Ask Tern “" + q + "”", "§Go", null, new Runnable() { public void run() { a.assistant.open(q, null); } }));
        if (!looksUrl && sc == null && !a.store.space().isPrivate) out.add(new Cmd(R.drawable.ic_lock, "Search in a private tab", "§Go", null, new Runnable() { public void run() { a.extras.openPrivateTab(url); } }));
        // settings by name: "shield", "dark", "cookies"…
        if (q.length() >= 3) {
            for (Object[] cat : CATEGORIES) {
                if (cat == null) continue;
                final String cname = (String) cat[0];
                if (cname.toLowerCase(Locale.ROOT).contains(ql)) out.add(new Cmd((Integer) cat[1], cname + " settings", "§Settings", null, new Runnable() { public void run() { settingsPage(); openCategory(cname, false); } }));
            }
        }
        // (5) one word: look it up
        if (!looksUrl && sc == null && q.matches("[\\p{L}'-]{3,24}")) out.add(new Cmd(R.drawable.ic_reader, "Define “" + q + "”", "§Go", null, new Runnable() { public void run() { a.go("https://www.google.com/search?q=" + Uri.encode("define " + q)); } }));
        // (4) look for it on the page you're on
        final Store.Tab onTab = a.currentTab();
        if (!looksUrl && sc == null && onTab != null && !Store.HOME.equals(onTab.url)) out.add(new Cmd(R.drawable.ic_search, "Find “" + q + "” on this page", "§Go", null, new Runnable() {
            public void run() { findText(q); }
        }));
        if (q.equals(sugQuery)) for (final String sug : sugList) {
            if (sug.equalsIgnoreCase(q)) continue;
            out.add(new Cmd(R.drawable.ic_search, sug, "§Suggestions", null, new Runnable() { public void run() { a.go(sug); } }).fill(sug));
        }
        Set<String> seen = new HashSet<>();
        for (Store.Space s : a.store.spaces) {
            if (s.locked && !a.unlocked.contains(s.id)) continue;
            for (final Store.Tab t : s.tabs) {
                if (Store.HOME.equals(t.url)) continue;
                if (contains(t.title, ql) || contains(t.url, ql)) {
                    if (seen.add(t.url)) out.add(new Cmd(0, Ui.prettyName(t.title, t.url), "§Open tabs", t.url, new Runnable() { public void run() { a.selectTab(t); } }));
                }
            }
        }
        for (final Store.Item bm : a.store.bookmarks) {
            if ((contains(bm.title, ql) || contains(bm.url, ql)) && seen.add(bm.url))
                out.add(new Cmd(0, Ui.prettyName(bm.title, bm.url), "§Bookmarks", bm.url, new Runnable() { public void run() { a.go(bm.url); } }));
            if (seen.size() > 40) break;
        }
        for (final Store.Fav f : a.store.space().favs) {
            if ((contains(f.title, ql) || contains(f.url, ql)) && seen.add(f.url))
                out.add(new Cmd(0, f.title, "§Favourites", f.url, new Runnable() { public void run() { openFav(f); } }));
        }
        int h = 0;
        for (final Store.Item it : a.store.history) {
            if (h >= 6) break;
            if ((contains(it.title, ql) || contains(it.url, ql)) && seen.add(it.url)) {
                h++;
                out.add(new Cmd(0, Ui.prettyName(it.title, it.url), "§History", it.url, new Runnable() { public void run() { a.go(it.url); } }));
            }
        }
        for (Cmd c : actions()) if (contains(c.title, ql)) out.add(new Cmd(c.icon, c.title, "§Actions", null, c.run));
        return out;
    }

    private static boolean contains(String s, String q) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(q);
    }

    // ------------------------------------------------------------------ menu

    /**
     * The page menu, like Safari's: the site and its privacy summary at the top, four big buttons, then short
     * grouped lists. Everything else is one tap away in "More actions" (the Command Bar).
     */
    void menuSheet() {
        final View[] holder = new View[1];
        final Store.Tab t = a.currentTab();
        final boolean home = t == null || Store.HOME.equals(t.url);
        final WebView w = a.currentWebView();
        List<Cmd> all = actions();
        final java.util.Map<String, Cmd> by = new java.util.HashMap<>();
        for (Cmd cmd : all) by.put(cmd.title, cmd);
        LinearLayout c = Ui.col(a);

        // header: the site, and what Shield blocked on it
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(4), 0, 0, Ui.dp(12));
        head.addView(home ? Ui.icon(a, R.drawable.ic_plus, Ui.MUTED, 24) : favicon(t.url, Ui.prettyName(t.title, t.url), 28), Ui.lp(Ui.dp(30), Ui.dp(30)));
        LinearLayout ht = Ui.col(a);
        ht.setPadding(Ui.dp(12), 0, Ui.dp(8), 0);
        ht.addView(Ui.single(Ui.text(a, home ? "New tab" : Ui.prettyName(t.title, t.url), 16, Ui.TEXT, true)));
        if (!home) {
            final boolean insecure = t.url.startsWith("http:");
            final TextView hostLine = Ui.single(Ui.text(a, insecure ? "Not secure · " + Ui.host(t.url) : Ui.host(t.url), 13, insecure ? 0xFFFF453A : Ui.MUTED, false));
            ht.addView(hostLine);
            // how long it takes to read (articles)
            if (w != null) w.evaluateJavascript("(function(){var m=document.querySelector('article')||document.querySelector('main');if(!m)return 0;return (m.innerText||'').split(/\\s+/).length})()", new ValueCallback<String>() {
                public void onReceiveValue(String v) {
                    try { int words = Integer.parseInt(v.trim()); if (words > 350) hostLine.setText(hostLine.getText() + " · " + Math.max(1, Math.round(words / 230f)) + " min read"); } catch (Exception ignored) {}
                }
            });
        }
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!home) {
            int[] st = a.statsFor(t.id);
            boolean off = a.store.shieldAllow.contains(Ui.host(t.url)) || a.store.shieldLevel == 0;
            LinearLayout sh = Ui.row(a);
            sh.setPadding(Ui.dp(10), 0, Ui.dp(12), 0);
            sh.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 16)));
            sh.addView(Ui.icon(a, R.drawable.ic_shield, off ? Ui.MUTED : a.accent(), 16));
            TextView sn = Ui.text(a, off ? "Off" : String.valueOf(st[0] + st[1] + st[2]), 13.5f, off ? Ui.MUTED : Ui.TEXT, true);
            sn.setPadding(Ui.dp(6), 0, 0, 0);
            sh.addView(sn);
            sh.setContentDescription("Shield: " + (off ? "off for this site" : (st[0] + st[1] + st[2]) + " blocked"));
            click(sh, new Runnable() { public void run() { a.removeOverlay(holder[0]); shieldSheet(); } });
            head.addView(sh, Ui.lp(-2, Ui.dp(32)));
        }
        if (!home) {
            head.setBackground(Ui.ripple(Ui.round(0x00000000, 14)));
            head.setContentDescription("Site settings for " + Ui.host(t.url));
            click(head, new Runnable() { public void run() { a.removeOverlay(holder[0]); pageInfo(Ui.host(t.url)); } });
            // (49) a reminder when you've changed how this site works
            JSONObject sc = a.store.siteIfAny(Ui.host(t.url));
            boolean changed = a.store.shieldAllow.contains(Ui.host(t.url)) || (sc != null && (!sc.optBoolean("cookies", true) || !sc.optBoolean("lift", true) || sc.optBoolean("light")));
            if (changed) {
                TextView ch = Ui.text(a, "Your fixes are on for this site", 12.5f, a.accent(), false);
                ch.setPadding(0, Ui.dp(2), 0, 0);
                ht.addView(ch);
            }
        }
        // Settings, one tap from every page
        ImageButton gear = Ui.iconButton(a, R.drawable.ic_settings, Ui.TEXT2, 0, 36, "Settings");
        gear.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 18)));
        click(gear, new Runnable() { public void run() { a.removeOverlayNow(holder[0]); settingsPage(); } });
        head.addView(gear, Ui.margins(Ui.lp(Ui.dp(36), Ui.dp(36)), 8, 0, 0, 0));
        c.addView(head, Ui.lp(-1, -2));

        // four big buttons
        List<Object[]> big = new ArrayList<>();
        if (!a.wide) {
            final boolean canFwd = w != null && w.canGoForward();
            if (canFwd) big.add(new Object[]{R.drawable.ic_forward, "Forward", new Runnable() { public void run() { WebView x = a.currentWebView(); if (x != null) x.goForward(); } }});
            else big.add(new Object[]{R.drawable.ic_plus, "New tab", new Runnable() { public void run() { a.newTab(); } }});
            if (!home) big.add(new Object[]{R.drawable.ic_share, "Share", new Runnable() { public void run() { a.share(t.url, t.title); } }});
        }
        if (!home) {
            final boolean bm = bookmarked(t.url);
            big.add(new Object[]{R.drawable.ic_star, bm ? "Saved" : "Bookmark", new Runnable() { public void run() { toggleBookmark(); } }});
            if (a.wide) big.add(new Object[]{R.drawable.ic_reader, "Read later", new Runnable() { public void run() { a.extras.addToReadingList(t.title, t.url); } }});
            big.add(new Object[]{R.drawable.ic_search, "Find", new Runnable() { public void run() { findBar(); } }});
            if (a.wide) big.add(new Object[]{R.drawable.ic_sparkle, "Ask Tern", new Runnable() { public void run() { a.assistant.open(null, null); } }});
        } else {
            big.add(new Object[]{R.drawable.ic_history, "History", new Runnable() { public void run() { libraryPage(3); } }});
            big.add(new Object[]{R.drawable.ic_star, "Bookmarks", new Runnable() { public void run() { libraryPage(4); } }});
            big.add(new Object[]{R.drawable.ic_sparkle, "Ask Tern", new Runnable() { public void run() { a.assistant.open(null, null); } }});
        }
        LinearLayout qr = Ui.row(a);
        for (int k = 0; k < Math.min(4, big.size()); k++) {
            final Object[] q = big.get(k);
            LinearLayout tile = Ui.col(a);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(0, Ui.dp(13), 0, Ui.dp(11));
            tile.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 14)));
            tile.addView(Ui.icon(a, (Integer) q[0], a.accent(), 21));
            TextView tl = Ui.single(Ui.text(a, (String) q[1], 12, Ui.TEXT2, false));
            tl.setPadding(Ui.dp(2), Ui.dp(6), Ui.dp(2), 0);
            tl.setGravity(Gravity.CENTER);   // centred under its icon (it fills the tile's width)
            tile.addView(tl, Ui.lp(-1, -2));
            click(tile, new Runnable() { public void run() { a.removeOverlay(holder[0]); ((Runnable) q[2]).run(); } });
            qr.addView(tile, Ui.margins(new LinearLayout.LayoutParams(0, -2, 1f), 3, 0, 3, 0));
        }
        c.addView(qr, Ui.margins(Ui.lp(-1, -2), -3, 0, -3, 10));

        // grouped lists
        String[][] groups = home
                ? new String[][]{{"New tab", "Reopen closed tab", "Tab overview"}, {"Dark pages on", "Dark pages off", "Burn"}, {"Reading list", "Library", "Customise start page", "Settings"}}
                : new String[][]{
                        {"Reader mode", "Translate page", "Show original", "Text size", a.wide ? null : "Ask Tern", a.wide ? null : "Add to reading list"},
                        {"Listen to this page", "Stop reading aloud", "Summarise this page", "Playback speed"},
                        {"Copy link", "Share a screenshot", "Save for offline", "Print or save as PDF", "Add to favourites", "Remove from favourites"},
                        {"Pin tab", "Unpin tab", "Mute tab", "Unmute tab", "Desktop site", "Mobile site", "Show site in light", "Show site in dark", "Split view", "Close split view", "Extensions"},
                        {"Fix this site", "Time Machine", "Page info", "Add to Home screen", "Zen view", "Dark pages on", "Dark pages off", "Burn", "Library", "Settings"}};
        for (String[] g : groups) {
            LinearLayout card = Ui.col(a);
            card.setBackground(Ui.round(Ui.CARD2, 14));
            card.setPadding(0, Ui.dp(2), 0, Ui.dp(2));
            int n = 0;
            for (String name : g) {
                if (name == null) continue;
                final Cmd cmd = by.get(name);
                if (cmd == null) continue;
                if (n++ > 0) {
                    View d = new View(a);
                    d.setBackgroundColor(Ui.DIVIDER);
                    card.addView(d, Ui.margins(Ui.lp(-1, Math.max(1, Ui.dp(0.7f))), 16, 0, 0, 0));
                }
                card.addView(menuRow(cmd.icon, name.equals("Page info") ? "Site settings" : name.equals("Add to reading list") ? "Read later" : cmd.title, Ui.TEXT, new Runnable() { public void run() { a.removeOverlay(holder[0]); cmd.run.run(); } }));
            }
            if (n > 0) c.addView(card, Ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));
        }
        TextView more = Ui.text(a, "More actions", 15, a.accent(), false);
        more.setGravity(Gravity.CENTER);
        more.setPadding(0, Ui.dp(10), 0, Ui.dp(4));
        click(more, new Runnable() { public void run() { a.removeOverlay(holder[0]); commandBar(""); } });
        c.addView(more, Ui.lp(-1, -2));
        holder[0] = sheet(c);
    }

    // ------------------------------------------------------------------ listen (read aloud) from any page

    private TextToSpeech pageTts;
    private View listenPill;

    /** Reads some text out loud (selected text), with the same Stop pill. */
    void speakText(final String text) {
        stopPageListen();
        showListenPill();
        pageTts = new TextToSpeech(a, new TextToSpeech.OnInitListener() {
            public void onInit(int st) {
                if (st != TextToSpeech.SUCCESS || pageTts == null) { stopPageListen(); return; }
                pageTts.setLanguage(Locale.getDefault());
                pageTts.setSpeechRate(ttsRate);
                pageTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    public void onStart(String id) {}
                    public void onError(String id) {}
                    public void onDone(String id) { a.ui.post(new Runnable() { public void run() { stopPageListen(); } }); }
                });
                pageTts.speak(text.length() > 3900 ? text.substring(0, 3900) : text, TextToSpeech.QUEUE_FLUSH, null, "last");
            }
        });
    }


    boolean listening() { return listenPill != null && listenPill.getParent() != null; }

    /** Reads the page's article out loud, with a small pill to stop it. */
    void listenPage() {
        final WebView w = a.currentWebView();
        if (w == null) return;
        w.evaluateJavascript("(function(){var m=document.querySelector('article')||document.querySelector('main')||document.body;return (m.innerText||'').slice(0,60000)})()", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                final String text;
                try { text = new org.json.JSONArray("[" + v + "]").getString(0).trim(); } catch (Exception e) { flash("Nothing to read here"); return; }
                if (text.length() < 40) { flash("Nothing to read here"); return; }
                showListenPill();
                pageTts = new TextToSpeech(a, new TextToSpeech.OnInitListener() {
                    public void onInit(int status) {
                        if (status != TextToSpeech.SUCCESS || pageTts == null) { stopPageListen(); flash("Read aloud isn't available"); return; }
                        pageTts.setLanguage(Locale.getDefault());
                        pageTts.setSpeechRate(ttsRate);
                        pageTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                            public void onStart(String id) {}
                            public void onError(String id) {}
                            public void onDone(String id) { if ("last".equals(id)) a.ui.post(new Runnable() { public void run() { stopPageListen(); } }); }
                        });
                        // speak in chunks (engines limit one utterance to about 4000 characters)
                        String[] paras = text.split("\\n+");
                        StringBuilder chunk = new StringBuilder();
                        int n = 0;
                        for (int i = 0; i < paras.length; i++) {
                            if (chunk.length() + paras[i].length() > 3500 && chunk.length() > 0) {
                                pageTts.speak(chunk.toString(), TextToSpeech.QUEUE_ADD, null, "c" + (n++));
                                chunk.setLength(0);
                            }
                            chunk.append(paras[i]).append(".\n");
                        }
                        pageTts.speak(chunk.toString(), TextToSpeech.QUEUE_ADD, null, "last");
                    }
                });
            }
        });
    }

    private void showListenPill() {
        if (listenPill != null) MainActivity.detach(listenPill);
        LinearLayout pill = Ui.row(a);
        pill.setPadding(Ui.dp(16), 0, Ui.dp(6), 0);
        pill.setBackground(Ui.round(0xF01C1C1F, 22));
        pill.setElevation(Ui.dp(8));
        pill.addView(Ui.icon(a, R.drawable.ic_play, a.accent(), 16));
        final TextView t = Ui.text(a, "Reading aloud" + (ttsRate == 1f ? "" : " · " + ttsRate + "×"), 14, 0xFFF2F2F3, true);
        t.setPadding(Ui.dp(10), Ui.dp(12), Ui.dp(10), Ui.dp(12));
        click(t, new Runnable() {   // tap to change the speed
            public void run() {
                ttsRate = ttsRate >= 1.5f ? 0.75f : ttsRate + 0.25f;
                if (pageTts != null) pageTts.setSpeechRate(ttsRate);
                t.setText("Reading aloud · " + ttsRate + "×");
            }
        });
        pill.addView(t);
        TextView stop = Ui.text(a, "Stop", 14, a.accent(), true);
        stop.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        click(stop, new Runnable() { public void run() { stopPageListen(); } });
        pill.addView(stop);
        FrameLayout.LayoutParams lp = Ui.flp(-2, Ui.dp(44), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = a.barInset() + Ui.dp(8);
        a.chipLayer.addView(pill, lp);
        listenPill = pill;
        pill.setAlpha(0f);
        pill.animate().alpha(1f).setDuration(Ui.d(200)).start();
    }

    void stopPageListen() {
        if (pageTts != null) { try { pageTts.stop(); pageTts.shutdown(); } catch (Exception ignored) {} pageTts = null; }
        if (listenPill != null) { MainActivity.detach(listenPill); listenPill = null; }
    }

    /** A quick −/+ for this site's text size, applied live and remembered for the site. */
    void textSizeSheet() {
        final Store.Tab t = a.currentTab();
        final WebView w = a.currentWebView();
        if (t == null || w == null) return;
        final String host = Ui.host(t.url);
        final JSONObject site = a.store.site(host);
        final int[] z = {site.optInt("zoom") > 0 ? site.optInt("zoom") : a.store.textScale};
        LinearLayout c = Ui.col(a);
        c.addView(Ui.text(a, "Text size on " + host, 17, Ui.TEXT, true));
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, Ui.dp(18), 0, Ui.dp(8));
        final TextView val = Ui.text(a, z[0] + "%", 22, Ui.TEXT, true);
        val.setGravity(Gravity.CENTER);
        final Runnable apply = new Runnable() {
            public void run() {
                val.setText(z[0] + "%");
                w.getSettings().setTextZoom(z[0]);
                try { if (z[0] == a.store.textScale) site.remove("zoom"); else site.put("zoom", z[0]); } catch (Exception ignored) {}
                a.store.save();
            }
        };
        TextView minus = Ui.pillButton(a, "A−", Ui.CHIP, Ui.TEXT);
        click(minus, new Runnable() { public void run() { z[0] = Math.max(50, z[0] - 10); apply.run(); } });
        TextView plus = Ui.pillButton(a, "A+", Ui.CHIP, Ui.TEXT);
        click(plus, new Runnable() { public void run() { z[0] = Math.min(250, z[0] + 10); apply.run(); } });
        row.addView(minus, Ui.lp(Ui.dp(84), Ui.dp(48)));
        row.addView(val, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(plus, Ui.lp(Ui.dp(84), Ui.dp(48)));
        c.addView(row, Ui.lp(-1, -2));
        TextView reset = Ui.text(a, "Reset to default", 15, a.accent(), false);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(0, Ui.dp(10), 0, 0);
        click(reset, new Runnable() { public void run() { z[0] = a.store.textScale; apply.run(); } });
        c.addView(reset, Ui.lp(-1, -2));
        sheet(c);
    }

    // ------------------------------------------------------------------ fix this site

    /**
     * One place to sort out a site that misbehaves: the usual suspects (Shield, hidden cookie pop-ups, buttons
     * moved above the toolbar, desktop/mobile) as switches for this site only, plus unstick and reload.
     */
    void fixSite() {
        final Store.Tab t = a.currentTab();
        if (t == null || Store.HOME.equals(t.url)) { flash("Open a site first"); return; }
        final String host = Ui.host(t.url);
        final JSONObject site = a.store.site(host);
        final View[] holder = new View[1];
        LinearLayout c = Ui.col(a);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(4), 0, 0, Ui.dp(6));
        head.addView(favicon(t.url, Ui.prettyName(t.title, t.url), 28), Ui.lp(Ui.dp(30), Ui.dp(30)));
        LinearLayout ht = Ui.col(a);
        ht.setPadding(Ui.dp(12), 0, 0, 0);
        ht.addView(Ui.text(a, "Is " + host + " not working?", 17, Ui.TEXT, true));
        ht.addView(Ui.text(a, "Try these one at a time. Each one only affects this site, and the page reloads.", 13, Ui.MUTED, false));
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(head, Ui.lp(-1, -2));
        final Runnable reload = new Runnable() { public void run() { WebView w = a.currentWebView(); if (w != null) w.reload(); a.refreshChrome(); } };
        LinearLayout list = Ui.col(a);
        list.setBackground(Ui.round(Ui.CARD2, 14));
        list.setPadding(Ui.dp(14), Ui.dp(2), Ui.dp(14), Ui.dp(2));
        int[] stf = a.statsFor(t.id);
        int blockedN = stf[0] + stf[1] + stf[2];
        list.addView(switchRow("Shield", (blockedN > 0 ? "Blocked " + blockedN + " things on this page. " : "") + "Most broken sites work with it off", !a.store.shieldAllow.contains(host), new Toggled() {
            public void set(boolean on) { if (on) a.store.shieldAllow.remove(host); else a.store.shieldAllow.add(host); a.store.save(); reload.run(); }
        }));
        list.addView(Ui.divider(a));
        list.addView(switchRow("Hide cookie pop-ups", "Turn off if the site waits for a cookie answer you can't see", site.optBoolean("cookies", true), new Toggled() {
            public void set(boolean on) { try { site.put("cookies", on); } catch (Exception ignored) {} a.store.save(); reload.run(); }
        }));
        list.addView(Ui.divider(a));
        list.addView(switchRow("Move site buttons above the toolbar", "Turn off if parts of the page look out of place", site.optBoolean("lift", true), new Toggled() {
            public void set(boolean on) { try { site.put("lift", on); } catch (Exception ignored) {} a.store.save(); a.liftPages(); reload.run(); }
        }));
        list.addView(Ui.divider(a));
        final boolean desk = a.desktopTabs.contains(t.id);
        list.addView(switchRow("Desktop site", "Some sites only work properly in their desktop version", desk, new Toggled() {
            public void set(boolean on) { a.setDesktop(t, on); }
        }));
        list.addView(Ui.divider(a));
        list.addView(switchRow("Let me select and copy text", "For sites that stop you selecting, copying or right-clicking", site.optBoolean("copy"), new Toggled() {
            public void set(boolean on) { try { site.put("copy", on); } catch (Exception ignored) {} a.store.save(); reload.run(); }
        }));
        c.addView(list, Ui.lp(-1, -2));
        boolean anyFix = a.store.shieldAllow.contains(host) || !site.optBoolean("cookies", true) || !site.optBoolean("lift", true) || site.optBoolean("copy") || site.optBoolean("light");
        if (anyFix) {
            TextView reset = Ui.text(a, "Undo all fixes for " + host, 14.5f, a.accent(), false);
            reset.setGravity(Gravity.CENTER);
            reset.setPadding(0, Ui.dp(12), 0, 0);
            click(reset, new Runnable() {
                public void run() {
                    a.removeOverlay(holder[0]);
                    a.store.shieldAllow.remove(host);
                    site.remove("cookies"); site.remove("lift"); site.remove("copy"); site.remove("light");
                    a.store.save();
                    reload.run();
                    flash("Back to normal for " + host);
                }
            });
            c.addView(reset, Ui.lp(-1, -2));
        }
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(12), 0, 0);
        TextView un = Ui.pillButton(a, "Unstick page", Ui.CHIP, Ui.TEXT);
        click(un, new Runnable() {
            public void run() {
                a.removeOverlay(holder[0]);
                WebView w = a.currentWebView();
                if (w != null) w.evaluateJavascript("window.__ternUnstick?window.__ternUnstick(false):0", new android.webkit.ValueCallback<String>() {
                    public void onReceiveValue(String v) { flash("0".equals(v) || "null".equals(v) ? "Nothing was in the way" : "Page unstuck"); }
                });
            }
        });
        btns.addView(un, new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
        TextView rl = Ui.pillButton(a, "Reload", a.accent(), Ui.ON_ACCENT);
        click(rl, new Runnable() { public void run() { a.removeOverlay(holder[0]); reload.run(); } });
        btns.addView(rl, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 10, 0, 0, 0));
        c.addView(btns, Ui.lp(-1, -2));
        LinearLayout more = Ui.col(a);
        more.setPadding(0, Ui.dp(6), 0, 0);
        more.addView(actionRow(R.drawable.ic_close, "Clear this site's cookies and data", "Signs you out of " + host + "; your history stays", new Runnable() {
            public void run() { a.removeOverlay(holder[0]); a.clearSiteData(host); flash("Cleared " + host); reload.run(); }
        }));
        more.addView(actionRow(R.drawable.ic_share, "Open in another browser", "If nothing else works", new Runnable() {
            public void run() { a.removeOverlay(holder[0]); a.openElsewhere(t.url); }
        }));
        c.addView(more, Ui.lp(-1, -2));
        holder[0] = sheet(c);
    }

    // ------------------------------------------------------------------ what's new

    /** After an update, a short note on what changed and where things moved (once per version). */
    void whatsNew() { whatsNew(false); }

    void whatsNew(boolean force) {
        String v;
        try { v = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; } catch (Exception e) { return; }
        android.content.SharedPreferences sp = a.getSharedPreferences("ui", 0);
        String seen = sp.getString("seenVersion", "");
        sp.edit().putString("seenVersion", v).apply();
        if (!force && (seen.isEmpty() || seen.equals(v) || !sp.getBoolean("showWhatsNew", true))) return;   // first install, nothing new, or turned off
        String[][] items = {
                {"Back takes you where you were", "On the first page of a tab you opened from a link, Back (the gesture, the toolbar button or the keyboard) closes it and returns to the tab you came from, like Safari, with Undo if you didn't mean it. Sign-in pop-ups open next to their page and bring you straight back when they finish."},
                {"Email, phone and map links", "Hold an email address, phone number or address on a page to send an email, call, text, open it in Maps or copy it. Typing mailto:, tel: or geo: in the address bar opens the right app, and addresses like example.com?q=1 are no longer searched for."},
                {"Better with a keyboard", "Enter in Find in page goes to the next match instead of skipping one (Shift+Enter goes back), Enter in the address bar loads once, and there are new shortcuts: Ctrl+[ and Ctrl+] for back and forward, Ctrl+N for a new tab, Ctrl+Shift+N for a private tab, and Ctrl+Page Up / Page Down to change tab."},
                {"Small things", "Pull to refresh keeps turning until the page is back, the Undo bar waits while your finger is on it, Find in page closes when you switch tab, dismissing a location request no longer leaves the page waiting, and a page that runs out of memory in the background no longer takes another tab's page with it."}};
        LinearLayout c = Ui.col(a);
        c.addView(Ui.text(a, "What's new in Tern " + v, 20, Ui.TEXT, true));
        for (String[] it : items) {
            LinearLayout r = Ui.col(a);
            r.setPadding(0, Ui.dp(14), 0, 0);
            r.addView(Ui.text(a, it[0], 15.5f, Ui.TEXT, true));
            TextView d = Ui.text(a, it[1], 14, Ui.TEXT2, false);
            d.setPadding(0, Ui.dp(3), 0, 0);
            r.addView(d);
            c.addView(r);
        }
        final View[] holder = new View[1];
        final android.content.SharedPreferences wsp = a.getSharedPreferences("ui", 0);
        c.addView(switchRow("Show this after updates", null, wsp.getBoolean("showWhatsNew", true), new Toggled() { public void set(boolean on) { wsp.edit().putBoolean("showWhatsNew", on).apply(); } }), Ui.margins(Ui.lp(-1, -2), 0, 14, 0, 0));
        TextView ok = Ui.pillButton(a, "Continue", a.accent(), Ui.ON_ACCENT);
        click(ok, new Runnable() { public void run() { a.removeOverlay(holder[0]); } });
        c.addView(ok, Ui.margins(Ui.lp(-1, Ui.dp(48)), 0, 20, 0, 0));
        holder[0] = sheet(c);
    }

    // ------------------------------------------------------------------ shield

    void setSiteShield(String host, boolean on) {
        if (on) a.store.shieldAllow.remove(host); else a.store.shieldAllow.add(host);
        WebView w = a.currentWebView();
        if (w != null) w.reload();
        a.refreshChrome();
    }

    void shieldSheet() {
        final Store.Tab t = a.currentTab();
        final String host = t == null || Store.HOME.equals(t.url) ? "" : Ui.host(t.url);
        int[] s = t == null ? new int[3] : a.statsFor(t.id);
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        LinearLayout head = Ui.row(a);
        LinearLayout ht = Ui.col(a);
        ht.addView(Ui.text(a, "Shield", 20, Ui.TEXT, true));
        TextView hs = Ui.text(a, host.isEmpty() ? "Protecting every site you visit" : host, 13, Ui.MUTED, false);
        hs.setPadding(0, Ui.dp(4), 0, 0);
        ht.addView(hs);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!host.isEmpty()) {
            Toggle sw = toggle(!a.store.shieldAllow.contains(host) && a.store.shieldLevel > 0);
            sw.setContentDescription("Shield on for this site");
            sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(android.widget.CompoundButton b, boolean on) { setSiteShield(host, on); }
            });
            head.addView(sw);
        }
        c.addView(head);
        LinearLayout tiles = Ui.row(a);
        String[] labels = {"Ads", "Trackers", "Pop-ups"};
        for (int i = 0; i < 3; i++) {
            LinearLayout tile = Ui.col(a);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView num = Ui.text(a, String.valueOf(s[i]), 26, a.accent(), true);
            num.setGravity(Gravity.CENTER);
            tile.addView(num, Ui.lp(-1, -2));
            TextView l = Ui.text(a, labels[i], 12, Ui.MUTED, false);
            l.setPadding(0, Ui.dp(6), 0, 0);
            l.setGravity(Gravity.CENTER);
            tile.addView(l, Ui.lp(-1, -2));
            tiles.addView(tile, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        c.addView(tiles, Ui.margins(Ui.lp(-1, -2), 0, 24, 0, 18));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Block cookie banners", null, a.store.cookieBanners, new Toggled() { public void set(boolean on) { a.store.cookieBanners = on; } }));
        c.addView(switchRow("Upgrade to HTTPS", null, a.store.httpsUpgrade, new Toggled() { public void set(boolean on) { a.store.httpsUpgrade = on; } }));
        c.addView(switchRow("Block third-party cookies", null, a.store.block3pCookies, new Toggled() { public void set(boolean on) { a.store.block3pCookies = on; a.applySettingsToAll(); } }));
        LinearLayout links = Ui.row(a);
        links.setPadding(0, Ui.dp(10), 0, 0);
        if (!host.isEmpty()) {
            TextView boost = Ui.text(a, "Boost this site", 14, a.accent(), true);
            boost.setPadding(0, Ui.dp(10), Ui.dp(10), Ui.dp(10));
            click(boost, new Runnable() { public void run() { a.removeOverlay(holder[0]); boostEditor(host); } });
            links.addView(boost);
        }
        links.addView(Ui.space(a));
        TextView report = Ui.text(a, "Privacy report", 14, a.accent(), true);
        report.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        click(report, new Runnable() { public void run() { a.removeOverlay(holder[0]); privacyReport(); } });
        links.addView(report);
        TextView more = Ui.text(a, "Settings", 14, a.accent(), true);
        more.setPadding(Ui.dp(10), Ui.dp(10), 0, Ui.dp(10));
        click(more, new Runnable() { public void run() { a.removeOverlay(holder[0]); settingsPage(); } });
        links.addView(more);
        c.addView(links);
        holder[0] = sheet(c);
    }

    void updateFilters() {
        a.toast("Updating filter lists…");
        new Thread(new Runnable() {
            public void run() {
                final String msg = a.shield.update(a.store.customLists);
                a.ui.post(new Runnable() { public void run() { a.toast(msg); } });
            }
        }).start();
    }

    // ------------------------------------------------------------------ settings

    static String archiveLabel(int h) {
        if (h <= 0) return "Never";
        if (h < 24) return h + " hours";
        if (h == 24) return "24 hours";
        return (h / 24) + " days";
    }

    private View settingsView;
    boolean quietPage;

    private String openCategory;
    private View categoryView;
    private final java.util.LinkedHashMap<String, List<View>> settingGroups = new java.util.LinkedHashMap<>();

    /** iOS Settings: each part of Settings is a row with a coloured icon that opens its own page. */
    /** Settings, simplified: seven places instead of seventeen. Each holds the old sections as sub-headings. */
    private static final Object[][] CATEGORIES = {
            {"Toolbar & gestures", R.drawable.ic_sidebar, 0xFF5E5CE6}, {"Appearance", R.drawable.ic_eye, 0xFF0A84FF},
            null,
            {"Privacy & security", R.drawable.ic_shield, 0xFF34C759}, {"General", R.drawable.ic_settings, 0xFF8E8E93},
            {"Assistant & extensions", R.drawable.ic_sparkle, 0xFFAF52DE},
            null,
            {"Sync & updates", R.drawable.ic_sync, 0xFF32ADE6}, {"About", R.drawable.ic_info, 0xFF8E8E93}};

    /** Which of the seven each section of settings belongs to. */
    private static final String[][] SETTING_GROUPS = {
            {"Layout", "Toolbar & gestures"}, {"Smart swipes", "Toolbar & gestures"},
            {"Appearance", "Appearance"}, {"Accessibility", "Appearance"},
            {"Shield", "Privacy & security"}, {"Privacy", "Privacy & security"}, {"Passwords & autofill", "Privacy & security"},
            {"General", "General"}, {"Browser", "General"}, {"Media", "General"}, {"Wellbeing", "General"},
            {"Assistant", "Assistant & extensions"}, {"Extensions & Boosts", "Assistant & extensions"},
            {"Sync", "Sync & updates"}, {"Updates", "Sync & updates"}, {"About", "About"}};

    void settingsPage() {
        // build every setting as before, then sort them into categories
        final LinearLayout all = Ui.col(a);
        fillSettings(all);
        settingGroups.clear();
        categoryRows.clear();
        settingsDetail = null;
        List<View> top = new ArrayList<>();
        String cur = null;
        List<View> kids = new ArrayList<>();
        for (int i = 0; i < all.getChildCount(); i++) kids.add(all.getChildAt(i));
        all.removeAllViews();
        for (View v : kids) {
            if ("section".equals(v.getTag()) && v instanceof TextView) {
                String sec = String.valueOf(((TextView) v).getText());
                // section() may upper-case its label: match names ignoring case
                String group = null;
                for (String[] g : SETTING_GROUPS) if (g[0].equalsIgnoreCase(sec)) { sec = g[0]; group = g[1]; }
                if (group == null) group = sec;
                cur = group;
                if (!settingGroups.containsKey(cur)) settingGroups.put(cur, new ArrayList<View>());
                // inside a group, the old sections become sub-headings (not for the group's own name)
                if (!sec.equalsIgnoreCase(group)) settingGroups.get(cur).add(section(sec));
                continue;
            }
            if (cur == null) top.add(v); else settingGroups.get(cur).add(v);
        }
        final LinearLayout c = Ui.col(a);
        for (View v : top) c.addView(v);
        c.addView(settingsSearch());
        // the thing people change most, right at the top
        c.addView(section(" "));
        c.addView(categoryLink("Customise toolbar", "Choose the buttons, folded and unfolded", R.drawable.ic_sidebar, 0xFFFF9F0A, new Runnable() { public void run() { toolbarEditor(a.wide); } }));
        boolean first = true;
        LinearLayout card = null;
        java.util.Set<String> shown = new HashSet<>();
        for (Object[] cat : CATEGORIES) {
            if (cat == null) { card = null; continue; }
            final String name = (String) cat[0];
            if (!settingGroups.containsKey(name)) continue;
            shown.add(name);
            if (card == null) { c.addView(section(" ")); first = false; }
            card = card == null ? new LinearLayout(a) : card;
            c.addView(categoryRow(name, (Integer) cat[1], (Integer) cat[2]));
        }
        // anything not in the list above still gets a row
        boolean extra = false;
        for (String name : settingGroups.keySet()) {
            if (shown.contains(name)) continue;
            if (!extra) { c.addView(section(" ")); extra = true; }
            c.addView(categoryRow(name, R.drawable.ic_settings, 0xFF8E8E93));
        }
        if (a.wide) { settingsWide(c); return; }
        settingsView = page("Settings", c, null);
    }

    private LinearLayout settingsDetail;
    private final java.util.Map<String, View> categoryRows = new java.util.HashMap<>();

    /** Unfolded: the list of categories on the left and the chosen one on the right, using the whole screen. */
    private void settingsWide(LinearLayout list) {
        final LinearLayout p = Ui.col(a);
        p.setBackgroundColor(Ui.BG);
        p.setClickable(true);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(6), Ui.dp(8), Ui.dp(12), Ui.dp(4));
        ImageButton back = Ui.iconButton(a, R.drawable.ic_back, a.accent(), 0, 48, "Close Settings");
        click(back, new Runnable() { public void run() { a.removeOverlay(p); } });
        head.addView(back);
        TextView t = Ui.text(a, "Settings", 28, Ui.TEXT, true);
        t.setPadding(Ui.dp(6), 0, 0, 0);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        p.addView(head, Ui.lp(-1, -2));
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.TOP);
        ScrollView left = new ScrollView(a);
        left.setVerticalScrollBarEnabled(false);
        groupIntoCards(list);
        list.setPadding(Ui.dp(16), 0, Ui.dp(8), Ui.dp(32));
        left.addView(list);
        int lw = Math.max(Ui.dp(300), Math.min(Ui.dp(380), (int) (a.getResources().getDisplayMetrics().widthPixels * 0.36f)));
        row.addView(left, new LinearLayout.LayoutParams(lw, -1));
        ScrollView right = new ScrollView(a);
        right.setVerticalScrollBarEnabled(false);
        settingsDetail = Ui.col(a);
        settingsDetail.setPadding(Ui.dp(12), 0, Ui.dp(24), Ui.dp(48));
        right.addView(settingsDetail);
        row.addView(right, new LinearLayout.LayoutParams(0, -1, 1f));
        p.addView(row, new LinearLayout.LayoutParams(-1, 0, 1f));
        a.pushOverlay(p);
        if (!quietPage) a.slideIn(p);
        settingsView = p;
        if (openCategory == null) {
            // unfolded, Settings opens where you last were
            String last = a.getSharedPreferences("ui", 0).getString("lastSettings", "");
            if (settingGroups.containsKey(last)) showCategoryWide(last);
            else for (Object[] cat : CATEGORIES) if (cat != null && settingGroups.containsKey(cat[0])) { showCategoryWide((String) cat[0]); break; }
        }
    }

    private void showCategoryWide(String name) {
        List<View> views = settingGroups.get(name);
        if (views == null || settingsDetail == null) return;
        openCategory = name;
        a.getSharedPreferences("ui", 0).edit().putString("lastSettings", name).apply();
        settingsDetail.removeAllViews();
        TextView t = Ui.text(a, name, 22, Ui.TEXT, true);
        t.setPadding(Ui.dp(4), Ui.dp(6), 0, 0);
        settingsDetail.addView(t);
        LinearLayout body = Ui.col(a);
        if (views.isEmpty() || !"section".equals(views.get(0).getTag())) body.addView(section(" "));
        for (View v : views) { MainActivity.detach(v); body.addView(v); }
        groupIntoCards(body);
        settingsDetail.addView(body, Ui.lp(-1, -2));
        for (java.util.Map.Entry<String, View> e : categoryRows.entrySet())
            e.getValue().setBackground(Ui.ripple(e.getKey().equals(name) ? Ui.round(Ui.SEL, 10) : null));
    }

    /** What's inside each group, under its name. */
    private String groupHint(String name) {
        switch (name) {
            case "Sync & updates":
                // live: an update waiting, or how sync is doing
                if (a.updater != null && a.updater.ready() != null) return "Tern " + a.updater.readyName() + " is ready to install";
                if (a.sync != null && a.sync.on()) return "Sync: " + a.sync.status();
                return "Your devices, app updates";
            case "Toolbar & gestures": return "Layout, toolbar, swipes";
            case "Appearance": return "Style, theme, icon, text size";
            case "Privacy & security": return "Shield, privacy, passwords";
            case "General": return "Search, default browser, media, wellbeing";
            case "Assistant & extensions": return "AI assistant, extensions, Boosts";
            default: return null;
        }
    }

    private View categoryLink(String name, String hint, int icon, int color, final Runnable run) {
        View r = categoryRow(name, icon, color);
        categoryRows.remove(name);
        click(r, run);
        if (hint != null && r instanceof LinearLayout) setRowHint((LinearLayout) r, hint);
        return r;
    }

    private void setRowHint(LinearLayout row, String hint) {
        View t = row.getChildAt(1);
        if (!(t instanceof TextView)) return;
        int idx = 1;
        row.removeViewAt(idx);
        LinearLayout col = Ui.col(a);
        ((TextView) t).setPadding(0, 0, 0, 0);
        // the title kept the row's "fill the width" size; in a column that made it zero wide and the row huge
        col.addView(t, Ui.lp(-1, -2));
        TextView h = Ui.single(Ui.text(a, hint, 12.5f, Ui.MUTED, false));
        col.addView(h, Ui.lp(-1, -2));
        col.setPadding(Ui.dp(14), Ui.dp(7), 0, Ui.dp(7));
        row.addView(col, idx, new LinearLayout.LayoutParams(0, -2, 1f));
    }

    private View categoryRow(final String name, int icon, int color) {
        LinearLayout row = Ui.row(a);
        row.setMinimumHeight(Ui.dp(48));
        FrameLayout ib = new FrameLayout(a);
        ib.setBackground(Ui.round(color, 7));
        ib.addView(Ui.icon(a, icon, 0xFFFFFFFF, 17), Ui.flp(Ui.dp(17), Ui.dp(17), Gravity.CENTER));
        row.addView(ib, Ui.lp(Ui.dp(29), Ui.dp(29)));
        TextView t = Ui.text(a, name, 16, Ui.TEXT, false);
        t.setPadding(Ui.dp(14), 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(Ui.icon(a, R.drawable.ic_forward, Ui.dark ? 0xFF5A5A5F : 0xFFC4C4C7, 15));
        row.setBackground(Ui.ripple(null));
        click(row, new Runnable() { public void run() { openCategory(name, false); } });
        categoryRows.put(name, row);
        String hint = groupHint(name);
        if (hint != null) setRowHint(row, hint);
        return row;
    }

    private void openCategory(String name, boolean quiet) {
        List<View> views = settingGroups.get(name);
        if (views == null) return;
        if (name.equals("Assistant") && views.size() <= 1) { a.assistant.settingsPage(); return; }
        if (a.wide && settingsDetail != null && settingsView != null && settingsView.getParent() != null) { showCategoryWide(name); return; }
        LinearLayout body = Ui.col(a);
        if (views.isEmpty() || !"section".equals(views.get(0).getTag())) body.addView(section(" "));
        for (View v : views) { MainActivity.detach(v); body.addView(v); }
        openCategory = name;
        quietPage = quiet;
        categoryView = page(name, body, null);
        quietPage = false;
    }

    /** iOS-style search field at the top of Settings: finds a setting by name and opens its page. */
    private View settingsSearch() {
        LinearLayout box = Ui.col(a);
        final android.widget.EditText q = new android.widget.EditText(a);
        q.setHint("Search settings");
        q.setSingleLine(true);
        q.setTextSize(16);
        q.setTextColor(Ui.TEXT);
        q.setHintTextColor(Ui.MUTED);
        q.setBackground(Ui.round(Ui.dark ? 0xFF1C1C1E : 0xFFE3E3E8, 11));
        q.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        box.addView(q, Ui.margins(Ui.lp(-1, Ui.dp(40)), 0, 14, 0, 0));
        final LinearLayout results = Ui.col(a);
        box.addView(results, Ui.lp(-1, -2));
        q.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence x, int st, int c2, int af) {}
            public void onTextChanged(CharSequence x, int st, int b2, int c2) {}
            public void afterTextChanged(android.text.Editable e) {
                results.removeAllViews();
                String s2 = e.toString().trim().toLowerCase(Locale.ROOT);
                if (s2.length() < 2) return;
                int n = 0;
                for (java.util.Map.Entry<String, List<View>> g : settingGroups.entrySet()) {
                    List<String> hits = new ArrayList<>();
                    if (g.getKey().toLowerCase(Locale.ROOT).contains(s2)) hits.add(g.getKey());
                    for (View v : g.getValue()) collectTitles(v, s2, hits);
                    for (String h : hits) {
                        if (n++ >= 12) break;
                        final String cat = g.getKey();
                        LinearLayout r = Ui.row(a);
                        r.setMinimumHeight(Ui.dp(46));
                        r.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
                        r.setBackground(Ui.ripple(Ui.round(Ui.CARD, 11)));
                        LinearLayout tx = Ui.col(a);
                        tx.addView(Ui.single(Ui.text(a, h, 15.5f, Ui.TEXT, false)));
                        tx.addView(Ui.text(a, cat, 12.5f, Ui.MUTED, false));
                        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
                        final String hitText = h;
                        click(r, new Runnable() { public void run() { openCategory(cat, false); highlightSetting(cat, hitText); } });
                        results.addView(r, Ui.margins(Ui.lp(-1, -2), 0, 6, 0, 0));
                    }
                }
                if (n == 0) {
                    TextView none = Ui.text(a, "No settings match", 14, Ui.MUTED, false);
                    none.setPadding(Ui.dp(14), Ui.dp(12), 0, 0);
                    results.addView(none);
                }
            }
        });
        return box;
    }

    /** Briefly lights up the row you searched for, so it's easy to spot. */
    private void highlightSetting(String cat, final String text) {
        List<View> views = settingGroups.get(cat);
        if (views == null) return;
        for (View v : views) {
            List<String> hit = new ArrayList<>();
            collectTitles(v, text.toLowerCase(Locale.ROOT), hit);
            if (hit.isEmpty()) continue;
            final View row = v;
            row.postDelayed(new Runnable() {
                public void run() {
                    row.getParent().requestChildFocus(row, row);
                    final android.graphics.drawable.Drawable old = row.getBackground();
                    row.setBackground(Ui.round(Ui.SEL, 10));
                    row.postDelayed(new Runnable() { public void run() { row.setBackground(old); } }, 1400);
                }
            }, 450);
            return;
        }
    }

    /** Titles of setting rows (their first line of text) that contain the search words. */
    private void collectTitles(View v, String q, List<String> out) {
        if (v instanceof TextView && !(v instanceof android.widget.EditText)) {
            String t = String.valueOf(((TextView) v).getText());
            if (t.length() < 60 && t.toLowerCase(Locale.ROOT).contains(q) && !out.contains(t)) out.add(t);
            return;
        }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collectTitles(((ViewGroup) v).getChildAt(i), q, out);
    }

    /** Popular extensions that work well in Tern: Chrome Web Store id, name, what it does. One tap to add. */
    static final String[][] FEATURED = {
            {"nngceckbapebfimnlniiiahkandclblb", "Bitwarden", "Password manager"},
            {"eimadpbcbfnmbkopoojfekhnkhdbieeh", "Dark Reader", "Dark mode for every website"},
            {"mnjggcdmjocbbbhaepdhchncahnbgone", "SponsorBlock", "Skip sponsor segments in YouTube videos"},
            {"gebbhagfogifgggkldgodflihgfeippi", "Return YouTube Dislike", "See dislikes on YouTube again"},
            {"khncfooichmfjbepaaaebmommgaepoid", "Unhook", "Hide YouTube recommendations and Shorts"},
            {"pkehgijcmpdhfbdbbnkijodmdjhbjlgp", "Privacy Badger", "Learns to block invisible trackers"},
            {"mdjildafknihdffpkfmmpnpoiajfjnjd", "Consent-O-Matic", "Answers cookie pop-ups for you"},
            {"aeblfdkhhhdcdjpifhhbdiojplfjncoa", "1Password", "Password manager"},
            {"kbfnbcaeplbcioakkpcpgfkobkghlhen", "Grammarly", "Writing help in text boxes"}};

    boolean gest(String k) { return a.getSharedPreferences("ui", 0).getBoolean("g_" + k, true); }

    /** Start page sections you've chosen to show. */
    boolean hs(String k) { return a.getSharedPreferences("ui", 0).getBoolean("home_" + k, true); }

    void startPageSheet() {
        LinearLayout c = Ui.col(a);
        c.addView(Ui.text(a, "Start page", 20, Ui.TEXT, true));
        TextView sub = Ui.text(a, "Choose what the new tab page shows.", 13, Ui.MUTED, false);
        sub.setPadding(0, Ui.dp(4), 0, Ui.dp(8));
        c.addView(sub);
        String[][] parts = {{"greeting", "Greeting and date"}, {"quick", "Suggestions (copied link, closed tab, other devices)"}, {"favourites", "Favourites"},
                {"mostVisited", "Most visited"}, {"recent", "Recent tabs"}, {"reading", "Continue reading"}, {"shield", "Privacy summary"}};
        for (int i = 0; i < parts.length; i++) {
            final String k = parts[i][0];
            if (i > 0) c.addView(Ui.divider(a));
            c.addView(switchRow(parts[i][1], null, hs(k), new Toggled() {
                public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("home_" + k, on).apply(); a.refreshHome(); }
            }));
        }
        sheet(c);
    }

    /** Time Machine: the page as the Internet Archive last saw it. Handy when a site is broken, gone or paywalled. */
    void timeMachine() {
        final Store.Tab t = a.currentTab();
        if (t == null || Store.HOME.equals(t.url) || !t.url.startsWith("http")) { a.toast("Open a page first"); return; }
        if (t.url.contains("web.archive.org/")) { a.toast("This is already an archived copy"); return; }
        final String u = t.url;
        choose("Time Machine", new String[]{"Latest archived copy", "Choose a date…"}, new ChoiceHandler() {
            public void pick(int w) {
                if (w == 0) a.load(t, "https://web.archive.org/web/2/" + u);
                else a.load(t, "https://web.archive.org/web/*/" + u);
            }
        });
    }

    /** The fire button: close your tabs and erase recent browsing in one go (like Orion and DuckDuckGo). */
    void fireSheet() {
        final Store.Space sp = a.store.space();
        int open = 0;
        for (Store.Tab t : sp.tabs) if (!t.pinned && !Store.HOME.equals(t.url)) open++;
        final String[] names = {"Last 15 minutes", "Last hour", "Today", "Everything"};
        final long[] ranges = {Extras.RANGES[0], Extras.RANGES[1], Extras.RANGES[2], Extras.RANGES[4]};
        final int tabs = open;
        choose("Burn " + (tabs == 0 ? "browsing" : tabs + (tabs == 1 ? " tab" : " tabs") + " and browsing") + " from…  (pinned tabs stay)", names, new ChoiceHandler() {
            public void pick(final int w) {
                final View flame = new View(a);
                flame.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xFFFF3B30, 0xFFFF9F0A, 0x00FF9F0A}));
                flame.setAlpha(0f);
                a.root.addView(flame, new FrameLayout.LayoutParams(-1, -1));
                flame.setTranslationY(a.root.getHeight() * 0.6f);
                flame.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                flame.animate().alpha(0.95f).translationY(0).setDuration(Ui.d(380)).setInterpolator(Ui.iosEase()).withEndAction(new Runnable() {
                    public void run() {
                        for (Store.Tab t : new ArrayList<>(sp.tabs)) if (!t.pinned) a.closeTab(t, true);
                        if (sp.tabs.isEmpty()) a.store.newTab(sp, Store.HOME);
                        int n = a.extras.clearRange(ranges[w], true, true, true);
                        if (!sp.isPrivate) {   // closed tabs shouldn't come back as "recently closed" either
                            long cut = ranges[w] == Long.MAX_VALUE ? 0 : System.currentTimeMillis() - ranges[w];
                            for (java.util.Iterator<Store.Item> it = a.store.archive.iterator(); it.hasNext(); ) if (it.next().time >= cut) it.remove();
                        }
                        a.refreshChrome();
                        a.renderPanes();
                        flame.animate().alpha(0f).setDuration(Ui.d(420)).withEndAction(new Runnable() { public void run() { MainActivity.detach(flame); } }).start();
                        flash(tabs + n == 0 ? "All clean" : "Burned");
                    }
                }).start();
            }
        });
    }

    /** The whole-app look: a row of little previews, one per style, drawn in that style's own colours. */
    View stylePicker() {
        LinearLayout box = Ui.col(a);
        box.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
        box.addView(Ui.text(a, "Style", 16, Ui.TEXT, false));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(a);
        row.setPadding(0, Ui.dp(10), Ui.dp(8), 0);
        for (int i = 0; i < Ui.STYLES.length; i++) {
            final int k = i;
            boolean on = k == Ui.style;
            int[] sw = Ui.STYLE_SWATCH[k];
            int bg = Ui.dark ? sw[0] : sw[3], card = Ui.dark ? sw[1] : sw[4], fg = Ui.dark ? sw[2] : sw[5];
            int acc = Ui.dark ? Ui.STYLE_ACCENT_DARK[k] : Ui.STYLE_ACCENT_LIGHT[k];
            if (k == Ui.MATERIAL && a.dynAccentOrZero() != 0) acc = a.dynAccentOrZero();
            float rad = 14 * Ui.STYLE_CORNERS[k];
            LinearLayout cell = Ui.col(a);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            // a tiny phone: background, a card with two lines and a switch, and an accent button
            LinearLayout phone = Ui.col(a);
            phone.setPadding(Ui.dp(7), Ui.dp(9), Ui.dp(7), Ui.dp(7));
            android.graphics.drawable.GradientDrawable pb = new android.graphics.drawable.GradientDrawable();
            pb.setColor(bg);
            pb.setCornerRadius(Ui.dp(k == Ui.FLUENT ? 6 : 16));
            pb.setStroke(Ui.dp(on ? 2.5f : 1), on ? a.accent() : Ui.LINE);
            phone.setBackground(pb);
            TextView title = new TextView(a);
            title.setText(k == Ui.NOTHING ? "TERN" : "Tern");
            title.setTextSize(11);
            title.setTextColor(fg);
            title.setIncludeFontPadding(false);
            int saved = Ui.style;
            Ui.style = k;
            title.setTypeface(Ui.face(22, true));
            Ui.style = saved;
            phone.addView(title);
            LinearLayout cardV = Ui.col(a);
            cardV.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));
            android.graphics.drawable.GradientDrawable cb = new android.graphics.drawable.GradientDrawable();
            cb.setColor(card);
            cb.setCornerRadius(Ui.dp(Math.min(rad, k == Ui.FLUENT ? 3 : 12)));
            cardV.setBackground(cb);
            for (int l = 0; l < 2; l++) {
                LinearLayout line = Ui.row(a);
                View bar = new View(a);
                bar.setBackground(Ui.round(Ui.alpha(fg, 0.55f), 2));
                line.addView(bar, new LinearLayout.LayoutParams(0, Ui.dp(3), 1f));
                View sw2 = new View(a);
                int track = l == 0 ? (k == Ui.IOS ? (Ui.dark ? 0xFF30D158 : 0xFF34C759) : acc) : Ui.alpha(fg, 0.25f);
                sw2.setBackground(Ui.round(track, 8));
                line.addView(sw2, Ui.margins(Ui.lp(Ui.dp(k == Ui.FLUENT ? 14 : 16), Ui.dp(k == Ui.FLUENT ? 7 : 9)), 6, 0, 0, 0));
                cardV.addView(line, Ui.margins(Ui.lp(-1, Ui.dp(12)), 0, l == 0 ? 0 : 3, 0, 0));
            }
            phone.addView(cardV, Ui.margins(Ui.lp(-1, -2), 0, 7, 0, 0));
            View btn = new View(a);
            android.graphics.drawable.GradientDrawable bb = new android.graphics.drawable.GradientDrawable();
            bb.setColor(acc);
            bb.setCornerRadius(Ui.dp(k == Ui.FLUENT ? 2 : 8));
            btn.setBackground(bb);
            phone.addView(btn, Ui.margins(Ui.lp(-1, Ui.dp(12)), 0, 7, 0, 0));
            cell.addView(phone, Ui.lp(Ui.dp(76), Ui.dp(96)));
            TextView l = Ui.single(Ui.text(a, Ui.STYLES[k], 12, on ? Ui.TEXT : Ui.MUTED, on));
            l.setGravity(Gravity.CENTER);
            l.setPadding(0, Ui.dp(6), 0, 0);
            cell.addView(l, Ui.lp(Ui.dp(84), -2));
            TextView bl = Ui.single(Ui.text(a, Styles.browser(k), 10.5f, Ui.MUTED, false));
            bl.setGravity(Gravity.CENTER);
            cell.addView(bl, Ui.lp(Ui.dp(84), -2));
            cell.setContentDescription(Ui.STYLES[k] + " style, " + Styles.browser(k) + ". " + Ui.STYLE_NOTES[k] + (on ? ", selected" : ""));
            click(cell, new Runnable() { public void run() { if (k != Ui.style) a.applyStyle(k); } });
            row.addView(cell, Ui.margins(Ui.lp(-2, -2), 0, 0, 6, 0));
        }
        hs.addView(row);
        box.addView(hs, Ui.lp(-1, -2));
        TextView note = Ui.text(a, Ui.STYLE_NOTES[Ui.style] + ".", 12, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(8), 0, 0);
        box.addView(note);
        return box;
    }

    /** Home-screen icons: launcher alias, name, picture. */
    static final Object[][] ICONS = {
            {"IconTern", "Tern", R.mipmap.ic_launcher}, {"IconMidnight", "Midnight", R.mipmap.ic_launcher_midnight},
            {"IconLight", "Light", R.mipmap.ic_launcher_light}, {"IconSunset", "Sunset", R.mipmap.ic_launcher_sunset},
            {"IconAurora", "Aurora", R.mipmap.ic_launcher_aurora}, {"IconViolet", "Violet", R.mipmap.ic_launcher_violet},
            {"IconGraphite", "Graphite", R.mipmap.ic_launcher_graphite}, {"IconClassic", "Classic", R.mipmap.ic_launcher_classic},
            {"IconDelta", "Delta pastel", R.mipmap.ic_launcher_delta}};

    String currentIcon() {
        android.content.pm.PackageManager pm = a.getPackageManager();
        for (Object[] ic : ICONS) {
            if ("IconTern".equals(ic[0])) continue;
            try {
                if (pm.getComponentEnabledSetting(new android.content.ComponentName(a, "com.bastion.browser." + ic[0])) == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return (String) ic[0];
            } catch (Exception ignored) {}
        }
        return "IconTern";
    }

    /** Swaps the home-screen icon. The new one is turned on first, so there's always a Tern icon in the app drawer. */
    void setIcon(String alias, String name) {
        if (alias.equals(currentIcon())) return;
        android.content.pm.PackageManager pm = a.getPackageManager();
        int en = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, dis = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            pm.setComponentEnabledSetting(new android.content.ComponentName(a, "com.bastion.browser." + alias), en, android.content.pm.PackageManager.DONT_KILL_APP);
            for (Object[] ic : ICONS) if (!alias.equals(ic[0]))
                pm.setComponentEnabledSetting(new android.content.ComponentName(a, "com.bastion.browser." + ic[0]), dis, android.content.pm.PackageManager.DONT_KILL_APP);
            a.getSharedPreferences("ui", 0).edit().putString("icon", alias).apply();
            a.toast(name + " icon set. If Tern leaves your home screen, add it again from the app drawer");
        } catch (Exception e) { a.toast("Couldn't change the icon"); }
    }

    /** A row of icons to choose from, with the current one ringed. */
    View iconPicker(final Runnable again) {
        LinearLayout box = Ui.col(a);
        box.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
        box.addView(Ui.text(a, "App icon", 16, Ui.TEXT, false));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout row = Ui.row(a);
        row.setPadding(0, Ui.dp(10), Ui.dp(8), 0);
        String cur = currentIcon();
        int scrollTo = 0, idx = 0;
        for (final Object[] ic : ICONS) {
            boolean on = ic[0].equals(cur);
            if (on) scrollTo = idx;
            idx++;
            LinearLayout cell = Ui.col(a);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout ring = new FrameLayout(a);
            ring.setPadding(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
            android.graphics.drawable.GradientDrawable rg = new android.graphics.drawable.GradientDrawable();
            rg.setCornerRadius(Ui.dp(20));
            rg.setColor(0);
            if (on) rg.setStroke(Ui.dp(2.5f), a.accent());
            ring.setBackground(rg);
            ImageView iv = new ImageView(a);
            try { iv.setImageDrawable(a.getDrawable((Integer) ic[2])); } catch (Exception ignored) {}
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ring.addView(iv, Ui.flp(Ui.dp(60), Ui.dp(60), Gravity.CENTER));
            cell.addView(ring, Ui.lp(Ui.dp(68), Ui.dp(68)));
            TextView l = Ui.single(Ui.text(a, (String) ic[1], 12, on ? Ui.TEXT : Ui.MUTED, on));
            l.setGravity(Gravity.CENTER);
            l.setPadding(0, Ui.dp(5), 0, 0);
            cell.addView(l, Ui.lp(Ui.dp(76), -2));
            cell.setContentDescription((String) ic[1] + " icon" + (on ? ", selected" : ""));
            click(cell, new Runnable() {
                public void run() {
                    setIcon((String) ic[0], (String) ic[1]);
                    again.run();
                }
            });
            row.addView(cell, Ui.margins(Ui.lp(-2, -2), 0, 0, 6, 0));
        }
        hs.addView(row);
        box.addView(hs, Ui.lp(-1, -2));
        TextView note = Ui.text(a, "Delta pastel matches the Delta icon pack. With an icon pack applied in your launcher, the pack's icon is shown instead.", 12, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(8), 0, 0);
        box.addView(note);
        final int st = scrollTo;
        hs.post(new Runnable() { public void run() { if (st > 3) hs.scrollTo(Ui.dp(82) * (st - 2), 0); } });
        return box;
    }

    private void refreshSettings(LinearLayout c) {
        // rebuild Settings (and the category page you're on) in place, keeping your scroll position
        final String cat = openCategory;
        View scrollOwner = cat != null && categoryView != null ? categoryView : settingsView;
        int y = 0;
        if (scrollOwner instanceof ViewGroup) {
            View sv = ((ViewGroup) scrollOwner).getChildAt(2);
            if (sv instanceof ScrollView) y = sv.getScrollY();
        }
        if (categoryView != null) a.removeOverlayNow(categoryView);
        if (settingsView != null) a.removeOverlayNow(settingsView);
        categoryView = null;
        openCategory = null;
        quietPage = true;
        settingsPage();
        quietPage = false;
        if (cat != null) openCategory(cat, true);
        final int fy = y;
        View owner = cat != null && categoryView != null ? categoryView : settingsView;
        final View nv = ((ViewGroup) owner).getChildAt(2);
        if (nv instanceof ScrollView) nv.post(new Runnable() { public void run() { nv.scrollTo(0, fy); } });
    }

    private void fillSettings(final LinearLayout c) {
        c.removeAllViews();
        final Runnable again = new Runnable() { public void run() { refreshSettings(c); } };
        c.addView(accountCard(again));
        c.addView(section("Appearance"));
        c.addView(stylePicker());
        c.addView(Ui.divider(a));
        if (Ui.style == Ui.IOS) {
            c.addView(switchRow("Show sites as Safari", "Websites give you the pages they make for Safari on iPhone (or Mac, when you ask for the desktop site). Pages are still drawn by Android's engine.",
                    a.getSharedPreferences("ui", 0).getBoolean("safariUA", false), new Toggled() {
                        public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("safariUA", on).apply(); a.applySafariIdentity(); }
                    }));
            c.addView(Ui.divider(a));
        }
        c.addView(iconPicker(again));
        c.addView(Ui.divider(a));
        c.addView(segRow("Theme", segmented(new String[]{"Auto", "Light", "Dark"}, a.store.theme, new ChoiceHandler() {
            public void pick(int k) { if (a.store.theme == k) return; a.store.theme = k; a.applyTheme(); settingsPage(); }
        })));
        {
            final boolean wall = Build.VERSION.SDK_INT >= 31;
            final String[] modes = wall ? new String[]{"Style", "Wallpaper", "Spaces"} : new String[]{"Style", "Spaces"};
            int cur = a.styleAccentOn() ? 0 : wall && a.materialYou() ? 1 : modes.length - 1;
            c.addView(segRow("Colours", segmented(modes, cur, new ChoiceHandler() {
                public void pick(int w) {
                    boolean style = w == 0, wallp = wall && w == 1;
                    a.getSharedPreferences("ui", 0).edit().putBoolean("styleAccent", style).putBoolean("materialYou", wallp).apply();
                    a.refreshPalette(); a.layoutChrome(); refreshSettings(c);
                }
            })));
        }
        c.addView(segRow("Corners", segmented(new String[]{"Rounded", "Squarer"}, a.getSharedPreferences("ui", 0).getBoolean("squarer", false) ? 1 : 0, new ChoiceHandler() {
            public void pick(int w) { a.getSharedPreferences("ui", 0).edit().putBoolean("squarer", w == 1).apply(); Ui.loadLook(a); a.layoutChrome(); refreshSettings(c); }
        })));
        c.addView(segRow("Motion", segmented(new String[]{"Full", "Reduced", "Off"}, Ui.motion, new ChoiceHandler() {
            public void pick(int w) { a.getSharedPreferences("ui", 0).edit().putInt("motion", w).apply(); Ui.loadLook(a); refreshSettings(c); flash(w == 0 ? "Full motion" : w == 1 ? "Reduced motion: shorter and calmer" : "Animations off"); }
        })));
        c.addView(valueRow("Home background", a.store.wallpaper ? "Photo" : "Plain", new Runnable() {
            public void run() {
                choose("Home background", new String[]{"Plain", "Choose a photo…"}, new ChoiceHandler() {
                    public void pick(int w) { if (w == 0) { a.feat.clearWallpaper(); again.run(); } else a.feat.pickWallpaper(); }
                });
            }
        }));
        c.addView(switchRow("Island", "Shows downloads, and what's playing in your other tabs, at the top", Island.enabled(a), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("island", on).apply(); a.island.render(); } }));

        c.addView(section("Layout"));
        LinearLayout opts = Ui.row(a);
        opts.setGravity(Gravity.TOP);
        String[] ids = {"bottom", "sidebar"};
        String[] names = {"Bottom of screen", "Top of sidebar"};
        for (int i = 0; i < 2; i++) {
            final String id = ids[i];
            boolean sel = id.equals(a.store.searchPos);
            LinearLayout card = Ui.col(a);
            card.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
            card.setBackground(Ui.ripple(Ui.roundStroke(Ui.SURFACE, 18, sel ? a.accent() : Ui.LINE, 2)));
            FrameLayout prev = new FrameLayout(a);
            prev.setBackground(Ui.round(Ui.BG, 12));
            int barColor = sel ? a.accent() : Ui.DIM;
            if (i == 0) {
                View pg = new View(a);
                pg.setBackground(Ui.round(Ui.LINE, 6));
                FrameLayout.LayoutParams lp = Ui.flp(-1, Ui.dp(66), Gravity.TOP);
                lp.setMargins(Ui.dp(10), Ui.dp(10), Ui.dp(10), 0);
                prev.addView(pg, lp);
                View bar = new View(a);
                bar.setBackground(Ui.round(barColor, 8));
                FrameLayout.LayoutParams bl = Ui.flp(-1, Ui.dp(16), Gravity.BOTTOM);
                bl.setMargins(Ui.dp(10), 0, Ui.dp(10), Ui.dp(10));
                prev.addView(bar, bl);
            } else {
                LinearLayout side = Ui.col(a);
                side.setPadding(Ui.dp(8), Ui.dp(10), Ui.dp(8), 0);
                side.setBackground(Ui.round(Ui.blend(Ui.BG, a.accent(), 0.12f), 12));
                View bar = new View(a);
                bar.setBackground(Ui.round(barColor, 8));
                side.addView(bar, Ui.lp(-1, Ui.dp(16)));
                for (int k = 0; k < 3; k++) {
                    View ln = new View(a);
                    ln.setBackground(Ui.round(Ui.LINE, 4));
                    side.addView(ln, Ui.margins(Ui.lp(-1, Ui.dp(8)), 0, k == 0 ? 10 : 6, k == 1 ? 14 : 0, 0));
                }
                prev.addView(side, Ui.flp(Ui.dp(84), -1, Gravity.START));
            }
            card.addView(prev, Ui.lp(-1, Ui.dp(116)));
            LinearLayout lr = Ui.row(a);
            lr.setPadding(0, Ui.dp(10), 0, 0);
            View radio = new View(a);
            radio.setBackground(sel ? Ui.roundStroke(a.accent(), 9, a.accent(), 2) : Ui.roundStroke(0x00000000, 9, Ui.DIM, 2));
            lr.addView(radio, Ui.lp(Ui.dp(16), Ui.dp(16)));
            TextView nl = Ui.text(a, names[i], 14, Ui.TEXT, true);
            nl.setPadding(Ui.dp(8), 0, 0, 0);
            lr.addView(nl);
            card.addView(lr);
            card.setContentDescription(names[i] + (sel ? ", selected" : ""));
            click(card, new Runnable() { public void run() { a.store.searchPos = id; a.layoutChrome(); again.run(); } });
            opts.addView(card, Ui.margins(new LinearLayout.LayoutParams(0, -2, 1f), i == 0 ? 0 : 6, 0, i == 0 ? 6 : 0, 0));
        }
        c.addView(opts);
        c.addView(segRow("Toolbar when unfolded", segmented(new String[]{"Top", "Bottom"}, a.wideBarBottom() ? 1 : 0, new ChoiceHandler() {
            public void pick(int w) { a.getSharedPreferences("ui", 0).edit().putBoolean("wideBarBottom", w == 1).apply(); a.layoutChrome(); refreshSettings(c); }
        })));
        c.addView(switchRow("Compact sidebar", "Site icons only, like Safari. You can also hold the sidebar button on the toolbar to switch", railMode(), new Toggled() { public void set(boolean on) { setRail(on); } }));
        c.addView(switchRow("Controls on the side in landscape", "Like iPhone Duo: back, tabs and the rest sit in a slim column on the right, so pages keep their full height", a.getSharedPreferences("ui", 0).getBoolean("sideToolbar", true), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("sideToolbar", on).apply(); a.layoutChrome(); } }));
        c.addView(switchRow("Group tabs by topic", "Like Safari's Topics: Shopping, News, Social and more, worked out on your phone", byTopic(), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("sideTopics", on).apply(); sidebarSig = ""; a.refreshChrome(); } }));
        c.addView(switchRow("Smart buttons", "Reader, Translate or picture-in-picture appear in the address bar only when a page needs them", smartEnabled(), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("smartButtons", on).apply(); setSmart(lastSmart); } }));
        c.addView(valueRow("Customise toolbar", "Folded and unfolded", new Runnable() { public void run() { toolbarEditor(a.wide); } }));
        c.addView(Ui.divider(a));
        c.addView(valueRow("Start page", null, new Runnable() { public void run() { startPageSheet(); } }));
        c.addView(switchRow("Keep sidebar open when unfolded", null, a.store.sidebarDocked, new Toggled() {
            public void set(boolean on) { a.store.sidebarDocked = on; a.layoutChrome(); }
        }));
        c.addView(switchRow("Tabs button opens tab grid", "Off opens the sidebar. Long-press does the other", a.store.tabsGrid, new Toggled() { public void set(boolean on) { a.store.tabsGrid = on; } }));
        c.addView(switchRow("Pages show behind the bar", "The page fills the screen behind the toolbar. Turn off if a site's own bottom menu gets hidden", a.pagesUnderBar(), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("underBar", on).apply(); if (a.wide) a.layoutChrome(); else a.updatePageInset(); } }));
        c.addView(switchRow("Flex mode when half folded", "Page on the top half; touchpad, media controls and tools on the bottom", a.getSharedPreferences("ui", 0).getBoolean("flexAuto", true), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("flexAuto", on).apply(); a.layoutChrome(); } }));
        c.addView(switchRow("Full-screen browsing", "Hide the status bar", a.store.fullscreen, new Toggled() { public void set(boolean on) { a.store.fullscreen = on; a.feat.applyFullscreen(); } }));

        c.addView(section("Wellbeing"));
        c.addView(segRow("Night light", segmented(new String[]{"Off", "On", "9pm–7am"}, a.more.nightMode(), new ChoiceHandler() {
            public void pick(int w) { a.more.setNight(w); refreshSettings(c); }
        })));
        c.addView(segRow("Warmth", segmented(new String[]{"Low", "Medium", "High"}, a.more.nightStrength(), new ChoiceHandler() {
            public void pick(int w) { a.more.setNightStrength(w); refreshSettings(c); }
        })));
        c.addView(valueRow("Focus mode", a.more.focusing() ? "On" : a.more.distractions().size() + " sites paused", new Runnable() { public void run() { focusSheet(); } }));
        c.addView(valueRow("Browsing insights", "Today " + More.dur(a.more.total(1)), new Runnable() { public void run() { insightsPage(); } }));

        c.addView(section("Smart swipes"));
        c.addView(switchRow("Two-finger tap opens in a new tab", "Tap a link with two fingers to open it in the background", gest("twoTap"), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("g_twoTap", on).apply(); } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Shake to reopen a closed tab", null, gest("shake"), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("g_shake", on).apply(); a.applyShake(); } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Swipe back twice to leave", "Stops Tern closing by accident when there's nothing left to go back to", a.getSharedPreferences("ui", 0).getBoolean("backTwice", true), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("backTwice", on).apply(); } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Swipe pages to go back and forward", "Let go when the arrow fills in", Gestures.pageNav(a), new Toggled() { public void set(boolean on) { Gestures.set(a, "pageNav", on); } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Swipe the toolbar", "Sideways: switch tab · Up: all tabs", Gestures.barSwipes(a), new Toggled() { public void set(boolean on) { Gestures.set(a, "bar", on); } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Hold a link to Peek", "Preview and scroll it, then open it where you left off. Link options are in the preview", peekOnHold(), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("peekHold", on).apply(); } }));
        c.addView(switchRow("Pinch in to see all tabs", "On a page that's already fully zoomed out", a.getSharedPreferences("ui", 0).getBoolean("pinchTabs", true), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("pinchTabs", on).apply(); } }));
        c.addView(switchRow("Swipe tabs away to close them", "In the tab overview", Gestures.cardSwipe(a), new Toggled() { public void set(boolean on) { Gestures.set(a, "cards", on); } }));

        c.addView(section("General"));
        c.addView(valueRow("Search engine", a.store.engineName(), new Runnable() {
            public void run() {
                String[] names = new String[Store.ENGINE_NAMES.length + 1];
                System.arraycopy(Store.ENGINE_NAMES, 0, names, 0, Store.ENGINE_NAMES.length);
                names[names.length - 1] = a.store.customEngine.isEmpty() ? "Custom…" : "Custom: " + Ui.host(a.store.customEngine);
                choose("Search engine", names, new ChoiceHandler() {
                    public void pick(int w) {
                        if (w < Store.ENGINE_NAMES.length) { a.store.engine = w; again.run(); return; }
                        prompt("Custom search engine", a.store.customEngine, "https://example.com/search?q=%s", new TextHandler() {
                            public void done(String t) {
                                t = t.trim();
                                if (!t.startsWith("http")) { a.toast("Enter a web address with %s where the search goes"); return; }
                                if (!t.contains("%s")) t = t + "%s";
                                a.store.customEngine = t;
                                a.store.engine = Store.ENGINE_NAMES.length;
                                again.run();
                            }
                        });
                    }
                });
            }
        }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Search suggestions", "Suggestions from your search engine as you type (never in private Spaces)", a.store.suggestions, new Toggled() { public void set(boolean on) { a.store.suggestions = on; } }));
        c.addView(Ui.divider(a));
        c.addView(valueRow("Search shortcuts", "@yt, @wiki, @maps…", new Runnable() {
            public void run() {
                StringBuilder b = new StringBuilder("Type a shortcut, a space and your search:\n\n");
                for (String[] sc : Store.SHORTCUTS) b.append("@").append(sc[0]).append("  —  ").append(sc[1]).append('\n');
                dialog().setTitle("Search shortcuts").setMessage(b.toString()).setPositiveButton("OK", null).show();
            }
        }));
        c.addView(Ui.divider(a));
        final int[] hours = {0, 6, 12, 24, 168};
        c.addView(valueRow("Archive unpinned tabs after", archiveLabel(a.store.archiveHours), new Runnable() {
            public void run() {
                String[] l = new String[hours.length];
                for (int i = 0; i < l.length; i++) l[i] = archiveLabel(hours[i]);
                choose("Archive unpinned tabs after", l, new ChoiceHandler() { public void pick(int w) { a.store.archiveHours = hours[w]; again.run(); a.refreshChrome(); } });
            }
        }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Dark pages", Build.VERSION.SDK_INT >= 33 ? "Darken sites that don't have a dark theme" : "Needs Android 13 or newer", a.store.darkPages, new Toggled() {
            public void set(boolean on) { a.store.darkPages = on; a.applySettingsToAll(); }
        }));

        c.addView(section("Accessibility"));
        final int[] scales = {80, 90, 100, 110, 125, 150, 175, 200};
        c.addView(valueRow("Text size", a.store.textScale + "%", new Runnable() {
            public void run() {
                String[] l = new String[scales.length];
                for (int i = 0; i < l.length; i++) l[i] = scales[i] + "%" + (scales[i] == 100 ? " (default)" : "");
                choose("Text size", l, new ChoiceHandler() {
                    public void pick(int w) {
                        a.store.textScale = scales[w];
                        for (WebView v : a.webviews.values()) v.getSettings().setTextZoom(scales[w]);
                        again.run();
                    }
                });
            }
        }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Force enable zoom", "Pinch to zoom on every site, even ones that block it", a.store.forceZoom, new Toggled() { public void set(boolean on) { a.store.forceZoom = on; } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Pull to refresh", null, a.store.pullRefresh, new Toggled() { public void set(boolean on) { a.store.pullRefresh = on; } }));

        c.addView(section("Media"));
        c.addView(switchRow("Background play", "Keep videos and music playing when you leave Tern or lock your phone", a.store.bgPlay, new Toggled() {
            public void set(boolean on) {
                a.store.bgPlay = on;
                if (on && Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    a.suppressLock = true;
                    a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, MainActivity.REQ_NOTIFY);
                }
            }
        }));

        c.addView(Ui.divider(a));
        c.addView(switchRow("Play protected content (DRM)", "Lets streaming sites play videos and music that need Widevine, e.g. Spotify, Prime Video, Disney+, Apple TV. " + drmStatus(), a.drmOn(), new Toggled() {
            public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("drm", on).apply(); if (!on) a.toast("Reload a streaming page for this to apply"); }
        }));

        c.addView(section("Sync"));
        if (!a.sync.on()) {
            TextView si = Ui.text(a, "Keep bookmarks, favourites, your reading list, history and open tabs the same on your phone, tablet and other devices running Tern. No account needed: everything goes in one encrypted file in your own Google Drive (or any cloud storage), locked with a passphrase only you know.", 13, Ui.MUTED, false);
            si.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
            c.addView(si);
            c.addView(Ui.divider(a));
            c.addView(valueRow("Start syncing (first device)", null, new Runnable() { public void run() { a.sync.startSetup(true); } }));
            c.addView(Ui.divider(a));
            c.addView(valueRow("Join from another device", null, new Runnable() { public void run() { a.sync.startSetup(false); } }));
        } else {
            c.addView(valueRow("Status", a.sync.status(), new Runnable() { public void run() { a.sync.syncNow(true); a.ui.postDelayed(again, 2500); } }));
            c.addView(Ui.divider(a));
            c.addView(valueRow("Sync now", null, new Runnable() { public void run() { a.sync.syncNow(true); a.ui.postDelayed(again, 2500); } }));
            c.addView(Ui.divider(a));
            c.addView(valueRow("This device's name", a.sync.deviceName(), new Runnable() {
                public void run() { prompt("Name this device", a.sync.deviceName(), "e.g. Fold", new TextHandler() { public void done(String t) { if (!t.trim().isEmpty()) a.sync.p().edit().putString("deviceName", t.trim()).apply(); again.run(); } }); }
            }));
            c.addView(Ui.divider(a));
            c.addView(valueRow("Tabs on your other devices", null, new Runnable() { public void run() { otherDevices(); } }));
            String[][] kinds = {{"bookmarks", "Bookmarks"}, {"favs", "Favourites"}, {"reading", "Reading list"}, {"history", "History"}, {"tabs", "Open tabs"}};
            for (final String[] k : kinds) {
                c.addView(Ui.divider(a));
                c.addView(switchRow(k[1], null, a.sync.want(k[0]), new Toggled() { public void set(boolean on) { a.sync.p().edit().putBoolean("do_" + k[0], on).apply(); } }));
            }
            c.addView(Ui.divider(a));
            c.addView(valueRow("Turn off sync on this device", null, new Runnable() {
                public void run() { choose("Stop syncing this device?", new String[]{"Turn off sync"}, new ChoiceHandler() { public void pick(int w) { a.sync.turnOff(); again.run(); } }); }
            }));
        }

        c.addView(section("Shield"));
        final String[] levels = {"Off", "Standard", "Strict"};
        c.addView(valueRow("Protection level", levels[a.store.shieldLevel], new Runnable() {
            public void run() { choose("Protection level", levels, new ChoiceHandler() { public void pick(int w) { a.store.shieldLevel = w; again.run(); a.refreshChrome(); } }); }
        }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Block cookie banners", null, a.store.cookieBanners, new Toggled() { public void set(boolean on) { a.store.cookieBanners = on; } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Upgrade to HTTPS", null, a.store.httpsUpgrade, new Toggled() { public void set(boolean on) { a.store.httpsUpgrade = on; } }));
        c.addView(switchRow("Remove tracking from links", "Strips tags like utm_ and fbclid from links you open, copy and share", Lens.enabled(a), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("cleanLinks", on).apply(); } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Block third-party cookies", null, a.store.block3pCookies, new Toggled() { public void set(boolean on) { a.store.block3pCookies = on; a.applySettingsToAll(); } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Hide leftover ad boxes", "EasyList element hiding — removes empty ad spaces and banners", a.store.cosmetic, new Toggled() { public void set(boolean on) { a.store.cosmetic = on; } }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Skip YouTube ads", "Skips and fast-forwards video ads, hides promoted videos", a.store.ytSkip, new Toggled() { public void set(boolean on) { a.store.ytSkip = on; } }));
        c.addView(Ui.divider(a));
        c.addView(valueRow("Custom filter lists", a.store.customLists.length() == 0 ? "Add" : a.store.customLists.length() + " added", new Runnable() { public void run() { editList(a.store.customLists, "Custom filter lists", "https://… hosts file or ||domain^ list", true, again); } }));
        c.addView(Ui.divider(a));
        c.addView(valueRow("My blocked sites", a.store.myBlocked.length() == 0 ? "Add" : a.store.myBlocked.length() + " blocked", new Runnable() { public void run() { editList(a.store.myBlocked, "My blocked sites", "example.com", false, again); } }));
        c.addView(Ui.divider(a));
        c.addView(valueRow("Update filter lists", a.shield.ready ? String.format(Locale.UK, "%,d domains", a.shield.listSize) : "", new Runnable() { public void run() { updateFilters(); } }));
        if (!a.store.shieldAllow.isEmpty()) {
            c.addView(Ui.divider(a));
            c.addView(valueRow("Sites with Shield off", String.valueOf(a.store.shieldAllow.size()), new Runnable() {
                public void run() {
                    final String[] hostsArr = a.store.shieldAllow.toArray(new String[0]);
                    choose("Tap a site to turn Shield back on", hostsArr, new ChoiceHandler() { public void pick(int w) { a.store.shieldAllow.remove(hostsArr[w]); again.run(); } });
                }
            }));
        }

        c.addView(section("Assistant"));
        c.addView(valueRow("Ask Tern", a.assistant.ready() ? Assistant.PROVIDER_NAMES[a.assistant.provider()] : "Set up", new Runnable() { public void run() { a.assistant.settingsPage(); } }));

        c.addView(section("Extensions & Boosts"));
        c.addView(valueRow("Extensions", a.ext.list.size() + " installed", new Runnable() { public void run() { extensionsPage(); } }));

        c.addView(section("Privacy"));
        c.addView(valueRow("Safety check", "Passwords, Safe Browsing and more", new Runnable() { public void run() { safetyCheck(); } }));
        c.addView(valueRow("Privacy report", String.format(Locale.UK, "%,d blocked", a.store.statAds + a.store.statTrackers), new Runnable() { public void run() { privacyReport(); } }));
        c.addView(switchRow("Block fingerprinting", "Hides your phone's canvas, audio and hardware details", a.store.fingerprint, new Toggled() { public void set(boolean on) { a.store.fingerprint = on; } }));
        c.addView(switchRow("Global Privacy Control", "Tell sites not to sell or share your data", a.store.gpc, new Toggled() { public void set(boolean on) { a.store.gpc = on; } }));
        c.addView(valueRow("Site settings", a.store.sites.length() + " sites", new Runnable() { public void run() { siteList(); } }));
        c.addView(valueRow("Clear browsing data", null, new Runnable() { public void run() { clearData(); } }));
        c.addView(valueRow("Quick delete", "Last 15 minutes", new Runnable() { public void run() { a.extras.quickDelete(); } }));
        c.addView(Ui.divider(a));
        c.addView(valueRow("Burn", "Close tabs and erase", new Runnable() { public void run() { fireSheet(); } }));
        c.addView(switchRow("Clear history and cookies on exit", "Tabs are kept", a.store.clearOnExit, new Toggled() { public void set(boolean on) { a.store.clearOnExit = on; } }));

        c.addView(section("Passwords & autofill"));
        c.addView(valueRow("Passwords", a.autofill.logins().length() + " saved", new Runnable() { public void run() { a.autofill.passwordsPage(); } }));
        c.addView(valueRow("Addresses", a.autofill.profiles().length() + " saved", new Runnable() { public void run() { a.autofill.addressesPage(); } }));
        c.addView(valueRow("Payment cards", a.autofill.cards().length() + " saved", new Runnable() { public void run() { a.autofill.cardsPage(); } }));
        c.addView(valueRow("Android autofill service", null, new Runnable() { public void run() { passwordsSheet(); } }));

        c.addView(section("Browser"));
        c.addView(valueRow("Default browser", isDefaultBrowser() ? "Tern" : "Set up", new Runnable() { public void run() { makeDefault(); } }));
        c.addView(valueRow("Links from other apps", null, new Runnable() { public void run() { linksHelp(); } }));
        final String[] appModes = {"Always", "Ask", "Never"};
        c.addView(valueRow("Open links in apps", appModes[a.appMode()], new Runnable() {
            public void run() {
                choose("Links to sites with an app (Amazon, Reddit, YouTube…)", new String[]{"Always open the app", "Ask each time", "Stay in Tern"}, new ChoiceHandler() {
                    public void pick(int w) { a.getSharedPreferences("ui", 0).edit().putBoolean("openApps", w != 2).putBoolean("askApps", w == 1).apply(); again.run(); }
                });
            }
        }));
        c.addView(Ui.divider(a));
        c.addView(switchRow("Hide pages in recent apps", "Your pages are blank in the app switcher", a.getSharedPreferences("ui", 0).getBoolean("hideRecents", false), new Toggled() {
            public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("hideRecents", on).apply(); a.applyPrivacyWindow(); }
        }));
        final java.util.Set<String> stay = a.stayHosts();
        c.addView(valueRow("Sites kept in Tern", stay.isEmpty() ? "None" : stay.size() + (stay.size() == 1 ? " site" : " sites"), new Runnable() {
            public void run() {
                if (stay.isEmpty()) { a.toast("Tap \"Stay in Tern\" after a site opens in its app to keep it here"); return; }
                final String[] items = stay.toArray(new String[0]);
                java.util.Arrays.sort(items);
                choose("Tap a site to let it open in its app again", items, new ChoiceHandler() {
                    public void pick(int w) { a.setStay(items[w], false); a.toast(items[w] + " will open in its app"); again.run(); }
                });
            }
        }));
        c.addView(switchRow("Quick view for links from apps", "Back returns you to the app", LinkActivity.quickView(a), new Toggled() { public void set(boolean on) { LinkActivity.setQuickView(a, on); } }));
        c.addView(switchRow("Desktop sites on large screens", "When the Fold is open, like Chrome on tablets", a.getSharedPreferences("ui", 0).getBoolean("desktopWide", false), new Toggled() { public void set(boolean on) { a.getSharedPreferences("ui", 0).edit().putBoolean("desktopWide", on).apply(); WebView w = a.currentWebView(); if (w != null) w.reload(); } }));
        c.addView(switchRow("Data saver", "Don't load images", a.store.dataSaver, new Toggled() { public void set(boolean on) { a.store.dataSaver = on; for (WebView v : a.webviews.values()) v.getSettings().setBlockNetworkImage(on); } }));
        c.addView(valueRow("Import bookmarks from Chrome", null, new Runnable() { public void run() { pickBookmarksFile(); } }));

        c.addView(section("Updates"));
        final boolean ready = a.updater.ready() != null;
        c.addView(valueRow(ready ? "Update to Tern " + a.updater.readyName() : "Check for updates", a.updater.status(), new Runnable() {
            public void run() {
                if (a.updater.ready() != null) a.updater.install();
                else { a.updater.check(true); a.ui.postDelayed(again, 4000); }
            }
        }));
        if (ready && !a.updater.notes().isEmpty()) {
            TextView un = Ui.text(a, a.updater.notes(), 13, Ui.MUTED, false);
            un.setLineSpacing(0, 1.35f);
            un.setPadding(0, Ui.dp(4), 0, Ui.dp(10));
            c.addView(un);
        }
        c.addView(Ui.divider(a));
        c.addView(switchRow("Automatic updates", "Downloads new versions in the background and asks before installing", a.updater.auto(), new Toggled() {
            public void set(boolean on) { a.updater.p().edit().putBoolean("auto", on).apply(); }
        }));

        c.addView(section("About"));
        c.addView(valueRow("What's new", null, new Runnable() { public void run() { whatsNew(true); } }));
        String engine = "Android System WebView";
        try {
            PackageInfo pi = WebView.getCurrentWebViewPackage();
            if (pi != null) engine += " " + pi.versionName;
        } catch (Exception ignored) {}
        TextView about = Ui.text(a, "Tern " + Updater.myVersionName(a) + "\nEngine: Chromium via " + engine + "\nFilter lists: StevenBlack hosts and EasyList ad servers\nReader mode uses Mozilla Readability (Apache 2.0)", 13, Ui.MUTED, false);
        about.setLineSpacing(0, 1.4f);
        c.addView(about);
    }

    // ------------------------------------------------------------------ Wellbeing: Focus and Insights

    void focusSheet() {
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        c.addView(Ui.text(a, a.more.focusing() ? "Focus is on" : "Focus mode", 19, Ui.TEXT, true));
        long left = Math.max(0, (a.more.focusUntil() - System.currentTimeMillis()) / 60000);
        TextView sub = Ui.text(a, a.more.focusing() ? left + " minutes left. These sites are paused until then." : "Pause distracting sites while you work or study.", 13.5f, Ui.MUTED, false);
        sub.setPadding(0, Ui.dp(6), 0, Ui.dp(14));
        c.addView(sub);
        if (a.more.focusing()) {
            TextView stop = Ui.pillButton(a, "End Focus now", Ui.CHIP, Ui.TEXT);
            click(stop, new Runnable() { public void run() { a.more.stopFocus(); a.removeOverlay(holder[0]); } });
            c.addView(stop, Ui.lp(-1, Ui.dp(46)));
        } else {
            LinearLayout row = Ui.row(a);
            int[] mins = {15, 25, 45, 60};
            for (int i = 0; i < mins.length; i++) {
                final int m = mins[i];
                TextView b = Ui.pillButton(a, m + " min", i == 1 ? a.accent() : Ui.CHIP, i == 1 ? Ui.ON_ACCENT : Ui.TEXT);
                click(b, new Runnable() { public void run() { a.more.startFocus(m); a.removeOverlay(holder[0]); } });
                row.addView(b, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), i == 0 ? 0 : 4, 0, i == mins.length - 1 ? 0 : 4, 0));
            }
            c.addView(row);
        }
        TextView sl = Ui.label(a, "Paused sites");
        sl.setPadding(Ui.dp(4), Ui.dp(20), 0, Ui.dp(6));
        c.addView(sl);
        StringBuilder b = new StringBuilder();
        for (String s : a.more.distractions()) { if (b.length() > 0) b.append(", "); b.append(s); }
        final String current = b.toString();
        TextView list = Ui.text(a, current + "   ✎", 14, Ui.TEXT2, false);
        list.setLineSpacing(0, 1.3f);
        list.setPadding(Ui.dp(4), 0, Ui.dp(4), Ui.dp(4));
        click(list, new Runnable() {
            public void run() {
                prompt("Sites to pause (comma separated)", current, "youtube.com, reddit.com", new TextHandler() {
                    public void done(String t) {
                        List<String> l = new ArrayList<>();
                        for (String s : t.split(",")) { String h = s.trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("^www\\.", "").replaceFirst("/.*$", ""); if (!h.isEmpty()) l.add(h); }
                        a.more.setDistractions(l);
                        a.removeOverlay(holder[0]);
                        focusSheet();
                    }
                });
            }
        });
        c.addView(list);
        holder[0] = sheet(c);
    }

    void insightsPage() {
        final LinearLayout c = Ui.col(a);
        LinearLayout tiles = Ui.row(a);
        long today = a.more.total(1), week = a.more.total(7);
        tiles.addView(insightTile(More.dur(today), "Today"), new LinearLayout.LayoutParams(0, -2, 1f));
        tiles.addView(insightTile(More.dur(week / 7), "Daily average"), Ui.margins(new LinearLayout.LayoutParams(0, -2, 1f), 10, 0, 0, 0));
        c.addView(tiles, Ui.margins(Ui.lp(-1, -2), 0, 4, 0, 0));
        c.addView(section("Most time this week"));
        java.util.List<java.util.Map.Entry<String, Long>> u = a.more.usage(7);
        long top = u.isEmpty() ? 1 : Math.max(1, u.get(0).getValue());
        int shown = 0;
        for (final java.util.Map.Entry<String, Long> e : u) {
            if (shown++ >= 12) break;
            LinearLayout r = Ui.col(a);
            r.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
            LinearLayout line = Ui.row(a);
            line.addView(favicon("https://" + e.getKey(), e.getKey(), 18));
            TextView hn = Ui.single(Ui.text(a, e.getKey(), 14.5f, Ui.TEXT, false));
            hn.setPadding(Ui.dp(10), 0, 0, 0);
            line.addView(hn, new LinearLayout.LayoutParams(0, -2, 1f));
            line.addView(Ui.text(a, More.dur(e.getValue()), 13, Ui.MUTED, false));
            r.addView(line);
            FrameLayout track = new FrameLayout(a);
            track.setBackground(Ui.round(Ui.CHIP, 3));
            View fill = new View(a);
            fill.setBackground(Ui.round(a.accent(), 3));
            track.addView(fill, new FrameLayout.LayoutParams(0, -1));
            final float frac = e.getValue() / (float) top;
            final View ff = fill;
            track.post(new Runnable() { public void run() { ff.getLayoutParams().width = Math.max(Ui.dp(6), (int) (((View) ff.getParent()).getWidth() * frac)); ff.requestLayout(); } });
            r.addView(track, Ui.margins(Ui.lp(-1, Ui.dp(6)), 28, 8, 0, 0));
            c.addView(r);
        }
        if (u.isEmpty()) {
            TextView e = Ui.text(a, "Browse for a while and your time on each site appears here. Private Spaces aren't counted, and nothing leaves your phone.", 14, Ui.MUTED, false);
            e.setPadding(Ui.dp(4), Ui.dp(10), Ui.dp(4), Ui.dp(10));
            c.addView(e);
        }
        c.addView(section("Manage"));
        c.addView(valueRow("Focus mode", a.more.focusing() ? "On" : "Off", new Runnable() { public void run() { focusSheet(); } }));
        c.addView(valueRow("Clear insights", null, new Runnable() { public void run() { a.more.clearInsights(); a.toast("Insights cleared"); } }));
        page("Browsing insights", c, null);
    }

    private View insightTile(String value, String label) {
        LinearLayout v = Ui.col(a);
        v.setPadding(Ui.dp(16), Ui.dp(16), Ui.dp(16), Ui.dp(16));
        v.setBackground(Ui.round(Ui.CARD, 22 * Ui.cornerScale));
        v.addView(Ui.text(a, value, 24, Ui.TEXT, true));
        TextView l = Ui.text(a, label, 12.5f, Ui.MUTED, false);
        l.setPadding(0, Ui.dp(4), 0, 0);
        v.addView(l);
        return v;
    }

    // ------------------------------------------------------------------ Safety check (like Chrome's)

    void safetyCheck() {
        final LinearLayout c = Ui.col(a);
        TextView intro = Ui.text(a, "Tern checks your saved passwords and protection settings. Passwords are checked against known data breaches without ever sending them: only the first 5 characters of a scrambled fingerprint leave your phone.", 13.5f, Ui.MUTED, false);
        intro.setLineSpacing(0, 1.3f);
        intro.setPadding(Ui.dp(4), 0, Ui.dp(4), Ui.dp(6));
        c.addView(intro);
        c.addView(section("Protection"));
        boolean sb = Build.VERSION.SDK_INT >= 26;
        c.addView(checkRow(sb, "Safe Browsing", sb ? "On: Google warns you about dangerous sites and downloads" : "Needs Android 8 or later"));
        boolean shield = a.store.shieldLevel > 0;
        c.addView(checkRow(shield, "Shield", shield ? "Blocking ads and trackers" : "Off: ads and trackers can follow you", shield ? null : new Runnable() { public void run() { a.store.shieldLevel = 1; safetyRefresh(); } }));
        c.addView(checkRow(a.store.httpsUpgrade, "HTTPS upgrades", a.store.httpsUpgrade ? "Sites load securely when they can" : "Off", a.store.httpsUpgrade ? null : new Runnable() { public void run() { a.store.httpsUpgrade = true; safetyRefresh(); } }));
        c.addView(checkRow(a.store.fingerprint, "Fingerprinting protection", a.store.fingerprint ? "On" : "Off: sites can identify your phone", a.store.fingerprint ? null : new Runnable() { public void run() { a.store.fingerprint = true; safetyRefresh(); } }));
        int exts = 0;
        for (Ext.Extension e : a.ext.list) if (e.enabled) exts++;
        c.addView(checkRow(true, "Extensions", exts == 0 ? "None installed" : exts + " turned on. Only keep ones you trust", exts == 0 ? null : new Runnable() { public void run() { extensionsPage(); } }));

        c.addView(section("Passwords"));
        final LinearLayout pw = Ui.col(a);
        final int total = a.autofill.logins().length();
        TextView pt = Ui.text(a, total == 0 ? "No saved passwords yet" : total + (total == 1 ? " saved password" : " saved passwords"), 15, Ui.TEXT, false);
        pt.setPadding(0, Ui.dp(12), 0, Ui.dp(8));
        pw.addView(pt);
        if (total > 0) {
            final TextView run = Ui.pillButton(a, "Check passwords", a.accent(), Ui.ON_ACCENT);
            click(run, new Runnable() {
                public void run() {
                    a.autofill.requireUnlock("Check your saved passwords", new Runnable() {
                        public void run() {
                            run.setText("Checking…");
                            run.setEnabled(false);
                            new Thread(new Runnable() {
                                public void run() {
                                    final Extras.Report r = a.extras.checkPasswords(true);
                                    a.ui.post(new Runnable() { public void run() { showPasswordReport(pw, r); } });
                                }
                            }).start();
                        }
                    });
                }
            });
            pw.addView(run, Ui.margins(Ui.lp(-1, Ui.dp(44)), 0, 0, 0, Ui.dp(10)));
        }
        c.addView(pw);
        safetyPage = page("Safety check", c, null);
    }

    private View safetyPage;

    private void safetyRefresh() {
        if (safetyPage != null) a.removeOverlayNow(safetyPage);
        quietPage = true;
        safetyCheck();
        quietPage = false;
    }

    private void showPasswordReport(LinearLayout pw, Extras.Report r) {
        pw.removeAllViews();
        pw.addView(checkRow(r.breached == 0, "Compromised", r.breachError != null ? r.breachError
                : r.breached == 0 ? "None of your passwords were found in known data breaches" : r.breached + " found in data breaches. Change them now", null));
        for (String s : r.breachedSites) pw.addView(siteFix(s));
        pw.addView(checkRow(r.reused == 0, "Reused", r.reused == 0 ? "Every site has its own password" : r.reused + " passwords are used on more than one site", null));
        for (String s : r.reusedSites) pw.addView(siteFix(s));
        pw.addView(checkRow(r.weak == 0, "Weak", r.weak == 0 ? "All your passwords look strong" : r.weak + " are easy to guess", null));
        for (String s : r.weakSites) pw.addView(siteFix(s));
        TextView tip = Ui.text(a, "When you change a password, Tern offers a strong one and saves it for you.", 12.5f, Ui.MUTED, false);
        tip.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
        pw.addView(tip);
    }

    private View siteFix(final String site) {
        final String host = site.split(" · ")[0];
        TextView t = Ui.single(Ui.text(a, "   " + site + "  ›", 13.5f, a.accent(), false));
        t.setPadding(Ui.dp(32), Ui.dp(6), 0, Ui.dp(6));
        click(t, new Runnable() { public void run() { a.closeOverlays(); a.openTab("https://" + host, false); } });
        return t;
    }

    private View checkRow(boolean ok, String title, String sub) { return checkRow(ok, title, sub, null); }

    private View checkRow(boolean ok, String title, String sub, final Runnable fix) {
        LinearLayout r = Ui.row(a);
        r.setMinimumHeight(Ui.dp(58));
        FrameLayout ic = new FrameLayout(a);
        int col = ok ? 0xFF34C759 : 0xFFFF9F0A;
        ic.setBackground(Ui.round(Ui.alpha(col, 0.16f), 16));
        ic.addView(Ui.icon(a, ok ? R.drawable.ic_check : R.drawable.ic_info, col, 18), Ui.flp(Ui.dp(18), Ui.dp(18), Gravity.CENTER));
        r.addView(ic, Ui.lp(Ui.dp(32), Ui.dp(32)));
        LinearLayout tx = Ui.col(a);
        tx.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        tx.addView(Ui.text(a, title, 15, Ui.TEXT, false));
        TextView st = Ui.text(a, sub, 12.5f, Ui.MUTED, false);
        st.setPadding(0, Ui.dp(3), 0, 0);
        tx.addView(st);
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        if (fix != null) {
            TextView b = Ui.pillButton(a, ok ? "Review" : "Turn on", Ui.CHIP, Ui.TEXT);
            click(b, fix);
            r.addView(b, Ui.lp(-2, Ui.dp(36)));
        }
        return r;
    }

    private void clearData() {
        choose("Clear browsing data from", Extras.RANGE_NAMES, new ChoiceHandler() {
            public void pick(int w) { clearDataRange(w); }
        });
    }

    private void clearDataRange(final int range) {
        final boolean[] sel = {true, true, true};
        dialog().setTitle("Clear: " + Extras.RANGE_NAMES[range].toLowerCase(Locale.UK))
                .setMultiChoiceItems(new String[]{"History", "Cookies and site data", "Cached files"}, sel, new DialogInterface.OnMultiChoiceClickListener() {
                    public void onClick(DialogInterface d, int w, boolean c) { sel[w] = c; }
                })
                .setPositiveButton("Clear", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        a.extras.clearRange(Extras.RANGES[range], sel[0], sel[1], sel[2]);
                        a.toast("Cleared");
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    boolean isDefaultBrowser() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                RoleManager rm = a.getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) return rm.isRoleHeld(RoleManager.ROLE_BROWSER);
            }
            android.content.pm.ResolveInfo ri = a.getPackageManager().resolveActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null && a.getPackageName().equals(ri.activityInfo.packageName);
        } catch (Exception e) { return false; }
    }

    private boolean chromeEnabled() {
        try { return a.getPackageManager().getApplicationInfo("com.android.chrome", 0).enabled; } catch (Exception e) { return false; }
    }

    /** Why links from some apps still open somewhere else, and how to fix each case. */
    void linksHelp() {
        LinearLayout c = Ui.col(a);
        boolean def = isDefaultBrowser();
        c.addView(section("Your phone"));
        c.addView(valueRow("Default browser", def ? "Tern ✓" : "Not Tern", new Runnable() { public void run() { makeDefault(); } }));
        TextView n1 = Ui.text(a, def ? "Good: apps that open links in your default browser will use Tern."
                : "This is the main reason links open in Chrome. Tap above, choose Tern, and links from most apps will open here.", 13.5f, Ui.MUTED, false);
        n1.setPadding(0, Ui.dp(6), 0, Ui.dp(10));
        c.addView(n1);
        c.addView(section("Apps with their own browser setting"));
        String[][] apps = {
                {"Gmail", "Settings → General settings → turn off \"Open web links in Gmail\""},
                {"Google app", "Settings → General → turn off \"Open web pages in the Google app\""},
                {"Reddit, Discord, Telegram", "In each app's settings, turn off its in-app browser (it may be called \"Open links in app\" or \"In-app browser\")"},
                {"Facebook, Instagram, LinkedIn, X", "These always use their own viewer: tap ⋯ in it, then \"Open in browser\""}};
        for (String[] ap : apps) {
            LinearLayout r = Ui.col(a);
            r.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
            r.addView(Ui.text(a, ap[0], 16, Ui.TEXT, false));
            TextView sub = Ui.text(a, ap[1], 13, Ui.MUTED, false);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            r.addView(sub);
            c.addView(r);
        }
        if (chromeEnabled()) {
            c.addView(section("Apps that ask for Chrome by name"));
            TextView n2 = Ui.text(a, "A few apps send links straight to Chrome whatever your default is. If you don't use Chrome, you can turn it off: "
                    + "those apps then use your default browser. Chrome stays installed and you can turn it back on at any time.", 13.5f, Ui.MUTED, false);
            n2.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
            c.addView(n2);
            c.addView(valueRow("Open Chrome's app settings", null, new Runnable() {
                public void run() {
                    try {
                        a.suppressLock = true;
                        a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:com.android.chrome")));
                    } catch (Exception e) { a.toast("Open Settings → Apps → Chrome"); }
                }
            }));
        }
        page("Links from other apps", c, null);
    }

    void makeDefault() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                RoleManager rm = a.getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                    if (rm.isRoleHeld(RoleManager.ROLE_BROWSER)) { a.toast("Tern is already your default browser"); return; }
                    a.suppressLock = true;
                    a.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 99);
                    return;
                }
            }
            a.suppressLock = true;
            a.startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (Exception e) {
            a.toast("Open your phone's Settings > Apps > Default apps");
        }
    }

    // ------------------------------------------------------------------ library

    void libraryPage(int tab) {
        final LinearLayout c = Ui.col(a);
        fillLibrary(c, tab);
        page("Library", c, null);
    }

    private void fillLibrary(final LinearLayout c, final int tab) {
        c.removeAllViews();
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout seg = Ui.row(a);
        String[] names = {"Downloads", "Offline", "Archive", "History", "Bookmarks", "Other devices", "Reading list", "Highlights"};
        int[] order = {6, 7, 0, 3, 4, 1, 2, 5};
        for (int oi = 0; oi < order.length; oi++) {
            final int k = order[oi];
            int i = k;
            String nm = k == 6 && a.extras.unreadCount() > 0 ? names[6] + " · " + a.extras.unreadCount() : names[i];
            TextView b = Ui.pillButton(a, nm, i == tab ? a.accent() : Ui.SURFACE, i == tab ? Ui.ON_ACCENT : Ui.TEXT2);
            click(b, new Runnable() { public void run() { fillLibrary(c, k); } });
            seg.addView(b, Ui.margins(Ui.lp(-2, Ui.dp(40)), 0, 0, 8, 0));
        }
        hs.addView(seg);
        c.addView(hs, Ui.margins(Ui.lp(-1, -2), 0, 8, 0, 8));
        if (tab == 5) { fillDevices(c); return; }
        final List<Store.Item> items = tab == 7 ? a.more.highlights() : tab == 6 ? a.store.reading : tab == 0 ? a.store.downloads : tab == 1 ? a.store.offline : tab == 2 ? a.store.archive : tab == 3 ? a.store.history : a.store.bookmarks;
        if (tab == 4) {
            TextView imp = Ui.text(a, "Import bookmarks from Chrome", 14, a.accent(), true);
            imp.setPadding(Ui.dp(12), Ui.dp(6), 0, Ui.dp(10));
            click(imp, new Runnable() { public void run() { pickBookmarksFile(); } });
            c.addView(imp);
        }
        if (items.isEmpty()) {
            String[] empty = tab == 7 ? new String[]{"", "", "", "", "", "", "", "Select text on any page and tap Save highlight. Tap a highlight to jump straight back to it."}
                    : tab == 6 ? new String[]{"", "", "", "", "", "", "Save pages to read later: use Add to reading list in the menu, or long-press a link."} : new String[]{"Files you download appear here.", "Pages you save for offline appear here. Use Save for offline in the menu or Reader.", "Tabs that close or auto-archive appear here so you can bring them back.", "Sites you visit appear here. Private Spaces aren't recorded.", "Pages you bookmark, imported Chrome bookmarks and bookmarks synced from your Google account appear here."};
            TextView e = Ui.text(a, empty[tab], 14, Ui.MUTED, false);
            e.setPadding(0, Ui.dp(24), 0, Ui.dp(24));
            c.addView(e);
        }
        int max = Math.min(items.size(), 300);
        for (int i = 0; i < max; i++) {
            final Store.Item it = items.get(i);
            String sub = tab == 7 ? (it.extra == null || it.extra.isEmpty() ? Ui.host(it.url) : it.extra) + " · " + Ui.ago(it.time) : tab == 6 ? Ui.host(it.url) + ("read".equals(it.extra) ? " · Read" : " · Unread") : tab == 0 ? a.feat.downloadStatus(it) : tab == 1 ? Ui.host(it.extra) : tab == 2 ? "From " + it.extra + " · " + Ui.ago(it.time) + " ago" : tab == 4 ? Ui.host(it.url) : Ui.host(it.url) + " · " + Ui.ago(it.time);
            int icon = tab == 7 ? R.drawable.ic_star : tab == 6 ? ("read".equals(it.extra) ? R.drawable.ic_check : R.drawable.ic_reader) : tab == 0 ? R.drawable.ic_download : tab == 1 ? R.drawable.ic_reader : tab == 2 ? R.drawable.ic_archive : tab == 4 ? R.drawable.ic_star : R.drawable.ic_history;
            View row = actionRow(icon, it.title == null || it.title.isEmpty() ? Ui.host(it.url) : it.title, sub, new Runnable() {
                public void run() {
                    if (tab == 0) { a.openDownload(it); return; }
                    a.closeOverlays();
                    if (tab == 2) a.store.archive.remove(it);
                    a.openTab(it.url, false);
                }
            });
            longClick(row, new Runnable() {
                public void run() {
                    if (tab == 7) {
                        choose("Highlight", new String[]{"Remove", "Copy text", "Copy link"}, new ChoiceHandler() {
                            public void pick(int w) {
                                if (w == 0) { items.remove(it); a.more.saveHighlights(items); fillLibrary(c, tab); }
                                else if (w == 1) a.copy(it.title);
                                else a.copy(it.url);
                            }
                        });
                        return;
                    }
                    if (tab == 6) {
                        choose(it.title, new String[]{"read".equals(it.extra) ? "Mark as unread" : "Mark as read", "Remove", "Copy link"}, new ChoiceHandler() {
                            public void pick(int w) {
                                if (w == 0) it.extra = "read".equals(it.extra) ? "unread" : "read";
                                else if (w == 1) items.remove(it);
                                else a.copy(it.url);
                                fillLibrary(c, tab);
                            }
                        });
                        return;
                    }
                    choose(it.title, new String[]{"Remove", "Copy link"}, new ChoiceHandler() {
                        public void pick(int w) {
                            if (w == 0) {
                                items.remove(it);
                                if (tab == 1 && it.url.startsWith("file://")) new File(it.url.substring(7)).delete();
                                fillLibrary(c, tab);
                            } else a.copy(tab == 1 ? it.extra : it.url);
                        }
                    });
                }
            });
            c.addView(row);
        }
        if (tab == 0) {
            boolean running = false;
            for (int i = 0; i < Math.min(5, items.size()); i++) { String st = a.feat.downloadStatus(items.get(i)); if (st.contains("%") || st.startsWith("Starting")) running = true; }
            if (running) a.ui.postDelayed(new Runnable() { public void run() { if (c.isAttachedToWindow()) fillLibrary(c, 0); } }, 1500);
        }
        if (!items.isEmpty() && (tab == 2 || tab == 3)) {
            TextView clear = Ui.text(a, tab == 2 ? "Clear archive" : "Clear history", 14, a.accent(), true);
            clear.setPadding(Ui.dp(12), Ui.dp(16), 0, Ui.dp(8));
            click(clear, new Runnable() { public void run() { items.clear(); fillLibrary(c, tab); } });
            c.addView(clear);
        }
        // locked Spaces
        for (int i = 0; i < a.store.spaces.size(); i++) {
            final Store.Space s = a.store.spaces.get(i);
            if (!s.locked) continue;
            final int idx = i;
            final boolean isLocked = !a.unlocked.contains(s.id);
            LinearLayout card = Ui.row(a);
            card.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
            card.setBackground(Ui.round(Ui.blend(Ui.BG, s.color, 0.1f), 18));
            FrameLayout ic = new FrameLayout(a);
            ic.setBackground(Ui.round(Ui.blend(Ui.BG, s.color, 0.2f), 22));
            ic.addView(Ui.icon(a, R.drawable.ic_lock, s.color, 20), Ui.flp(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
            card.addView(ic, Ui.lp(Ui.dp(44), Ui.dp(44)));
            LinearLayout tx = Ui.col(a);
            tx.setPadding(Ui.dp(14), 0, Ui.dp(8), 0);
            tx.addView(Ui.text(a, s.name + (isLocked ? " is locked" : " is unlocked"), 15, Ui.TEXT, true));
            TextView sub = Ui.text(a, isLocked ? "Unlock with fingerprint or screen lock" : "Locks again when you leave Tern", 13, Ui.MUTED, false);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(sub);
            card.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView b = Ui.pillButton(a, isLocked ? "Unlock" : "Open", s.color, Ui.ON_ACCENT);
            click(b, new Runnable() { public void run() { a.closeOverlays(); a.switchSpace(idx); } });
            card.addView(b, Ui.lp(-2, Ui.dp(40)));
            c.addView(card, Ui.margins(Ui.lp(-1, -2), 0, 20, 0, 0));
        }
    }

    // ------------------------------------------------------------------ extensions & Boosts

    void extensionsPage() {
        final LinearLayout c = Ui.col(a);
        ImageButton file = Ui.iconButton(a, R.drawable.ic_download, Ui.TEXT2, 0, 48, "Install from file");
        click(file, new Runnable() {
            public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                a.suppressLock = true;
                a.startActivityForResult(i, MainActivity.REQ_EXT_FILE);
            }
        });
        fillExtensions(c);
        page("Extensions", c, file);
    }

    private LinearLayout extList;

    private void fillExtensions(final LinearLayout c) {
        extList = c;
        c.removeAllViews();
        LinearLayout store = Ui.row(a);
        store.setPadding(Ui.dp(16), Ui.dp(16), Ui.dp(16), Ui.dp(16));
        store.setBackground(Ui.ripple(Ui.roundStroke(Ui.SURFACE, 18, Ui.LINE, 1)));
        LinearLayout st = Ui.col(a);
        st.addView(Ui.text(a, "Get extensions from Chrome Web Store", 15, Ui.TEXT, true));
        TextView ss = Ui.text(a, "Open any extension's page and tap “Add to Tern”", 13, Ui.MUTED, false);
        ss.setPadding(0, Ui.dp(4), 0, 0);
        st.addView(ss);
        store.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));
        store.addView(Ui.icon(a, R.drawable.ic_share, a.accent(), 20));
        click(store, new Runnable() { public void run() { a.closeOverlays(); a.openTab("https://chromewebstore.google.com/", false); } });
        c.addView(store, Ui.margins(Ui.lp(-1, -2), 0, 12, 0, 0));

        c.addView(section("Installed"));
        if (a.ext.list.isEmpty()) {
            TextView e = Ui.text(a, "No extensions yet.", 14, Ui.MUTED, false);
            e.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
            c.addView(e);
        }
        for (final Ext.Extension e : a.ext.list) {
            LinearLayout r = Ui.row(a);
            r.setMinimumHeight(Ui.dp(72));
            Bitmap bm = e.icon();
            if (bm != null) {
                ImageView iv = new ImageView(a);
                iv.setImageBitmap(bm);
                r.addView(iv, Ui.lp(Ui.dp(40), Ui.dp(40)));
            } else r.addView(Ui.letterTile(a, e.name, 40, 12));
            LinearLayout tx = Ui.col(a);
            tx.setPadding(Ui.dp(14), 0, Ui.dp(8), 0);
            tx.addView(Ui.single(Ui.text(a, e.name, 15, Ui.TEXT, true)));
            String badge = a.extRt.badge(e);
            TextView d = Ui.text(a, (e.version.isEmpty() ? "" : "v" + e.version + " · ") + (badge.isEmpty() ? "" : badge + " · ") + (e.hosts.isEmpty() ? "No site access" : e.accessSummary()), 12.5f, Ui.MUTED, false);
            d.setMaxLines(2);
            d.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(d);
            r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
            Toggle sw = toggle(e.enabled);
            sw.setContentDescription("Turn " + e.name + " on or off");
            sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    a.ext.setEnabled(e, on);
                    if (on) a.extRt.start(e); else a.extRt.stop(e);
                    a.layoutChrome();
                }
            });
            r.addView(sw);
            click(r, new Runnable() { public void run() { extensionDetails(e); } });
            c.addView(r);
            c.addView(Ui.divider(a));
        }

        LinearLayout uh = Ui.row(a);
        uh.setPadding(0, Ui.dp(22), 0, Ui.dp(6));
        uh.addView(Ui.label(a, "User scripts"), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView nus = Ui.pillButton(a, "Add", a.accent(), Ui.ON_ACCENT);
        click(nus, new Runnable() { public void run() { a.feat.addUserScriptDialog(); } });
        uh.addView(nus, Ui.lp(-2, Ui.dp(36)));
        c.addView(uh);
        if (a.store.userScripts.length() == 0) {
            TextView e = Ui.text(a, "Run Greasemonkey/Tampermonkey-style scripts. Open any .user.js link (for example on Greasy Fork) to install it.", 13, Ui.MUTED, false);
            e.setLineSpacing(0, 1.3f);
            c.addView(e);
        }
        for (int i = 0; i < a.store.userScripts.length(); i++) {
            final JSONObject us = a.store.userScripts.optJSONObject(i);
            if (us == null) continue;
            final int idx = i;
            c.addView(actionRow(R.drawable.ic_reader, us.optString("name") + (us.optBoolean("enabled", true) ? "" : " (off)"), us.optString("description"), new Runnable() {
                public void run() {
                    choose(us.optString("name"), new String[]{us.optBoolean("enabled", true) ? "Turn off" : "Turn on", "Remove"}, new ChoiceHandler() {
                        public void pick(int w) {
                            if (w == 0) { try { us.put("enabled", !us.optBoolean("enabled", true)); } catch (Exception ignored) {} }
                            else a.store.userScripts.remove(idx);
                            fillExtensions(c);
                        }
                    });
                }
            }));
        }
        boolean anyFeatured = false;
        for (final String[] fx : FEATURED) {
            if (a.ext.find(fx[0]) != null) continue;
            if (!anyFeatured) { c.addView(section("Featured")); anyFeatured = true; }
            c.addView(actionRow(R.drawable.ic_puzzle, fx[1], fx[2], new Runnable() { public void run() { installFromStore(fx[0]); } }));
        }
        if (a.account.remoteExtensions.length() > 0) {
            c.addView(section("From your other devices"));
            for (int i = 0; i < a.account.remoteExtensions.length(); i++) {
                final JSONObject re = a.account.remoteExtensions.optJSONObject(i);
                if (re == null || a.ext.find(re.optString("id")) != null) continue;
                c.addView(actionRow(R.drawable.ic_puzzle, re.optString("name"), "Tap to install", new Runnable() { public void run() { installFromStore(re.optString("id")); } }));
            }
        }
        LinearLayout bh = Ui.row(a);
        bh.setPadding(0, Ui.dp(22), 0, Ui.dp(6));
        bh.addView(Ui.label(a, "Boosts"), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView nb = Ui.pillButton(a, "New Boost", a.accent(), Ui.ON_ACCENT);
        click(nb, new Runnable() {
            public void run() {
                Store.Tab t = a.currentTab();
                String h = t == null ? "" : Ui.host(t.url);
                if (h.isEmpty()) { a.toast("Open the site you want to Boost first"); return; }
                boostEditor(h);
            }
        });
        bh.addView(nb, Ui.lp(-2, Ui.dp(36)));
        c.addView(bh);
        java.util.Iterator<String> it = a.store.boosts.keys();
        boolean any = false;
        while (it.hasNext()) {
            final String host = it.next();
            JSONObject b = a.store.boosts.optJSONObject(host);
            if (b == null || b.length() == 0) continue;
            any = true;
            c.addView(actionRow(R.drawable.ic_sparkle, host, boostSummary(b), new Runnable() { public void run() { boostEditor(host); } }));
        }
        if (!any) {
            TextView e = Ui.text(a, "Boosts restyle a site just for you: hide comments, make text larger, darken it, or zap away anything annoying.", 13, Ui.MUTED, false);
            e.setLineSpacing(0, 1.3f);
            c.addView(e);
        }
        TextView note = Ui.text(a, "Chrome extensions run with their background pages, pop-ups, options and network rules. Not supported yet: Manifest V2 request blocking (classic uBlock Origin — use uBlock Origin Lite), DevTools panels, and scripts inside cross-site frames. Content scripts share the page's JavaScript world.", 12.5f, Ui.MUTED, false);
        note.setLineSpacing(0, 1.3f);
        note.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        note.setBackground(Ui.round(Ui.SURFACE, 14));
        c.addView(note, Ui.margins(Ui.lp(-1, -2), 0, 24, 0, 0));
    }

    private static String boostSummary(JSONObject b) {
        List<String> p = new ArrayList<>();
        if (b.optBoolean("larger")) p.add("larger text");
        if (b.optBoolean("comments")) p.add("hide comments");
        if (b.optBoolean("dark")) p.add("dark");
        JSONArray z = b.optJSONArray("zap");
        if (z != null && z.length() > 0) p.add(z.length() + " zapped");
        if (!b.optString("css", "").isEmpty()) p.add("custom CSS");
        if (p.isEmpty()) return "No changes";
        StringBuilder s = new StringBuilder();
        for (String x : p) { if (s.length() > 0) s.append(" · "); s.append(x); }
        return s.substring(0, 1).toUpperCase() + s.substring(1);
    }

    private void extensionDetails(final Ext.Extension e) {
        StringBuilder m = new StringBuilder();
        if (!e.description.isEmpty()) m.append(e.description).append("\n\n");
        m.append("Version ").append(e.version).append(" · Manifest V").append(e.mv).append("\n");
        m.append("Access: ").append(e.accessSummary());
        if (e.dnr.ruleCount > 0) m.append("\nNetwork rules: ").append(String.format(Locale.UK, "%,d", e.dnr.ruleCount));
        if (e.webRequestBlocking) m.append("\n\nUses Manifest V2 request blocking, which Tern can't run.");
        AlertDialog.Builder d = dialog().setTitle(e.name).setMessage(m.toString());
        if (e.options != null) d.setNeutralButton("Options", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface di, int w) { openExtPage(e, e.options, "page"); }
        });
        d.setPositiveButton("Close", null)
                .setNegativeButton("Remove", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        a.extRt.stop(e);
                        a.ext.remove(e);
                        if (extList != null) fillExtensions(extList);
                        a.layoutChrome();
                        a.toast(e.name + " removed");
                    }
                }).show();
    }

    private void updateStoreChip(String url) {
        final String id = Ext.storeId(url);
        if (id == null) {
            if (storeChip != null) { MainActivity.detach(storeChip); storeChip = null; }
            return;
        }
        final Ext.Extension existing = a.ext.find(id);
        if (storeChip != null) MainActivity.detach(storeChip);
        LinearLayout chip = Ui.row(a);
        chip.setPadding(Ui.dp(16), 0, Ui.dp(18), 0);
        chip.setBackground(Ui.ripple(Ui.round(existing == null ? a.accent() : Ui.SURFACE, 24)));
        chip.setElevation(Ui.dp(6));
        chip.addView(Ui.icon(a, existing == null ? R.drawable.ic_puzzle : R.drawable.ic_check, existing == null ? Ui.ON_ACCENT : a.accent(), 18));
        TextView t = Ui.text(a, existing == null ? "Add to Tern" : "Added to Tern · Remove", 14, existing == null ? Ui.ON_ACCENT : Ui.TEXT, true);
        t.setPadding(Ui.dp(8), 0, 0, 0);
        chip.addView(t);
        click(chip, new Runnable() {
            public void run() {
                if (existing != null) { a.extRt.stop(existing); a.ext.remove(existing); a.toast(existing.name + " removed"); a.layoutChrome(); return; }
                installFromStore(id);
            }
        });
        FrameLayout.LayoutParams lp = Ui.flp(-2, Ui.dp(48), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = a.barInset() + Ui.dp(4);
        chip.setBackground(existing == null ? Ui.round(a.accent(), 24) : Ui.glass(24));
        a.chipLayer.addView(chip, lp);
        storeChip = chip;
    }

    void installFromStore(final String id) {
        a.toast("Fetching extension…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final Ext.Extension e = a.ext.installFromStore(id);
                    a.ext.setEnabled(e, false);
                    a.ui.post(new Runnable() { public void run() { confirmInstall(e); } });
                } catch (final Exception ex) {
                    a.ui.post(new Runnable() { public void run() { a.toast("Couldn't add it: " + ex.getMessage()); } });
                }
            }
        }).start();
    }

    void installExtensionFile(final Uri uri) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    final Ext.Extension e = a.ext.installFromUri(uri);
                    a.ext.setEnabled(e, false);
                    a.ui.post(new Runnable() { public void run() { confirmInstall(e); } });
                } catch (final Exception ex) {
                    a.ui.post(new Runnable() { public void run() { a.toast("Couldn't install: " + ex.getMessage()); } });
                }
            }
        }).start();
    }

    private void confirmInstall(final Ext.Extension e) {
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        LinearLayout head = Ui.row(a);
        Bitmap bm = e.icon();
        if (bm != null) { ImageView iv = new ImageView(a); iv.setImageBitmap(bm); head.addView(iv, Ui.lp(Ui.dp(44), Ui.dp(44))); }
        else head.addView(Ui.letterTile(a, e.name, 44, 12));
        TextView title = Ui.text(a, "Add “" + e.name + "” to Tern?", 17, Ui.TEXT, true);
        title.setPadding(Ui.dp(12), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(head);
        TextView can = Ui.text(a, "It will be able to:", 14, Ui.TEXT2, false);
        can.setPadding(0, Ui.dp(16), 0, Ui.dp(6));
        c.addView(can);
        c.addView(bullet(e.hosts.isEmpty() ? "Nothing on the pages you visit" : e.accessSummary()));
        if (e.manifest.has("declarative_net_request")) c.addView(bullet("Block or change requests sites make"));
        c.addView(bullet("Store data on this device"));
        if (e.webRequestBlocking) c.addView(warn("This extension filters web requests the older Manifest V2 way, which Tern can't run, so some of its blocking won't work. For ad blocking, uBlock Origin Lite works fully."));
        else if (!e.doesSomething()) c.addView(warn("This extension doesn't seem to do anything Tern can run."));
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(18), 0, 0);
        TextView cancel = Ui.pillButton(a, "Cancel", Ui.SURFACE, Ui.TEXT);
        cancel.setBackground(Ui.ripple(Ui.roundStroke(Ui.SURFACE, 24, Ui.LINE2, 1)));
        click(cancel, new Runnable() { public void run() { a.extRt.stop(e); a.ext.remove(e); a.removeOverlay(holder[0]); a.refreshChrome(); } });
        TextView add = Ui.pillButton(a, "Add extension", a.accent(), Ui.ON_ACCENT);
        click(add, new Runnable() {
            public void run() {
                a.ext.setEnabled(e, true);
                a.extRt.restart(e);
                a.removeOverlay(holder[0]);
                a.toast(e.name + " added");
                a.layoutChrome();
                WebView cw = a.currentWebView();
                if (cw != null && Ext.storeId(cw.getUrl()) == null) cw.reload();
                if (extList != null && extList.isAttachedToWindow()) fillExtensions(extList);
                a.refreshChrome();
            }
        });
        btns.addView(cancel, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(48), 1f), 0, 0, 6, 0));
        btns.addView(add, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(48), 1f), 6, 0, 0, 0));
        c.addView(btns);
        holder[0] = sheet(c);
    }

    private View bullet(String s) {
        LinearLayout r = Ui.row(a);
        r.setGravity(Gravity.TOP);
        r.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
        r.addView(Ui.text(a, "•", 14, a.accent(), true));
        TextView t = Ui.text(a, s, 14, Ui.TEXT2, false);
        t.setPadding(Ui.dp(8), 0, 0, 0);
        r.addView(t);
        return r;
    }

    private View warn(String s) {
        TextView t = Ui.text(a, s, 13, Ui.WARN, false);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
        t.setBackground(Ui.round(Ui.alpha(Ui.WARN, 0.14f), 12));
        LinearLayout.LayoutParams lp = Ui.lp(-1, -2);
        lp.topMargin = Ui.dp(12);
        t.setLayoutParams(lp);
        return t;
    }

    void boostEditor(final String host) {
        if (host == null || host.isEmpty()) { a.toast("Open a site first"); return; }
        final JSONObject b = a.store.boost(host);
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        LinearLayout head = Ui.row(a);
        head.addView(Ui.icon(a, R.drawable.ic_sparkle, a.accent(), 20));
        TextView t = Ui.text(a, "Boost " + host, 18, Ui.TEXT, true);
        t.setPadding(Ui.dp(10), 0, 0, 0);
        head.addView(t);
        c.addView(head, Ui.margins(Ui.lp(-1, -2), 0, 0, 0, 8));
        final Runnable apply = new Runnable() {
            public void run() {
                WebView w = a.currentWebView();
                if (w != null && host.equals(Ui.host(w.getUrl()))) w.reload();
            }
        };
        String[] keys = {"larger", "comments", "dark", "wide"};
        String[] labels = {"Larger text", "Hide comments", "Dark this site", "Full-width layout"};
        for (int i = 0; i < keys.length; i++) {
            final String k = keys[i];
            c.addView(switchRow(labels[i], null, b.optBoolean(k), new Toggled() {
                public void set(boolean on) { try { b.put(k, on); } catch (Exception ignored) {} }
            }));
            c.addView(Ui.divider(a));
        }
        JSONArray z = b.optJSONArray("zap");
        final int zapped = z == null ? 0 : z.length();
        c.addView(valueRow("Zap elements", zapped == 0 ? "Tap to hide things" : zapped + " hidden", new Runnable() {
            public void run() { a.removeOverlay(holder[0]); startZap(); }
        }));
        if (zapped > 0) {
            TextView reset = Ui.text(a, "Bring back zapped elements", 13.5f, a.accent(), true);
            reset.setPadding(0, Ui.dp(4), 0, Ui.dp(10));
            click(reset, new Runnable() { public void run() { b.remove("zap"); a.removeOverlay(holder[0]); apply.run(); } });
            c.addView(reset);
        }
        c.addView(section("Custom CSS"));
        final EditText css = new EditText(a);
        css.setText(b.optString("css", ""));
        css.setHint("e.g. .sidebar { display: none }");
        css.setHintTextColor(Ui.DIM);
        css.setTextColor(Ui.TEXT);
        css.setTypeface(Typeface.MONOSPACE);
        css.setTextSize(13);
        css.setMinLines(3);
        css.setGravity(Gravity.TOP);
        css.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
        css.setBackground(Ui.round(Ui.BG, 12));
        c.addView(css, Ui.lp(-1, -2));
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(16), 0, 0);
        TextView del = Ui.pillButton(a, "Delete Boost", Ui.SURFACE, Ui.TEXT);
        del.setBackground(Ui.ripple(Ui.roundStroke(Ui.SURFACE, 22, Ui.LINE2, 1)));
        click(del, new Runnable() {
            public void run() { a.store.boosts.remove(host); a.removeOverlay(holder[0]); apply.run(); if (extList != null && extList.isAttachedToWindow()) fillExtensions(extList); }
        });
        TextView save = Ui.pillButton(a, "Save", a.accent(), Ui.ON_ACCENT);
        click(save, new Runnable() {
            public void run() {
                String v = css.getText().toString();
                try { if (v.trim().isEmpty()) b.remove("css"); else b.put("css", v); } catch (Exception ignored) {}
                a.removeOverlay(holder[0]);
                apply.run();
                if (extList != null && extList.isAttachedToWindow()) fillExtensions(extList);
            }
        });
        btns.addView(del, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 0, 0, 6, 0));
        btns.addView(save, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 6, 0, 0, 0));
        c.addView(btns);
        holder[0] = sheet(c);
    }

    void startZap() {
        Store.Tab t = a.currentTab();
        WebView w = a.currentWebView();
        if (t == null || w == null) return;
        if (zapJs == null) {
            try { zapJs = new String(Ext.readAll(a.getAssets().open("zap.js")), "UTF-8"); } catch (Exception e) { return; }
        }
        a.zapTab = t.id;
        w.evaluateJavascript(zapJs, null);
        LinearLayout bar = Ui.row(a);
        bar.setPadding(Ui.dp(18), 0, Ui.dp(8), 0);
        bar.setBackground(Ui.round(Ui.SURFACE, 26));
        bar.setElevation(Ui.dp(8));
        bar.addView(Ui.icon(a, R.drawable.ic_sparkle, a.accent(), 18));
        zapCount = Ui.text(a, "Tap things to hide them", 14, Ui.TEXT, false);
        zapCount.setPadding(Ui.dp(10), 0, Ui.dp(10), 0);
        bar.addView(zapCount, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView done = Ui.pillButton(a, "Done", a.accent(), Ui.ON_ACCENT);
        click(done, new Runnable() { public void run() { endZap(); } });
        bar.addView(done, Ui.lp(-2, Ui.dp(40)));
        FrameLayout.LayoutParams lp = Ui.flp(-1, Ui.dp(56), Gravity.BOTTOM);
        lp.setMargins(Ui.dp(12), 0, Ui.dp(12), a.barInset() + Ui.dp(2));
        bar.setBackground(Ui.glass(26));
        a.chipLayer.addView(bar, lp);
        zapBar = bar;
    }

    void onZapped(String tabId, String selector) {
        if (!tabId.equals(a.zapTab) || selector == null || selector.length() > 300 || selector.contains("{") || selector.contains("}") || selector.contains(";")) return;
        Store.Tab t = a.store.findTab(tabId);
        if (t == null) return;
        JSONObject b = a.store.boost(Ui.host(t.url));
        JSONArray z = b.optJSONArray("zap");
        if (z == null) { z = new JSONArray(); try { b.put("zap", z); } catch (Exception ignored) {} }
        z.put(selector);
        if (zapCount != null) zapCount.setText(z.length() + " hidden on this site");
    }

    void endZap() {
        WebView w = a.webviews.get(a.zapTab);
        if (w != null) w.evaluateJavascript("window.__bastionZapOff&&window.__bastionZapOff();", null);
        a.zapTab = null;
        if (zapBar != null) { MainActivity.detach(zapBar); zapBar = null; }
        a.toast("Boost saved");
    }

    // ------------------------------------------------------------------ find in page

    private String lastFind = "";

    void findText(String q) { lastFind = q; findQuiet = true; findBar(); }

    /** Set by findText: the search came with the words to find, so the keyboard can stay down. */
    private boolean findQuiet;

    /** The open find bar and its page: however it closes (Back, ✕, Esc) the highlights go with it. */
    private View findWrap;
    private WebView findWeb;

    /** Switched tab with Find open: its matches belong to the other page, so the bar goes too. */
    void closeFindIfStale() {
        if (findWrap != null && findWeb != a.currentWebView() && a.overlays.contains(findWrap)) a.removeOverlayNow(findWrap);
    }

    void findBar() {
        final WebView w = a.currentWebView();
        if (w == null) return;
        if (findWrap != null && a.overlays.contains(findWrap)) a.removeOverlayNow(findWrap);
        final LinearLayout bar = Ui.row(a);
        bar.setPadding(Ui.dp(14), 0, Ui.dp(4), 0);
        bar.setBackground(Ui.round(Ui.SURFACE, 26));
        bar.setElevation(Ui.dp(8));
        final EditText in = new EditText(a);
        in.setSingleLine(true);
        in.setHint("Find in page");
        in.setHintTextColor(Ui.MUTED);
        in.setTextColor(Ui.TEXT);
        in.setBackground(null);
        in.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        bar.addView(in, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView count = Ui.text(a, "", 13, Ui.MUTED, false);
        count.setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
        bar.addView(count);
        ImageButton up = Ui.iconButton(a, R.drawable.ic_back, Ui.TEXT, 0, 44, "Previous match");
        up.setRotation(90);
        ImageButton down = Ui.iconButton(a, R.drawable.ic_forward, Ui.TEXT, 0, 44, "Next match");
        down.setRotation(90);
        ImageButton close = Ui.iconButton(a, R.drawable.ic_close, Ui.TEXT, 0, 44, "Close find");
        bar.addView(up);
        bar.addView(down);
        bar.addView(close);
        final FrameLayout wrap = new FrameLayout(a);
        // within thumb reach: at the bottom (above the keyboard) unless the toolbar lives at the top
        boolean bottom = !a.wide || a.wideBarBottom();
        FrameLayout.LayoutParams lp = Ui.flp(-1, Ui.dp(52), bottom ? Gravity.BOTTOM : Gravity.TOP);
        lp.setMargins(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        wrap.addView(bar, lp);
        if (!lastFind.isEmpty()) { in.setText(lastFind); in.selectAll(); }
        w.setFindListener(new WebView.FindListener() {
            public void onFindResultReceived(int ord, int n, boolean done) {
                count.setText(n == 0 ? (in.getText().length() == 0 ? "" : "No matches") : (ord + 1) + "/" + n);
                count.setTextColor(n == 0 && in.getText().length() > 0 ? 0xFFFF453A : Ui.MUTED);
            }
        });
        in.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {}
            public void afterTextChanged(Editable e) { lastFind = e.toString(); w.findAllAsync(e.toString()); }
        });
        in.setOnEditorActionListener(new TextView.OnEditorActionListener() {   // the keyboard's search key: next match
            public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                // Enter on a keyboard comes as key down and key up: one press, one match (Shift+Enter goes back)
                if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
                w.findNext(e == null || !e.isShiftPressed());
                return true;
            }
        });
        click(up, new Runnable() { public void run() { a.hideKeyboard(); w.findNext(false); } });
        click(down, new Runnable() { public void run() { a.hideKeyboard(); w.findNext(true); } });
        click(close, new Runnable() { public void run() { a.removeOverlay(wrap); } });
        findWrap = wrap;
        findWeb = w;
        // the find bar must not block page touches, so it lives in the overlay without a scrim
        wrap.setClickable(false);
        wrap.setTag("noblur");
        a.pushOverlay(wrap);
        // text carried in (a selection, "find …" in the search bar, or last time's search) is searched straight away;
        // the watcher above only hears typing, so without this the matches never showed
        final boolean preset = in.getText().length() > 0;
        if (preset) w.findAllAsync(in.getText().toString());
        in.requestFocus();
        boolean handedIn = findQuiet;
        findQuiet = false;
        if (preset && handedIn) return;   // came with text to look for: show the matches, not the keyboard
        in.postDelayed(new Runnable() {
            public void run() {
                InputMethodManager im = (InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (im != null) im.showSoftInput(in, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 120);
    }

    // ------------------------------------------------------------------ long-press link menu and Peek

    boolean linkMenu(final WebView w) {
        final WebView.HitTestResult r = w.getHitTestResult();
        if (r == null) return false;
        final int type = r.getType();
        // email addresses, phone numbers and addresses: what you'd want to do with them, not a web-link menu
        if (type == WebView.HitTestResult.EMAIL_TYPE) { contactMenu("mailto:", r.getExtra()); return true; }
        if (type == WebView.HitTestResult.PHONE_TYPE) { contactMenu("tel:", r.getExtra()); return true; }
        if (type == WebView.HitTestResult.GEO_TYPE) { contactMenu("geo:", r.getExtra()); return true; }
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            String href = r.getExtra();
            String low = href == null ? "" : href.toLowerCase(Locale.ROOT);
            for (String sc : new String[]{"mailto:", "tel:", "sms:", "geo:"})
                if (low.startsWith(sc)) { contactMenu(sc, href.substring(sc.length())); return true; }
            // like Lens: holding a link previews it; the full menu is one tap away inside the preview
            if (peekOnHold() && href != null && href.startsWith("http")) peek(href); else showLinkMenu(href, null);
            return true;
        }
        if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            final String img = r.getExtra();
            Handler h = new Handler(Looper.getMainLooper(), new Handler.Callback() {
                public boolean handleMessage(Message m) {
                    String link = m.getData().getString("url");
                    showLinkMenu(link != null ? link : img, img);
                    return true;
                }
            });
            w.requestFocusNodeHref(h.obtainMessage());
            return true;
        }
        if (type == WebView.HitTestResult.IMAGE_TYPE) {
            showLinkMenu(null, r.getExtra());
            return true;
        }
        return false;
    }

    /** Holding an email address, phone number or map address: send / call / open in Maps, copy, share. */
    private void contactMenu(final String scheme, String raw) {
        if (raw == null) return;
        String v = Uri.decode(raw);
        // "a@b.com?subject=…" or "tel:+1 555;ext=2": the part you'd copy is before the extras
        final String value = (scheme.equals("geo:") ? v : v.replaceFirst("[?;].*$", "")).trim();
        if (value.isEmpty()) return;
        final boolean mail = scheme.equals("mailto:"), phone = scheme.equals("tel:"), sms = scheme.equals("sms:");
        final String target = scheme.equals("geo:") && !v.matches("^-?[0-9.]+,-?[0-9.].*") ? "geo:0,0?q=" + Uri.encode(v) : scheme + raw;
        final LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        TextView head = Ui.single(Ui.text(a, value, 16, Ui.TEXT, true));
        head.setPadding(Ui.dp(8), 0, Ui.dp(8), Ui.dp(10));
        c.addView(head);
        final Runnable open = new Runnable() {
            public void run() {
                try {
                    a.suppressLock = true;
                    a.startActivity(new Intent(mail ? Intent.ACTION_SENDTO : phone ? Intent.ACTION_DIAL : Intent.ACTION_VIEW, Uri.parse(target)));
                } catch (Exception e) { flash("No app can open this"); }
            }
        };
        String openLabel = mail ? "Send email" : phone ? "Call" : sms ? "Send message" : "Open in Maps";
        int openIcon = scheme.equals("geo:") ? R.drawable.ic_forward : R.drawable.ic_share;
        c.addView(actionRow(openIcon, openLabel, null, new Runnable() { public void run() { a.removeOverlay(holder[0]); open.run(); } }));
        if (phone) c.addView(actionRow(R.drawable.ic_share, "Send message", null, new Runnable() {
            public void run() {
                a.removeOverlay(holder[0]);
                try { a.suppressLock = true; a.startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("sms:" + Uri.encode(value)))); } catch (Exception e) { flash("No app can send messages"); }
            }
        }));
        c.addView(actionRow(R.drawable.ic_copy, mail ? "Copy email address" : phone || sms ? "Copy number" : "Copy address", null, new Runnable() {
            public void run() { a.removeOverlay(holder[0]); a.copy(value); }
        }));
        c.addView(actionRow(R.drawable.ic_share, "Share", null, new Runnable() { public void run() { a.removeOverlay(holder[0]); a.share(value, null); } }));
        holder[0] = sheet(c);
    }

    private void showLinkMenu(final String link, final String img) {
        final LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        // header: the site's icon, its name in bold, and the rest of the address under it
        String shown = link != null ? link : img;
        LinearLayout hd = Ui.row(a);
        hd.setPadding(Ui.dp(8), 0, Ui.dp(8), Ui.dp(10));
        if (link != null && link.startsWith("http")) hd.addView(favicon(link, Ui.host(link), 22), Ui.lp(Ui.dp(24), Ui.dp(24)));
        LinearLayout hx = Ui.col(a);
        hx.setPadding(Ui.dp(link != null && link.startsWith("http") ? 12 : 4), 0, 0, 0);
        hx.addView(Ui.single(Ui.text(a, shown != null && shown.startsWith("http") ? Ui.host(shown) : (shown == null ? "" : shown), 15, Ui.TEXT, true)));
        TextView full = Ui.single(Ui.text(a, shown == null ? "" : shown.replaceFirst("^https?://(www\\.)?", ""), 12.5f, Ui.MUTED, false));
        hx.addView(full);
        hd.addView(hx, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(hd);
        final List<Cmd> items = new ArrayList<>();
        if (link != null && link.startsWith("http")) {
            // already open? jump to it
            final Store.Tab open = a.findOpen(link, null);
            if (open != null) items.add(new Cmd(R.drawable.ic_forward, "Switch to open tab", null, null, new Runnable() { public void run() { a.selectTab(open); } }));
            // an installed app that handles this link (YouTube, Maps, Amazon…)
            final String app = a.appNameFor(link);
            if (app != null) items.add(new Cmd(R.drawable.ic_share, "Open in " + app, null, null, new Runnable() { public void run() { a.openInApp(link); } }));
        }
        if (link != null && !link.startsWith("javascript:")) {
            items.add(new Cmd(R.drawable.ic_eye, "Peek", null, null, new Runnable() { public void run() { peek(link); } }));
            items.add(new Cmd(R.drawable.ic_plus, "Open in new tab", null, null, new Runnable() { public void run() { a.openTab(link, false); } }));
            items.add(new Cmd(R.drawable.ic_archive, "Open in background", null, null, new Runnable() {
                public void run() {
                    final Store.Tab bt = a.openTab(link, true);
                    snackbar("Opened in a new tab", "Switch", new Runnable() { public void run() { if (bt != null) a.selectTab(bt); } });
                }
            }));
            items.add(new Cmd(R.drawable.ic_lock, "Open in private tab", null, null, new Runnable() { public void run() { a.extras.openPrivateTab(link); } }));
            items.add(new Cmd(R.drawable.ic_reader, "Add link to reading list", null, null, new Runnable() { public void run() { a.extras.addToReadingList(null, link); } }));
            if (a.wide) items.add(new Cmd(R.drawable.ic_split, "Open in split view", null, null, new Runnable() { public void run() { a.openInSplit(link); } }));
            items.add(new Cmd(R.drawable.ic_copy, "Copy link", null, null, new Runnable() { public void run() { a.copy(link); } }));
            items.add(new Cmd(R.drawable.ic_share, "Share link", null, null, new Runnable() { public void run() { a.share(link, null); } }));
            items.add(new Cmd(R.drawable.ic_download, "Download link", null, null, new Runnable() { public void run() { a.download(link, null, null, null); } }));
            if (link.startsWith("http")) items.add(new Cmd(R.drawable.ic_translate, "Open translated", "In " + Locale.getDefault().getDisplayLanguage(), null, new Runnable() {
                public void run() { a.openTab("https://translate.google.com/translate?sl=auto&tl=" + Locale.getDefault().getLanguage() + "&u=" + Uri.encode(link), false); }
            }));
            if (a.store.spaces.size() > 1) items.add(new Cmd(R.drawable.ic_sidebar, "Open in another Space", null, null, new Runnable() {
                public void run() {
                    final List<String> names = new ArrayList<>();
                    final List<Integer> idx = new ArrayList<>();
                    for (int i = 0; i < a.store.spaces.size(); i++) if (i != a.store.currentSpace) { names.add(a.store.spaces.get(i).name); idx.add(i); }
                    choose("Open in", names.toArray(new String[0]), new ChoiceHandler() {
                        public void pick(int w) { Store.Space sp = a.store.spaces.get(idx.get(w)); a.store.newTab(sp, link); flash("Opened in " + sp.name); a.refreshChrome(); }
                    });
                }
            }));
        }
        // the link's own words (fetched from the page)
        if (link != null && img == null) {
            final WebView lw = a.currentWebView();
            if (lw != null) {
                Handler th = new Handler(Looper.getMainLooper(), new Handler.Callback() {
                    public boolean handleMessage(Message m) {
                        final String title = m.getData().getString("title");
                        if (title != null && !title.trim().isEmpty() && holder[0] != null && holder[0].getParent() != null) {
                            View row = actionRow(R.drawable.ic_copy, "Copy link text", "“" + (title.length() > 50 ? title.substring(0, 50) + "…" : title.trim()) + "”", new Runnable() {
                                public void run() { a.removeOverlay(holder[0]); a.copy(title.trim()); flash("Copied"); }
                            });
                            c.addView(row, Math.min(c.getChildCount(), 3));
                        }
                        return true;
                    }
                });
                lw.requestFocusNodeHref(th.obtainMessage());
            }
        }
        if (img != null && !img.startsWith("data:")) {
            items.add(new Cmd(R.drawable.ic_eye, "Open image in new tab", null, null, new Runnable() { public void run() { a.openTab(img, false); } }));
            items.add(new Cmd(R.drawable.ic_download, "Download image", null, null, new Runnable() { public void run() { a.download(img, null, null, null); } }));
            items.add(new Cmd(R.drawable.ic_copy, "Copy image link", null, null, new Runnable() { public void run() { a.copy(img); } }));
            if (img.startsWith("http")) items.add(new Cmd(R.drawable.ic_share, "Share image", null, null, new Runnable() { public void run() { a.shareImage(img); } }));
            items.add(new Cmd(R.drawable.ic_lens, "Search image with Google Lens", null, null, new Runnable() { public void run() { a.openTab("https://lens.google.com/uploadbyurl?url=" + Uri.encode(img), false); } }));
        }
        final String ctxName = link != null ? "link" : "image";
        Store.Tab pt = a.currentTab();
        for (final ExtRuntime.MenuItem m : a.extRt.menuItems(ctxName, pt == null ? null : pt.url, link != null ? link : img)) {
            Ext.Extension me = a.ext.find(m.ext);
            items.add(new Cmd(R.drawable.ic_puzzle, m.title, me == null ? null : me.name, null, new Runnable() {
                public void run() { a.extRt.menuClicked(m, ctxName, link, img); }
            }));
        }
        for (final Cmd cmd : items)
            c.addView(actionRow(cmd.icon, cmd.title, cmd.sub, new Runnable() { public void run() { a.removeOverlay(holder[0]); cmd.run.run(); } }));
        holder[0] = sheet(c);
    }

    void peek(String url) {
        final Store.Tab t = new Store.Tab();
        t.url = url;
        final WebView w = a.createWebView(t);
        w.loadUrl(url);
        final FrameLayout wrap = new FrameLayout(a);
        wrap.setTag(w);
        View scrim = new View(a);
        scrim.setBackgroundColor(0x77000000);
        wrap.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        click(scrim, new Runnable() { public void run() { a.removeOverlay(wrap); } });
        LinearLayout card = Ui.col(a);
        card.setBackground(Ui.glass(30, Ui.dark ? 0.92f : 0.9f));
        card.setElevation(Ui.dp(18));
        card.setClipToOutline(true);
        card.setClickable(true);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(16), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        TextView label = Ui.text(a, "PEEK", 12, a.accent(), true);
        label.setLetterSpacing(0.1f);
        head.addView(label);
        TextView host = Ui.single(Ui.text(a, Ui.host(url), 13, Ui.TEXT2, false));
        host.setPadding(Ui.dp(10), 0, Ui.dp(8), 0);
        head.addView(host, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView open = Ui.pillButton(a, "Open as tab", a.accent(), Ui.ON_ACCENT);
        click(open, new Runnable() {
            public void run() {
                Store.Space s = a.store.space();
                s.tabs.add(t);
                wrap.setTag(null);
                MainActivity.detach(w);
                a.removeOverlay(wrap);
                a.selectTab(t);
            }
        });
        head.addView(open, Ui.lp(-2, Ui.dp(38)));
        ImageButton pmore = Ui.iconButton(a, R.drawable.ic_more, Ui.TEXT2, 0, 44, "Link options");
        final String purl = url;
        click(pmore, new Runnable() { public void run() { a.removeOverlay(wrap); showLinkMenu(purl, null); } });
        head.addView(pmore);
        ImageButton close = Ui.iconButton(a, R.drawable.ic_close, Ui.TEXT2, 0, 44, "Close Peek");
        click(close, new Runnable() { public void run() { a.removeOverlay(wrap); } });
        head.addView(close);
        card.addView(head);
        card.addView(w, new LinearLayout.LayoutParams(-1, 0, 1f));
        FrameLayout.LayoutParams lp;
        if (a.wide) {
            lp = Ui.flp((int) (a.root.getWidth() * 0.46f), -1, Gravity.END);
            lp.setMargins(0, Ui.dp(12), Ui.dp(12), Ui.dp(12));
        } else {
            lp = Ui.flp(-1, -1, Gravity.BOTTOM);
            lp.setMargins(Ui.dp(10), Ui.dp(90), Ui.dp(10), Ui.dp(16));
        }
        wrap.addView(card, lp);
        card.setTranslationY(Ui.dp(40));
        card.setAlpha(0f);
        card.animate().translationY(0).alpha(1f).setDuration(Ui.d(180)).start();
        a.pushOverlay(wrap);
    }

    // ------------------------------------------------------------------ reader + listen

    void openReader() {
        final WebView w = a.currentWebView();
        final Store.Tab t = a.currentTab();
        if (w == null || t == null) return;
        if (readability == null) {
            try { readability = new String(Ext.readAll(a.getAssets().open("Readability.js")), "UTF-8"); } catch (Exception e) { return; }
        }
        String js = "(function(){try{" + readability + "\n;var a=new Readability(document.cloneNode(true)).parse();"
                + "return a?JSON.stringify({t:a.title,c:a.content,x:a.textContent,b:a.byline,s:a.siteName,l:a.length}):'';}catch(e){return '';}})()";
        w.evaluateJavascript(js, new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                try {
                    String raw = new JSONArray("[" + v + "]").getString(0);
                    if (raw.isEmpty()) { a.toast("Reader isn't available for this page"); return; }
                    readerDoc = new JSONObject(raw);
                    readerUrl = t.url;
                    showReader();
                } catch (Exception e) {
                    a.toast("Reader isn't available for this page");
                }
            }
        });
    }

    // seven reader themes, like Lens
    private static final String[] READER_THEME_NAMES = {"White", "Paper", "Sepia", "Sage", "Sky", "Slate", "Night"};
    private static final int[][] READER_THEMES = {
            {0xFFFFFFFF, 0xFF1C1C1C, 0xFF1A63D6}, {0xFFF6F1E7, 0xFF22201C, 0xFF8A5A00}, {0xFFF1E3C6, 0xFF3B2F1E, 0xFF8B4513},
            {0xFFE4EDE2, 0xFF1F2B1F, 0xFF2E7D32}, {0xFFE6EFF8, 0xFF17222E, 0xFF1A63D6}, {0xFF2B2D31, 0xFFE6E6E8, 0xFF8AB4F8},
            {0xFF000000, 0xFFE4E4E6, 0xFF7CF2B0}};
    private boolean readerBook;

    private String readerHtml() {
        int[] th = READER_THEMES[readerTheme];
        String meta = readerDoc.optString("s", Ui.host(readerUrl));
        String by = readerDoc.optString("b", "");
        if (!by.isEmpty() && !"null".equals(by)) meta += " · " + by;
        int mins = Math.max(1, readerDoc.optInt("l", 1200) / 1200);
        meta += " · " + mins + " min read";
        return "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><style>"
                + "body{margin:0;padding:20px 22px 140px;background:" + hex(th[0]) + ";color:" + hex(th[1]) + ";font:" + readerSize + "px/1.65 Georgia,'Noto Serif',serif;max-width:720px;margin:0 auto}"
                + "h1{font-size:1.5em;line-height:1.25;margin:0 0 .4em}.m{font:14px sans-serif;opacity:.7;margin-bottom:1.6em}"
                + "img,video,figure,iframe{max-width:100%;height:auto}a{color:" + hex(th[2]) + "}pre{white-space:pre-wrap}table{display:block;overflow-x:auto}"
                + (readerBook ? "html{height:100%;overflow-y:hidden}body{max-width:none;margin:0 28px;padding:28px 0;height:calc(100vh - 56px);box-sizing:content-box;"
                        + "column-fill:auto;column-gap:56px;column-width:" + (a.wide ? "calc(50vw - 56px)" : "calc(100vw - 56px)") + "}"
                        + "img,video,figure{max-height:calc(100vh - 120px);object-fit:contain}h1,h2,h3{break-after:avoid}p{text-align:justify;hyphens:auto}" : "")
                + "</style></head><body><h1>" + escape(readerDoc.optString("t", "")) + "</h1><div class=m>" + escape(meta) + "</div>"
                + readerDoc.optString("c", "") + "</body></html>";
    }

    private static String hex(int c) { return String.format("#%06X", c & 0xFFFFFF); }

    private void turnPage(int dir) {
        if (readerWeb == null) return;
        int w = readerWeb.getWidth();
        if (!readerWeb.canScrollHorizontally(dir)) { a.toast(dir > 0 ? "End of article" : "Start of article"); return; }
        int from = readerWeb.getScrollX();
        int to = Math.max(0, (Math.round(from / (float) w) + dir) * w);
        android.animation.ObjectAnimator.ofInt(readerWeb, "scrollX", from, to).setDuration(Ui.d(260)).start();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void showReader() {
        if (readerTheme < 0) readerTheme = Ui.dark ? 6 : 0;
        // holding the Fold half open like a book turns Reader into a book (two pages, swipe to turn)
        if (a.halfOpen() && !a.horizontalFold()) readerBook = true;
        final LinearLayout p = Ui.col(a);
        p.setBackgroundColor(READER_THEMES[readerTheme][0]);
        p.setClickable(true);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(8), Ui.dp(6));
        head.setBackgroundColor(Ui.SURFACE);
        ImageButton close = Ui.iconButton(a, R.drawable.ic_close, Ui.TEXT, 0, 48, "Exit reader");
        click(close, new Runnable() { public void run() { a.removeOverlay(p); } });
        head.addView(close);
        TextView ht = Ui.single(Ui.text(a, Ui.host(readerUrl), 14, Ui.TEXT2, false));
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView smaller = Ui.pillButton(a, "A−", Ui.BG, Ui.TEXT);
        TextView bigger = Ui.pillButton(a, "A+", Ui.BG, Ui.TEXT);
        TextView theme = Ui.pillButton(a, "Theme", Ui.BG, Ui.TEXT);
        final TextView book = Ui.pillButton(a, "Book", readerBook ? a.accent() : Ui.BG, readerBook ? Ui.ON_ACCENT : Ui.TEXT);
        head.addView(book, Ui.margins(Ui.lp(-2, Ui.dp(40)), 0, 0, 6, 0));
        head.addView(smaller, Ui.margins(Ui.lp(-2, Ui.dp(40)), 0, 0, 6, 0));
        head.addView(bigger, Ui.margins(Ui.lp(-2, Ui.dp(40)), 0, 0, 6, 0));
        head.addView(theme, Ui.lp(-2, Ui.dp(40)));
        p.addView(head);
        readerWeb = new WebView(a);
        readerWeb.getSettings().setJavaScriptEnabled(false);
        readerWeb.setBackgroundColor(READER_THEMES[readerTheme][0]);
        readerWeb.setWebViewClient(new WebViewClient() {
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                a.removeOverlay(p);
                a.openTab(r.getUrl().toString(), false);
                return true;
            }
        });
        readerWeb.loadDataWithBaseURL(readerUrl, readerHtml(), "text/html", "utf-8", null);
        FrameLayout body = new FrameLayout(a);
        body.addView(readerWeb, new FrameLayout.LayoutParams(-1, -1));
        p.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        final Runnable rerender = new Runnable() {
            public void run() {
                p.setBackgroundColor(READER_THEMES[readerTheme][0]);
                readerWeb.setBackgroundColor(READER_THEMES[readerTheme][0]);
                readerWeb.loadDataWithBaseURL(readerUrl, readerHtml(), "text/html", "utf-8", null);
            }
        };
        click(smaller, new Runnable() { public void run() { readerSize = Math.max(14, readerSize - 2); rerender.run(); } });
        click(bigger, new Runnable() { public void run() { readerSize = Math.min(32, readerSize + 2); rerender.run(); } });
        click(theme, new Runnable() {
            public void run() {
                choose("Reader theme", READER_THEME_NAMES, new ChoiceHandler() { public void pick(int w) { readerTheme = w; rerender.run(); } });
            }
        });
        click(book, new Runnable() {
            public void run() {
                readerBook = !readerBook;
                book.setBackground(Ui.ripple(Ui.round(readerBook ? a.accent() : Ui.BG, 22)));
                book.setTextColor(readerBook ? Ui.ON_ACCENT : Ui.TEXT);
                rerender.run();
                if (readerBook) a.toast("Swipe or tap the edges to turn pages");
            }
        });
        // book view: swipe or tap the sides to turn the page
        final GestureDetector turner = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (!readerBook || Math.abs(vx) < Math.abs(vy)) return false;
                turnPage(vx < 0 ? 1 : -1);
                return true;
            }
            public boolean onSingleTapUp(MotionEvent e) {
                if (!readerBook) return false;
                float x = e.getX(), w = readerWeb.getWidth();
                if (x > w * 0.75f) { turnPage(1); return true; }
                if (x < w * 0.25f) { turnPage(-1); return true; }
                return false;
            }
        });
        readerWeb.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                boolean used = turner.onTouchEvent(e);
                // in book view, don't let a sideways drag scroll between pages by itself
                return readerBook && (used || e.getActionMasked() == MotionEvent.ACTION_MOVE);
            }
        });

        // Listen bar
        LinearLayout listen = Ui.row(a);
        listen.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        listen.setBackground(Ui.round(Ui.SURFACE, 26));
        listen.setElevation(Ui.dp(8));
        readerPlay = Ui.iconButton(a, R.drawable.ic_play, Ui.ON_ACCENT, a.accent(), 48, "Listen");
        click(readerPlay, new Runnable() { public void run() { toggleListen(); } });
        listen.addView(readerPlay);
        LinearLayout lt = Ui.col(a);
        lt.setPadding(Ui.dp(12), 0, 0, 0);
        lt.addView(Ui.text(a, "Listen", 14, Ui.TEXT, true));
        readerRate = Ui.text(a, "Speed 1.0×", 12, Ui.MUTED, false);
        readerRate.setPadding(0, Ui.dp(3), 0, 0);
        lt.addView(readerRate);
        click(lt, new Runnable() {
            public void run() {
                float[] rates = {0.8f, 1f, 1.25f, 1.5f, 2f};
                int i = 0;
                for (int k = 0; k < rates.length; k++) if (Math.abs(rates[k] - ttsRate) < 0.01f) i = k;
                ttsRate = rates[(i + 1) % rates.length];
                readerRate.setText(String.format(Locale.UK, "Speed %.2g×", ttsRate));
                if (tts != null) tts.setSpeechRate(ttsRate);
                if (ttsPlaying) { tts.stop(); speakFrom(ttsIndex); }
            }
        });
        listen.addView(lt, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton save = Ui.iconButton(a, R.drawable.ic_download, Ui.TEXT2, 0, 48, "Save for offline");
        click(save, new Runnable() { public void run() { saveReaderOffline(); } });
        listen.addView(save);
        FrameLayout.LayoutParams lp = Ui.flp(a.wide ? Ui.dp(520) : -1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(Ui.dp(12), 0, Ui.dp(12), Ui.dp(16));
        body.addView(listen, lp);

        ttsChunks.clear();
        ttsIndex = 0;
        String text = readerDoc.optString("t", "") + ". " + readerDoc.optString("x", "");
        StringBuilder cur = new StringBuilder();
        for (String sentence : text.replaceAll("\\s+", " ").split("(?<=[.!?])\\s")) {
            if (cur.length() + sentence.length() > 1500) { ttsChunks.add(cur.toString()); cur.setLength(0); }
            cur.append(sentence).append(' ');
        }
        if (cur.length() > 0) ttsChunks.add(cur.toString());
        readerOverlay = p;
        a.pushOverlay(p);
    }

    private void saveReaderOffline() {
        try {
            File dir = new File(a.getFilesDir(), "offline");
            dir.mkdirs();
            File f = new File(dir, System.currentTimeMillis() + ".html");
            FileOutputStream o = new FileOutputStream(f);
            o.write(readerHtml().getBytes("UTF-8"));
            o.close();
            a.store.offline.add(0, new Store.Item(readerDoc.optString("t", Ui.host(readerUrl)), "file://" + f.getPath(), readerUrl, System.currentTimeMillis()));
            a.toast("Saved for offline");
        } catch (Exception e) {
            a.toast("Couldn't save this page");
        }
    }

    private void toggleListen() {
        if (ttsPlaying) {
            ttsPlaying = false;
            if (tts != null) tts.stop();
            readerPlay.setImageResource(R.drawable.ic_play);
            return;
        }
        ttsPlaying = true;
        readerPlay.setImageResource(R.drawable.ic_pause);
        if (tts == null) {
            tts = new TextToSpeech(a, new TextToSpeech.OnInitListener() {
                public void onInit(int status) {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    if (!ttsReady) { a.toast("Text-to-speech isn't available on this phone"); ttsPlaying = false; return; }
                    tts.setSpeechRate(ttsRate);
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        public void onStart(String id) { try { ttsIndex = Integer.parseInt(id); } catch (Exception ignored) {} }
                        public void onDone(String id) {
                            try {
                                if (Integer.parseInt(id) >= ttsChunks.size() - 1) {
                                    a.ui.post(new Runnable() { public void run() { ttsPlaying = false; ttsIndex = 0; if (readerPlay != null) readerPlay.setImageResource(R.drawable.ic_play); } });
                                }
                            } catch (Exception ignored) {}
                        }
                        public void onError(String id) {}
                    });
                    speakFrom(ttsIndex);
                }
            });
        } else if (ttsReady) speakFrom(ttsIndex);
    }

    private void speakFrom(int idx) {
        if (tts == null) return;
        for (int i = idx; i < ttsChunks.size(); i++) {
            Bundle b = new Bundle();
            tts.speak(ttsChunks.get(i), i == idx ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, b, String.valueOf(i));
        }
    }

    private void stopListening() {
        ttsPlaying = false;
        if (tts != null) tts.stop();
    }

    // ------------------------------------------------------------------ tabletop

    private FrameLayout ttBody;
    private View ttPad, ttMedia;
    private int ttMode = -1;        // what the bottom half shows: 0 touchpad, 1 media
    private boolean ttUserMode;     // the user picked it, so stop switching automatically
    private LinearLayout ttSegHolder;
    private int autoScroll;         // 0 off, 1-3 speeds
    private TextView ttAuto;
    private final Runnable autoScrollTick = new Runnable() {
        public void run() {
            WebView w = a.currentWebView();
            if (autoScroll == 0 || w == null || !a.isTabletop()) { autoScroll = 0; updateAuto(); return; }
            if (!w.canScrollVertically(1)) { autoScroll = 0; updateAuto(); return; }
            w.scrollBy(0, autoScroll == 1 ? 1 : autoScroll == 2 ? 2 : 4);
            a.ui.postDelayed(this, 16);
        }
    };

    private void updateAuto() {
        if (ttAuto == null) return;
        ttAuto.setText(autoScroll == 0 ? "Auto-scroll" : "Auto-scroll " + (autoScroll == 1 ? "slow" : autoScroll == 2 ? "medium" : "fast"));
        ttAuto.setTextColor(autoScroll == 0 ? Ui.TEXT : Ui.ON_ACCENT);
        ttAuto.setBackground(Ui.ripple(Ui.round(autoScroll == 0 ? (Ui.CHIP) : a.accent(), 20)));
    }

    /** Flex mode: the bottom half of a half-folded phone becomes a touchpad, media controller and toolbar. */
    View tabletopControls() {
        LinearLayout c = Ui.col(a);
        c.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(14));
        c.setBackgroundColor(Ui.BG);

        LinearLayout head = Ui.row(a);
        LinearLayout ht = Ui.col(a);
        ttTitle = Ui.single(Ui.text(a, "", 16, Ui.TEXT, true));
        ttInfo = Ui.single(Ui.text(a, "", 12.5f, a.accent(), true));
        ttInfo.setPadding(0, Ui.dp(3), 0, 0);
        ht.addView(ttTitle);
        ht.addView(ttInfo);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        ttSegHolder = Ui.row(a);
        head.addView(ttSegHolder, Ui.lp(Ui.dp(190), -2));
        ImageButton exit = Ui.iconButton(a, R.drawable.ic_close, Ui.TEXT2, 0, 44, "Exit Flex mode");
        click(exit, new Runnable() { public void run() { a.tabletopManual = false; autoScroll = 0; a.layoutChrome(); } });
        head.addView(exit);
        c.addView(head);

        ttBody = new FrameLayout(a);
        c.addView(ttBody, Ui.margins(new LinearLayout.LayoutParams(-1, 0, 1f), 0, 10, 0, 10));
        ttPad = new FlexPad(a);
        ttMedia = mediaPanel();
        ttMode = -1;
        ttUserMode = false;
        showTtMode(0, false);

        // quick tools
        LinearLayout tools = Ui.row(a);
        int[] ic = {R.drawable.ic_back, R.drawable.ic_forward, R.drawable.ic_refresh, R.drawable.ic_reader, R.drawable.ic_search};
        String[] nm = {"Back", "Forward", "Reload", "Reader mode", "Search"};
        for (int i = 0; i < ic.length; i++) {
            final int k = i;
            ImageButton b = Ui.iconButton(a, ic[i], Ui.TEXT, 0, 44, nm[i]);
            click(b, new Runnable() {
                public void run() {
                    WebView w = a.currentWebView();
                    if (k == 0 && w != null && w.canGoBack()) w.goBack();
                    if (k == 1 && w != null && w.canGoForward()) w.goForward();
                    if (k == 2 && w != null) w.reload();
                    if (k == 3) openReader();
                    if (k == 4) commandBar(editableUrl());
                }
            });
            tools.addView(b);
        }
        TextView aMinus = Ui.pillButton(a, "A−", Ui.CHIP, Ui.TEXT);
        TextView aPlus = Ui.pillButton(a, "A+", Ui.CHIP, Ui.TEXT);
        click(aMinus, new Runnable() { public void run() { WebView w = a.currentWebView(); if (w != null) w.getSettings().setTextZoom(Math.max(60, w.getSettings().getTextZoom() - 10)); } });
        click(aPlus, new Runnable() { public void run() { WebView w = a.currentWebView(); if (w != null) w.getSettings().setTextZoom(Math.min(220, w.getSettings().getTextZoom() + 10)); } });
        tools.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        tools.addView(aMinus, Ui.margins(Ui.lp(Ui.dp(48), Ui.dp(40)), 0, 0, 6, 0));
        tools.addView(aPlus, Ui.lp(Ui.dp(48), Ui.dp(40)));
        c.addView(tools);

        LinearLayout row2 = Ui.row(a);
        row2.setPadding(0, Ui.dp(8), 0, 0);
        ttAuto = Ui.pillButton(a, "Auto-scroll", 0, Ui.TEXT);
        click(ttAuto, new Runnable() {
            public void run() {
                autoScroll = (autoScroll + 1) % 4;
                updateAuto();
                a.ui.removeCallbacks(autoScrollTick);
                if (autoScroll > 0) a.ui.post(autoScrollTick);
            }
        });
        updateAuto();
        row2.addView(ttAuto, new LinearLayout.LayoutParams(0, Ui.dp(42), 1f));
        TextView tabs = Ui.pillButton(a, "Tabs", Ui.CHIP, Ui.TEXT);
        click(tabs, new Runnable() { public void run() { a.feat.tabOverview(); } });
        row2.addView(tabs, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(42), 1f), 8, 0, 0, 0));
        c.addView(row2);

        a.ui.removeCallbacks(ttPoll);
        a.ui.post(ttPoll);
        return c;
    }

    private void showTtMode(int mode, boolean user) {
        if (user) ttUserMode = true;
        if (mode == ttMode || ttBody == null) return;
        ttMode = mode;
        android.transition.TransitionManager.beginDelayedTransition(ttBody, new android.transition.Fade().setDuration(Ui.d(160)));
        ttBody.removeAllViews();
        ttBody.addView(mode == 0 ? ttPad : ttMedia, new FrameLayout.LayoutParams(-1, -1));
        ttSegHolder.removeAllViews();
        ttSegHolder.addView(segmented(new String[]{"Touchpad", "Media"}, mode, new ChoiceHandler() {
            public void pick(int w) { showTtMode(w, true); }
        }), Ui.lp(-1, -2));
    }

    private View mediaPanel() {
        LinearLayout c = Ui.col(a);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(8));
        c.setBackground(Ui.round(Ui.CARD, 22));
        ttSeek = new SeekBar(a);
        ttSeek.setMax(1000);
        ttSeek.setProgressTintList(ColorStateList.valueOf(a.accent()));
        ttSeek.setThumbTintList(ColorStateList.valueOf(Ui.TEXT));
        ttSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {}
            public void onStartTrackingTouch(SeekBar s) { ttSeeking = true; }
            public void onStopTrackingTouch(SeekBar s) {
                ttSeeking = false;
                videoJs("if(v.duration)v.currentTime=v.duration*" + (s.getProgress() / 1000f) + ";");
            }
        });
        c.addView(ttSeek, Ui.lp(-1, Ui.dp(32)));
        ttTime = Ui.text(a, "No video playing", 12, Ui.MUTED, false);
        ttTime.setGravity(Gravity.CENTER);
        c.addView(ttTime, Ui.lp(-1, -2));
        LinearLayout ctl = Ui.row(a);
        ctl.setGravity(Gravity.CENTER);
        int chip = Ui.CHIP;
        TextView back10 = Ui.pillButton(a, "−10", chip, Ui.TEXT);
        TextView fwd10 = Ui.pillButton(a, "+10", chip, Ui.TEXT);
        ttPlay = Ui.iconButton(a, R.drawable.ic_pause, Ui.ON_ACCENT, a.accent(), 60, "Play or pause");
        click(back10, new Runnable() { public void run() { videoJs("v.currentTime=Math.max(0,v.currentTime-10);"); } });
        click(fwd10, new Runnable() { public void run() { videoJs("v.currentTime=v.currentTime+10;"); } });
        click(ttPlay, new Runnable() { public void run() { videoJs("if(v.paused)v.play();else v.pause();"); } });
        ctl.addView(back10, Ui.lp(Ui.dp(60), Ui.dp(46)));
        ctl.addView(ttPlay, Ui.margins(Ui.lp(Ui.dp(60), Ui.dp(60)), 18, 0, 18, 0));
        ctl.addView(fwd10, Ui.lp(Ui.dp(60), Ui.dp(46)));
        c.addView(ctl, Ui.margins(Ui.lp(-1, -2), 0, 8, 0, 8));
        LinearLayout chips = Ui.row(a);
        chips.setGravity(Gravity.CENTER);
        final String[] speeds = {"1", "1.25", "1.5", "2", "0.75"};
        final int[] si = {0};
        final TextView speed = Ui.pillButton(a, "Speed 1×", chip, Ui.TEXT);
        click(speed, new Runnable() {
            public void run() {
                si[0] = (si[0] + 1) % speeds.length;
                speed.setText("Speed " + speeds[si[0]] + "×");
                videoJs("v.playbackRate=" + speeds[si[0]] + ";");
            }
        });
        TextView pip = Ui.pillButton(a, "Picture-in-picture", chip, Ui.TEXT);
        click(pip, new Runnable() { public void run() { a.enterPip(); } });
        chips.addView(pip, Ui.margins(Ui.lp(-2, Ui.dp(40)), 0, 0, 8, 0));
        chips.addView(speed, Ui.lp(-2, Ui.dp(40)));
        c.addView(chips);
        return c;
    }

    private void videoJs(String body) {
        WebView w = a.currentWebView();
        if (w == null) return;
        w.evaluateJavascript("(function(){var v=document.querySelector('video');if(!v)return;" + body + "})();", null);
        a.ui.postDelayed(ttPoll, 150);
    }

    private void pollVideo() {
        a.ui.removeCallbacks(ttPoll);
        if (!a.isTabletop() || ttBody == null || !ttBody.isAttachedToWindow()) return;
        WebView w = a.currentWebView();
        if (w != null) {
            w.evaluateJavascript("(function(){var v=document.querySelector('video');return v?JSON.stringify([v.currentTime,v.duration||0,v.paused]):'';})()", new ValueCallback<String>() {
                public void onReceiveValue(String v) {
                    try {
                        String raw = new JSONArray("[" + v + "]").getString(0);
                        if (raw.isEmpty()) { ttTime.setText("No video on this page"); if (!ttUserMode) showTtMode(0, false); return; }
                        JSONArray x = new JSONArray(raw);
                        double t = x.getDouble(0), d = x.getDouble(1);
                        boolean paused = x.getBoolean(2);
                        if (!ttUserMode && !paused && d > 0) showTtMode(1, false); // a video started: show its controls
                        if (!ttSeeking && d > 0) ttSeek.setProgress((int) (t / d * 1000));
                        ttTime.setText(fmt(t) + " / " + fmt(d));
                        ttPlay.setImageResource(paused ? R.drawable.ic_play : R.drawable.ic_pause);
                    } catch (Exception ignored) {}
                }
            });
        }
        a.ui.postDelayed(ttPoll, 1000);
    }

    private static String fmt(double s) {
        int t = (int) s;
        return t >= 3600 ? String.format(Locale.UK, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) : String.format(Locale.UK, "%d:%02d", t / 60, t % 60);
    }

    // ------------------------------------------------------------------ extension toolbar, pop-ups, options and side panels

    void extensionsSheet() {
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        TextView t = Ui.text(a, "Extensions", 19, Ui.TEXT, true);
        t.setPadding(Ui.dp(4), 0, 0, Ui.dp(10));
        c.addView(t);
        for (final Ext.Extension e : a.ext.list) {
            if (!e.enabled) continue;
            LinearLayout r = Ui.row(a);
            r.setMinimumHeight(Ui.dp(56));
            r.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
            r.setBackground(Ui.ripple(Ui.round(0x00000000, 14)));
            Bitmap bm = e.icon();
            if (bm != null) { ImageView iv = new ImageView(a); iv.setImageBitmap(bm); r.addView(iv, Ui.lp(Ui.dp(30), Ui.dp(30))); }
            else r.addView(Ui.letterTile(a, e.name, 30, 9));
            TextView n = Ui.single(Ui.text(a, e.name, 15, Ui.TEXT, false));
            n.setPadding(Ui.dp(14), 0, Ui.dp(8), 0);
            r.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
            String badge = a.extRt.badge(e);
            if (!badge.isEmpty()) {
                TextView b = Ui.text(a, badge, 11.5f, Ui.ON_ACCENT, true);
                b.setPadding(Ui.dp(7), Ui.dp(2), Ui.dp(7), Ui.dp(2));
                b.setBackground(Ui.round(a.accent(), 10));
                r.addView(b);
            }
            if (e.options != null) {
                ImageButton o = Ui.iconButton(a, R.drawable.ic_settings, Ui.MUTED, 0, 40, e.name + " options");
                click(o, new Runnable() { public void run() { a.removeOverlay(holder[0]); openExtPage(e, e.options, "page"); } });
                r.addView(o);
            }
            click(r, new Runnable() { public void run() { a.removeOverlay(holder[0]); a.extRt.actionClicked(e); } });
            c.addView(r);
        }
        TextView manage = Ui.text(a, "Manage extensions", 14, a.accent(), true);
        manage.setPadding(Ui.dp(8), Ui.dp(14), 0, Ui.dp(4));
        click(manage, new Runnable() { public void run() { a.removeOverlay(holder[0]); extensionsPage(); } });
        c.addView(manage);
        holder[0] = sheet(c);
    }

    /** Shows an extension page: pop-up (sheet), side panel (beside the page when unfolded) or options (full page). */
    void openExtPage(Ext.Extension e, String path, String kind) {
        if (path == null) return;
        String rel = path.startsWith(e.origin()) ? path.substring(e.origin().length()) : path;
        final WebView w = a.extRt.openPage(e, rel, kind);
        if (kind.equals("page")) {
            final LinearLayout p = Ui.col(a);
            p.setBackgroundColor(Ui.BG);
            p.setClickable(true);
            LinearLayout head = Ui.row(a);
            head.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(12), Ui.dp(6));
            ImageButton back = Ui.iconButton(a, R.drawable.ic_back, Ui.TEXT, 0, 48, "Back");
            click(back, new Runnable() { public void run() { a.removeOverlay(p); } });
            head.addView(back);
            TextView t = Ui.single(Ui.text(a, e.name, 18, Ui.TEXT, true));
            head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            p.addView(head);
            p.addView(w, new LinearLayout.LayoutParams(-1, 0, 1f));
            p.setTag(new Object[]{"ext", w});
            a.pushOverlay(p);
            return;
        }
        final FrameLayout wrap = new FrameLayout(a);
        wrap.setTag(new Object[]{"ext", w});
        View scrim = new View(a);
        scrim.setBackgroundColor(0x77000000);
        wrap.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        click(scrim, new Runnable() { public void run() { a.removeOverlay(wrap); } });
        LinearLayout card = Ui.col(a);
        card.setBackground(Ui.glass(30, Ui.dark ? 0.92f : 0.9f));
        card.setElevation(Ui.dp(18));
        card.setClipToOutline(true);
        card.setClickable(true);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(4), Ui.dp(4));
        TextView t = Ui.single(Ui.text(a, e.name, 14, Ui.TEXT2, true));
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton close = Ui.iconButton(a, R.drawable.ic_close, Ui.MUTED, 0, 44, "Close");
        click(close, new Runnable() { public void run() { a.removeOverlay(wrap); } });
        head.addView(close);
        card.addView(head);
        card.addView(w, new LinearLayout.LayoutParams(-1, 0, 1f));
        int h = a.root.getHeight();
        FrameLayout.LayoutParams lp;
        if (kind.equals("side") && a.wide) {
            lp = Ui.flp(Math.max(Ui.dp(360), (int) (a.root.getWidth() * 0.38f)), -1, Gravity.END);
            lp.setMargins(0, Ui.dp(12), Ui.dp(12), Ui.dp(12));
        } else if (a.wide) {
            lp = Ui.flp(Ui.dp(420), Math.min(Ui.dp(640), (int) (h * 0.8f)), Gravity.TOP | Gravity.END);
            lp.setMargins(0, Ui.dp(64), Ui.dp(16), 0);
        } else {
            lp = Ui.flp(-1, kind.equals("side") ? (int) (h * 0.85f) : Math.min(Ui.dp(620), (int) (h * 0.75f)), Gravity.BOTTOM);
            lp.setMargins(Ui.dp(8), 0, Ui.dp(8), Ui.dp(8));
        }
        wrap.addView(card, lp);
        a.pushOverlay(wrap);
    }

    void closeExtPage(WebView w) {
        for (View v : new ArrayList<>(a.overlays)) {
            if (v.getTag() instanceof Object[] && ((Object[]) v.getTag()).length == 2 && ((Object[]) v.getTag())[1] == w) { a.removeOverlay(v); return; }
        }
        a.extRt.closePage(w);
    }


    // ------------------------------------------------------------------ search suggestions

    private String sugQuery = "";
    private List<String> sugList = new ArrayList<>();
    private int sugSeq;

    private void fetchSuggestions(final String q, final EditText in, final Runnable rebuild) {
        final int seq = ++sugSeq;
        if (!a.store.suggestions || q.length() < 2 || q.startsWith("@") || q.startsWith("!") || a.store.space().isPrivate
                || !a.toUrl(q).startsWith(a.store.engineUrl())) return;
        a.ui.postDelayed(new Runnable() {
            public void run() {
                if (seq != sugSeq) return;
                new Thread(new Runnable() {
                    public void run() {
                        final List<String> out = new ArrayList<>();
                        try {
                            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(a.store.suggestUrl() + Uri.encode(q)).openConnection();
                            c.setConnectTimeout(4000);
                            c.setReadTimeout(4000);
                            byte[] body = Ext.readAll(c.getInputStream());
                            String ct = c.getContentType() == null ? "" : c.getContentType().toLowerCase(Locale.ROOT);
                            String text = new String(body, ct.contains("iso-8859-1") ? "ISO-8859-1" : "UTF-8");
                            JSONArray arr = new JSONArray(text).getJSONArray(1);
                            for (int i = 0; i < arr.length() && out.size() < 6; i++) out.add(arr.getString(i));
                        } catch (Exception ignored) {}
                        a.ui.post(new Runnable() {
                            public void run() {
                                if (seq != sugSeq || !in.isAttachedToWindow() || !in.getText().toString().trim().equals(q)) return;
                                sugQuery = q;
                                sugList = out;
                                rebuild.run();
                            }
                        });
                    }
                }).start();
            }
        }, 140);
    }

    // ------------------------------------------------------------------ page info & site settings

    void pageInfo(final String host) {
        if (host == null || host.isEmpty()) { a.toast("Open a page first"); return; }
        final JSONObject site = a.store.site(host);
        final Store.Tab tab = a.currentTab();
        final WebView w = a.currentWebView();
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        c.addView(Ui.single(Ui.text(a, host, 20, Ui.TEXT, true)));
        boolean onThisSite = tab != null && host.equals(Ui.host(tab.url));
        if (onThisSite && w != null) {
            boolean https = tab.url.startsWith("https:");
            android.net.http.SslCertificate cert = w.getCertificate();
            LinearLayout sec = Ui.row(a);
            sec.setPadding(0, Ui.dp(12), 0, Ui.dp(4));
            sec.setGravity(Gravity.TOP);
            sec.addView(Ui.icon(a, https ? R.drawable.ic_lock : R.drawable.ic_info, https ? a.accent() : Ui.WARN, 18));
            LinearLayout st = Ui.col(a);
            st.setPadding(Ui.dp(10), 0, 0, 0);
            st.addView(Ui.text(a, https ? "Connection is secure" : "Not secure", 15, https ? Ui.TEXT : Ui.WARN, true));
            String detail = https ? "Information you send to this site is encrypted." : "Don't enter passwords or card details on this site.";
            if (https && cert != null) {
                String by = cert.getIssuedBy() == null ? "" : (cert.getIssuedBy().getOName().isEmpty() ? cert.getIssuedBy().getCName() : cert.getIssuedBy().getOName());
                detail += "\nCertificate issued by " + by;
                if (cert.getValidNotAfterDate() != null) detail += ", valid until " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(cert.getValidNotAfterDate());
            }
            TextView d = Ui.text(a, detail, 13, Ui.MUTED, false);
            d.setLineSpacing(0, 1.3f);
            d.setPadding(0, Ui.dp(4), 0, 0);
            st.addView(d);
            sec.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));
            c.addView(sec);
        }
        final Runnable reload = new Runnable() { public void run() { if (w != null && host.equals(Ui.host(w.getUrl()))) w.reload(); } };
        c.addView(section("Permissions"));
        String[][] perms = {{"camera", "Camera"}, {"mic", "Microphone"}, {"location", "Location"}};
        for (final String[] pm : perms) {
            final String[] states = {"", "allow", "block"};
            final String[] labels = {"Ask", "Allowed", "Blocked"};
            int cur = site.optString(pm[0], "").equals("allow") ? 1 : site.optString(pm[0], "").equals("block") ? 2 : 0;
            c.addView(valueRow(pm[1], labels[cur], new Runnable() {
                public void run() {
                    choose(pm[1], labels, new ChoiceHandler() {
                        public void pick(int k) {
                            try { if (k == 0) site.remove(pm[0]); else site.put(pm[0], states[k]); } catch (Exception ignored) {}
                            a.removeOverlay(holder[0]);
                            pageInfo(host);
                        }
                    });
                }
            }));
        }
        c.addView(section("Site settings"));
        c.addView(switchRow("Images", null, site.has("images") ? site.optBoolean("images") : !a.store.dataSaver, new Toggled() { public void set(boolean on) { try { site.put("images", on); } catch (Exception ignored) {} if (w != null) { w.getSettings().setBlockNetworkImage(!on); reload.run(); } } }));
        c.addView(switchRow("JavaScript", null, site.optBoolean("js", true), new Toggled() { public void set(boolean on) { try { site.put("js", on); } catch (Exception ignored) {} reload.run(); } }));
        c.addView(switchRow("Pop-ups and redirects", null, site.optBoolean("popups"), new Toggled() { public void set(boolean on) { try { site.put("popups", on); } catch (Exception ignored) {} } }));
        c.addView(switchRow("Always use desktop site", null, site.optBoolean("desktop"), new Toggled() { public void set(boolean on) { try { site.put("desktop", on); } catch (Exception ignored) {} reload.run(); } }));
        c.addView(switchRow("Always open in Reader", "Articles on this site open in Reader mode", site.optBoolean("reader"), new Toggled() { public void set(boolean on) { try { site.put("reader", on); } catch (Exception ignored) {} } }));
        if (Ui.dark) c.addView(switchRow("Show this site in light", "Turn on if the site looks broken or its text is hard to see in dark mode", site.optBoolean("light"), new Toggled() {
            public void set(boolean on) {
                try { site.put("light", on); } catch (Exception ignored) {}
                Store.Tab ct = a.currentTab();
                if (ct != null && host.equals(Ui.host(ct.url))) a.retheme(ct, null);
            }
        }));
        c.addView(switchRow("Full screen", "Hide the status bar on this site", site.optBoolean("fullscreen"), new Toggled() { public void set(boolean on) { try { site.put("fullscreen", on); } catch (Exception ignored) {} a.feat.applyFullscreen(); } }));
        c.addView(switchRow("Shield", null, !a.store.shieldAllow.contains(host), new Toggled() { public void set(boolean on) { setSiteShield(host, on); } }));
        c.addView(switchRow("Forget this site when I close it", "Clears its cookies and storage after its last tab closes", site.optBoolean("forget"), new Toggled() { public void set(boolean on) { try { site.put("forget", on); } catch (Exception ignored) {} } }));
        c.addView(valueRow("Forget this site now", "Cookies, storage, history and settings", new Runnable() {
            public void run() {
                dialog().setTitle("Forget " + host + "?").setMessage("You'll be signed out, and its history and settings here are removed.")
                        .setPositiveButton("Forget", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int x) { a.extras.forgetSite(host); a.removeOverlay(holder[0]); reload.run(); } })
                        .setNegativeButton("Cancel", null).show();
            }
        }));
        // zoom
        LinearLayout zr = Ui.row(a);
        zr.setMinimumHeight(Ui.dp(56));
        zr.addView(Ui.text(a, "Text size on this site", 15, Ui.TEXT, false), new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView zv = Ui.text(a, "", 14, Ui.TEXT2, true);
        final int[] zoom = {site.optInt("zoom") > 0 ? site.optInt("zoom") : a.store.textScale};
        zv.setText(zoom[0] + "%");
        zv.setPadding(Ui.dp(10), 0, Ui.dp(10), 0);
        TextView minus = Ui.pillButton(a, "−", Ui.BG, Ui.TEXT);
        TextView plus = Ui.pillButton(a, "+", Ui.BG, Ui.TEXT);
        final Runnable applyZoom = new Runnable() {
            public void run() {
                zv.setText(zoom[0] + "%");
                try { site.put("zoom", zoom[0]); } catch (Exception ignored) {}
                if (w != null && host.equals(Ui.host(w.getUrl()))) w.getSettings().setTextZoom(zoom[0]);
            }
        };
        click(minus, new Runnable() { public void run() { zoom[0] = Math.max(50, zoom[0] - 10); applyZoom.run(); } });
        click(plus, new Runnable() { public void run() { zoom[0] = Math.min(300, zoom[0] + 10); applyZoom.run(); } });
        zr.addView(minus, Ui.lp(Ui.dp(44), Ui.dp(40)));
        zr.addView(zv);
        zr.addView(plus, Ui.lp(Ui.dp(44), Ui.dp(40)));
        c.addView(zr);
        TextView clear = Ui.text(a, "Clear cookies and site data", 14, Ui.WARN, true);
        clear.setPadding(0, Ui.dp(14), 0, Ui.dp(6));
        click(clear, new Runnable() {
            public void run() {
                a.clearSiteData(host);
                a.toast("Cleared data for " + host);
                reload.run();
            }
        });
        c.addView(clear);
        TextView reset = Ui.text(a, "Reset site settings", 14, a.accent(), true);
        reset.setPadding(0, Ui.dp(8), 0, Ui.dp(4));
        click(reset, new Runnable() { public void run() { a.store.sites.remove(host); a.removeOverlay(holder[0]); reload.run(); } });
        c.addView(reset);
        holder[0] = sheet(c);
    }

    void siteList() {
        final List<String> hosts = new ArrayList<>();
        java.util.Iterator<String> it = a.store.sites.keys();
        while (it.hasNext()) { String h = it.next(); if (a.store.sites.optJSONObject(h) != null && a.store.sites.optJSONObject(h).length() > 0) hosts.add(h); }
        if (hosts.isEmpty()) { a.toast("No sites have custom settings yet. Use Page info on a site."); return; }
        java.util.Collections.sort(hosts);
        choose("Site settings", hosts.toArray(new String[0]), new ChoiceHandler() { public void pick(int w) { pageInfo(hosts.get(w)); } });
    }

    // ------------------------------------------------------------------ privacy report

    void privacyReport() {
        LinearLayout c = Ui.col(a);
        long total = a.store.statAds + a.store.statTrackers;
        c.addView(Ui.text(a, String.format(Locale.UK, "%,d", total), 40, a.accent(), true));
        TextView sub = Ui.text(a, "ads and trackers blocked since " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(a.store.reportSince)), 14, Ui.MUTED, false);
        sub.setPadding(0, Ui.dp(4), 0, 0);
        c.addView(sub);
        LinearLayout tiles = Ui.row(a);
        tiles.setPadding(0, Ui.dp(18), 0, 0);
        String[][] vals = {{String.format(Locale.UK, "%,d", a.store.statAds), "Ads"}, {String.format(Locale.UK, "%,d", a.store.statTrackers), "Trackers"},
                {String.format(Locale.UK, "%.1f MB", a.store.statBytes / 1048576f), "Data saved"}};
        for (String[] v : vals) {
            LinearLayout t = Ui.col(a);
            t.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
            t.setBackground(Ui.round(Ui.SURFACE, 14));
            t.addView(Ui.text(a, v[0], 18, Ui.TEXT, true));
            TextView l = Ui.text(a, v[1], 12, Ui.MUTED, false);
            l.setPadding(0, Ui.dp(4), 0, 0);
            t.addView(l);
            tiles.addView(t, Ui.margins(new LinearLayout.LayoutParams(0, -2, 1f), 0, 0, 8, 0));
        }
        c.addView(tiles);
        List<java.util.Map.Entry<String, Integer>> doms, sitesL;
        synchronized (a.store.blockedDomains) {
            doms = new ArrayList<>(a.store.blockedDomains.entrySet());
            sitesL = new ArrayList<>(a.store.blockedSites.entrySet());
        }
        java.util.Comparator<java.util.Map.Entry<String, Integer>> byCount = new java.util.Comparator<java.util.Map.Entry<String, Integer>>() {
            public int compare(java.util.Map.Entry<String, Integer> x, java.util.Map.Entry<String, Integer> y) { return y.getValue() - x.getValue(); }
        };
        java.util.Collections.sort(doms, byCount);
        java.util.Collections.sort(sitesL, byCount);
        c.addView(section("Most blocked trackers"));
        reportBars(c, doms, 12);
        c.addView(section("Sites with the most trackers"));
        reportBars(c, sitesL, 8);
        TextView reset = Ui.text(a, "Reset report", 14, a.accent(), true);
        reset.setPadding(0, Ui.dp(22), 0, 0);
        final View[] pg = new View[1];
        click(reset, new Runnable() {
            public void run() {
                synchronized (a.store.blockedDomains) { a.store.blockedDomains.clear(); a.store.blockedSites.clear(); }
                a.store.statAds = a.store.statTrackers = a.store.statBytes = 0;
                a.store.reportSince = System.currentTimeMillis();
                a.removeOverlay(pg[0]);
                privacyReport();
            }
        });
        c.addView(reset);
        pg[0] = page("Privacy report", c, null);
    }

    private void reportBars(LinearLayout c, List<java.util.Map.Entry<String, Integer>> l, int n) {
        if (l.isEmpty()) {
            TextView e = Ui.text(a, "Nothing yet — browse a little and check back.", 13, Ui.MUTED, false);
            e.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
            c.addView(e);
            return;
        }
        int max = l.get(0).getValue();
        for (int i = 0; i < Math.min(n, l.size()); i++) {
            java.util.Map.Entry<String, Integer> en = l.get(i);
            LinearLayout r = Ui.col(a);
            r.setPadding(0, Ui.dp(8), 0, Ui.dp(4));
            LinearLayout top = Ui.row(a);
            top.addView(Ui.single(Ui.text(a, en.getKey(), 14, Ui.TEXT, false)), new LinearLayout.LayoutParams(0, -2, 1f));
            top.addView(Ui.text(a, String.format(Locale.UK, "%,d", en.getValue()), 13, Ui.MUTED, true));
            r.addView(top);
            FrameLayout track = new FrameLayout(a);
            track.setBackground(Ui.round(Ui.SURFACE, 3));
            View bar = new View(a);
            bar.setBackground(Ui.round(a.accent(), 3));
            track.addView(bar, new FrameLayout.LayoutParams(-1, -1));
            bar.setPivotX(0);
            bar.setScaleX(Math.max(0.02f, en.getValue() / (float) max));
            r.addView(track, Ui.margins(Ui.lp(-1, Ui.dp(6)), 0, 6, 0, 0));
            c.addView(r);
        }
    }

    // ------------------------------------------------------------------ snackbar & pull to refresh

    private View snack;

    void hideSnackbar() {
        if (snack != null) { MainActivity.detach(snack); snack = null; }
    }

    void snackbar(String text, String action, final Runnable r) {
        if (snack != null) MainActivity.detach(snack);
        final LinearLayout bar = Ui.row(a);
        bar.setPadding(Ui.dp(18), 0, Ui.dp(6), 0);
        bar.setBackground(Ui.round(0xF01C1C1F, 26));
        bar.setElevation(Ui.dp(8));
        TextView st = Ui.text(a, text, 14, 0xFFF2F2F3, false);
        st.setMaxLines(3);
        st.setEllipsize(android.text.TextUtils.TruncateAt.END);
        st.setPadding(0, Ui.dp(12), 0, Ui.dp(12));
        st.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));
        bar.setMinimumHeight(Ui.dp(52));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView act = Ui.text(a, action, 14, Ui.SPACE_COLORS[0], true);
        act.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        click(act, new Runnable() { public void run() { View h = (View) bar.getParent(); MainActivity.detach(h instanceof FrameLayout && h != a.chipLayer ? h : bar); if (snack == h) snack = null; r.run(); } });
        bar.addView(act);
        // taller when the message needs more than one line (the folded cover screen is narrow)
        FrameLayout.LayoutParams lp = Ui.flp(-1, -2, Gravity.BOTTOM);
        lp.setMargins(Ui.dp(12), 0, Ui.dp(12), a.barInset());
        a.chipLayer.addView(bar, lp);
        snack = bar;
        bar.setAlpha(0f);
        bar.setTranslationY(Ui.dp(16));
        bar.animate().alpha(1f).translationY(0).setDuration(Ui.d(320)).setInterpolator(Ui.spring()).start();
        final int life = 6500;   // long enough to read and reach for Undo
        // a thin line along the bottom shows how long you have left
        final View timer = new View(a);
        timer.setBackgroundColor(Ui.alpha(Ui.SPACE_COLORS[0], 0.8f));
        timer.setPivotX(0);
        FrameLayout tf = new FrameLayout(a);
        tf.addView(timer, Ui.flp(-1, Ui.dp(2), Gravity.BOTTOM));
        bar.setClipToOutline(true);
        a.chipLayer.removeView(bar);
        // while your finger rests on it (reaching for Undo, reading a long message) the countdown waits
        final long[] endsAt = {System.currentTimeMillis() + life};
        final long[] left = {0};
        final Runnable[] expire = new Runnable[1];
        FrameLayout holderF = new FrameLayout(a) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                int ac = e.getActionMasked();
                if (ac == MotionEvent.ACTION_DOWN && left[0] == 0) {
                    left[0] = Math.max(1, endsAt[0] - System.currentTimeMillis());
                    a.ui.removeCallbacks(expire[0]);
                    timer.animate().cancel();
                } else if ((ac == MotionEvent.ACTION_UP || ac == MotionEvent.ACTION_CANCEL) && left[0] > 0) {
                    long rest = Math.max(left[0], 2500);   // a moment more to read once you let go
                    left[0] = 0;
                    endsAt[0] = System.currentTimeMillis() + rest;
                    timer.animate().scaleX(0f).setDuration(rest).setInterpolator(new android.view.animation.LinearInterpolator()).start();
                    a.ui.postDelayed(expire[0], rest);
                }
                return super.dispatchTouchEvent(e);
            }
        };
        holderF.addView(bar, new FrameLayout.LayoutParams(-1, -2));
        holderF.addView(tf, new FrameLayout.LayoutParams(-1, -1));
        holderF.setClipToOutline(true);
        holderF.setBackground(Ui.round(0x00000000, 26));
        holderF.setElevation(Ui.dp(8));
        a.chipLayer.addView(holderF, lp);
        snack = holderF;
        // the countdown is information, not decoration: it runs at full length even with Reduce motion on
        timer.animate().scaleX(0f).setDuration(life).setInterpolator(new android.view.animation.LinearInterpolator()).start();
        final View sb = holderF;
        Gestures.swipeAway(holderF, new Runnable() { public void run() { if (snack == sb) snack = null; MainActivity.detach(sb); } });
        expire[0] = new Runnable() {
            public void run() {
                if (snack != sb) return;
                snack = null;
                sb.animate().alpha(0f).translationY(Ui.dp(12)).setDuration(Ui.d(200)).withEndAction(new Runnable() { public void run() { MainActivity.detach(sb); } }).start();
            }
        };
        a.ui.postDelayed(expire[0], life);
    }

    private float pullY;
    private boolean pullArmed, pullBlocked;
    private FrameLayout pullView;
    private ImageView pullIcon;

    private boolean pullReady;

    void pullToRefresh(final WebView w, MotionEvent e) {
        if (!a.store.pullRefresh) return;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                pullY = e.getRawY();
                pullArmed = w.getScrollY() == 0;
                pullBlocked = false;
                if (pullArmed) {
                    float sc = w.getScale();
                    int x = (int) (e.getX() / sc), y = (int) (e.getY() / sc);
                    w.evaluateJavascript("(function(x,y){var el=document.elementFromPoint(x,y);while(el&&el!==document.body&&el!==document.documentElement){var s=getComputedStyle(el);"
                            + "if(s.touchAction==='none'||s.touchAction.indexOf('pan-x')===0||s.touchAction.indexOf('pinch')===0)return true;"
                            + "if((s.overflowY==='auto'||s.overflowY==='scroll')&&el.scrollTop>0)return true;el=el.parentElement;}"
                            + "var se=document.scrollingElement||document.documentElement;return se.scrollTop>0;})(" + x + "," + y + ")",
                            new ValueCallback<String>() { public void onReceiveValue(String v) { if ("true".equals(v)) { pullBlocked = true; hidePull(); } } });
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!pullArmed) break;
                if (pullBlocked || w.getScrollY() != 0 || e.getPointerCount() > 1) { pullArmed = false; hidePull(); break; }
                float dy = (e.getRawY() - pullY) * 0.5f;
                if (dy <= Ui.dp(8)) { hidePull(); break; }
                boolean ready = dy >= Ui.dp(72);
                if (ready != pullReady) { pullReady = ready; if (ready) w.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); }
                showPull(Math.min(dy, Ui.dp(110)), ready);
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean go = pullArmed && !pullBlocked && w.getScrollY() == 0 && e.getActionMasked() == MotionEvent.ACTION_UP
                        && (e.getRawY() - pullY) * 0.5f >= Ui.dp(72);
                pullArmed = false;
                pullReady = false;
                if (go) {
                    w.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
                    w.reload();
                    // like Safari: the arrow keeps turning until the page has come back (at most ~8 s), not one fixed spin
                    if (pullView != null) {
                        pullView.animate().translationY(Ui.dp(28)).setDuration(Ui.d(200)).start();
                        spinPull(w, pullIcon, System.currentTimeMillis());
                    }
                } else hidePull();
                break;
            }
        }
    }

    private void showPull(float dist, boolean ready) {
        if (pullView == null || pullView.getParent() == null) {
            pullView = new FrameLayout(a);
            pullView.setBackground(Ui.round(Ui.SURFACE, 22));
            pullView.setElevation(Ui.dp(6));
            pullIcon = Ui.icon(a, R.drawable.ic_refresh, Ui.TEXT2, 22);
            pullView.addView(pullIcon, Ui.flp(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
            a.chipLayer.addView(pullView, Ui.flp(Ui.dp(44), Ui.dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        }
        pullView.setTranslationY(dist - Ui.dp(44));
        pullView.setAlpha(Math.min(1f, dist / Ui.dp(60)));
        pullIcon.setRotation(dist * 2.5f);
        pullIcon.setColorFilter(ready ? a.accent() : Ui.TEXT2, android.graphics.PorterDuff.Mode.SRC_IN);
    }

    private void spinPull(final WebView w, final ImageView icon, final long since) {
        if (icon == null || icon != pullIcon || pullView == null) return;
        icon.setColorFilter(a.accent(), android.graphics.PorterDuff.Mode.SRC_IN);
        icon.animate().rotationBy(360).setDuration(700).setInterpolator(new android.view.animation.LinearInterpolator())
                .withEndAction(new Runnable() {
                    public void run() {
                        long t = System.currentTimeMillis() - since;
                        boolean loading = w.getProgress() < 100 && w.getParent() != null;
                        if ((loading || t < 600) && t < 8000) spinPull(w, icon, since);
                        else if (icon == pullIcon && pullView != null) {
                            final View pv = pullView;
                            pullView = null;
                            pv.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(Ui.d(180)).withEndAction(new Runnable() { public void run() { MainActivity.detach(pv); } }).start();
                        }
                    }
                }).start();
    }

    private void hidePull() {
        if (pullView != null) { MainActivity.detach(pullView); pullView = null; }
    }


    // ------------------------------------------------------------------ Google account, sync, bookmarks, passwords

    private LinearLayout accountHolder;
    private Runnable accountRefresh;

    void onAccountChanged() {
        if (accountRefresh != null && accountHolder != null && accountHolder.isAttachedToWindow()) accountRefresh.run();
    }

    View accountCard(final Runnable again) {
        final LinearLayout card = Ui.col(a);
        card.setPadding(Ui.dp(16), Ui.dp(16), Ui.dp(16), Ui.dp(14));
        card.setBackground(Ui.round(Ui.SURFACE, 20));
        accountHolder = card;
        accountRefresh = new Runnable() { public void run() { fillAccount(card); } };
        fillAccount(card);
        LinearLayout.LayoutParams lp = Ui.lp(-1, -2);
        lp.topMargin = Ui.dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private void fillAccount(LinearLayout card) {
        card.removeAllViews();
        final GoogleAccount g = a.account;
        if (!g.signedIn()) {
            LinearLayout r = Ui.row(a);
            FrameLayout av = new FrameLayout(a);
            av.setBackground(Ui.round(Ui.SURFACE2, 22));
            av.addView(Ui.icon(a, R.drawable.ic_info, Ui.MUTED, 20), Ui.flp(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
            r.addView(av, Ui.lp(Ui.dp(44), Ui.dp(44)));
            LinearLayout tx = Ui.col(a);
            tx.setPadding(Ui.dp(14), 0, 0, 0);
            tx.addView(Ui.text(a, "Sign in with Google", 16, Ui.TEXT, true));
            TextView s = Ui.text(a, "Sync favourites, bookmarks, history, Spaces, extensions and open tabs across your devices", 13, Ui.MUTED, false);
            s.setLineSpacing(0, 1.25f);
            s.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(s);
            r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
            card.addView(r);
            TextView b = Ui.pillButton(a, "Sign in", a.accent(), Ui.ON_ACCENT);
            click(b, new Runnable() { public void run() { g.choose(); } });
            card.addView(b, Ui.margins(Ui.lp(-1, Ui.dp(44)), 0, 14, 0, 0));
            return;
        }
        LinearLayout r = Ui.row(a);
        TextView av = Ui.text(a, g.email.substring(0, 1).toUpperCase(), 18, Ui.ON_ACCENT, true);
        av.setGravity(Gravity.CENTER);
        av.setBackground(Ui.round(a.accent(), 22));
        r.addView(av, Ui.lp(Ui.dp(44), Ui.dp(44)));
        LinearLayout tx = Ui.col(a);
        tx.setPadding(Ui.dp(14), 0, 0, 0);
        tx.addView(Ui.single(Ui.text(a, g.email, 15, Ui.TEXT, true)));
        String status = g.busy ? "Syncing…" : g.lastError != null ? g.lastError
                : g.lastSync > 0 ? "Synced " + (System.currentTimeMillis() - g.lastSync < 60000 ? "just now" : Ui.ago(g.lastSync) + " ago") : "Not synced yet";
        TextView st = Ui.text(a, status, 13, g.lastError != null ? Ui.WARN : Ui.MUTED, false);
        st.setPadding(0, Ui.dp(3), 0, 0);
        tx.addView(st);
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(r);
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(14), 0, 0);
        TextView sync = Ui.pillButton(a, g.needsSetup ? "Set up sync" : "Sync now", a.accent(), Ui.ON_ACCENT);
        click(sync, new Runnable() { public void run() { if (g.needsSetup) syncSetup(); else { g.sync(true); onAccountChanged(); } } });
        TextView web = Ui.pillButton(a, "Google sites", Ui.BG, Ui.TEXT);
        click(web, new Runnable() { public void run() { a.closeOverlays(); a.openTab(g.webSignInUrl(), false); } });
        btns.addView(sync, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(42), 1f), 0, 0, 6, 0));
        btns.addView(web, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(42), 1f), 6, 0, 0, 0));
        card.addView(btns);
        TextView out = Ui.text(a, "Sign out", 13.5f, Ui.MUTED, true);
        out.setPadding(0, Ui.dp(12), 0, 0);
        click(out, new Runnable() {
            public void run() {
                dialog().setTitle("Sign out of " + g.email + "?").setMessage("Your data stays on this phone and in your Google Drive. Sync stops on this device.")
                        .setPositiveButton("Sign out", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { g.signOut(); } })
                        .setNegativeButton("Cancel", null).show();
            }
        });
        card.addView(out);
    }

    /** One-time Google Cloud setup so Google lets Bastion keep its sync file in your Drive. */
    void syncSetup() {
        LinearLayout c = Ui.col(a);
        c.addView(Ui.text(a, "Set up Tern Sync", 19, Ui.TEXT, true));
        TextView intro = Ui.text(a, "Google only gives Drive access to apps registered to a Google Cloud project. It's free and takes about 5 minutes on a computer — you only do it once.", 13.5f, Ui.MUTED, false);
        intro.setLineSpacing(0, 1.3f);
        intro.setPadding(0, Ui.dp(6), 0, Ui.dp(8));
        c.addView(intro);
        String[] steps = {
                "Open Google Cloud Console and create a project (any name).",
                "APIs & Services → Library → enable “Google Drive API”.",
                "OAuth consent screen → External → add your email as a test user.",
                "Credentials → Create credentials → OAuth client ID → Android, with the package name and SHA-1 below.",
                "Come back here and tap Try again."};
        for (int i = 0; i < steps.length; i++) {
            LinearLayout r = Ui.row(a);
            r.setGravity(Gravity.TOP);
            r.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
            TextView n = Ui.text(a, String.valueOf(i + 1), 12, Ui.ON_ACCENT, true);
            n.setGravity(Gravity.CENTER);
            n.setBackground(Ui.round(a.accent(), 11));
            r.addView(n, Ui.lp(Ui.dp(22), Ui.dp(22)));
            TextView t = Ui.text(a, steps[i], 14, Ui.TEXT2, false);
            t.setLineSpacing(0, 1.25f);
            t.setPadding(Ui.dp(12), Ui.dp(2), 0, 0);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            c.addView(r);
        }
        final String pkg = a.getPackageName(), sha = a.account.sha1();
        c.addView(copyRow("Package name", pkg));
        c.addView(copyRow("SHA-1", sha));
        final View[] holder = new View[1];
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(16), 0, 0);
        TextView console = Ui.pillButton(a, "Open console", Ui.BG, Ui.TEXT);
        click(console, new Runnable() { public void run() { a.closeOverlays(); a.openTab("https://console.cloud.google.com/apis/credentials", false); } });
        TextView retry = Ui.pillButton(a, "Try again", a.accent(), Ui.ON_ACCENT);
        click(retry, new Runnable() { public void run() { a.removeOverlay(holder[0]); a.account.needsSetup = false; a.account.sync(true); onAccountChanged(); } });
        btns.addView(console, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(44), 1f), 0, 0, 6, 0));
        btns.addView(retry, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(44), 1f), 6, 0, 0, 0));
        c.addView(btns);
        holder[0] = sheet(c);
    }

    private View copyRow(String label, final String value) {
        LinearLayout r = Ui.row(a);
        r.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(4), Ui.dp(10));
        r.setBackground(Ui.round(Ui.BG, 12));
        LinearLayout tx = Ui.col(a);
        tx.addView(Ui.text(a, label, 12, Ui.MUTED, false));
        TextView v = Ui.text(a, value, 13, Ui.TEXT, true);
        v.setTypeface(Typeface.MONOSPACE);
        v.setPadding(0, Ui.dp(3), 0, 0);
        tx.addView(v);
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton cp = Ui.iconButton(a, R.drawable.ic_copy, Ui.TEXT2, 0, 44, "Copy " + label);
        click(cp, new Runnable() { public void run() { a.copy(value); a.toast("Copied"); } });
        r.addView(cp);
        LinearLayout.LayoutParams lp = Ui.lp(-1, -2);
        lp.topMargin = Ui.dp(10);
        r.setLayoutParams(lp);
        return r;
    }

    void passwordsSheet() {
        LinearLayout c = Ui.col(a);
        c.addView(Ui.text(a, "Passwords", 19, Ui.TEXT, true));
        TextView t = Ui.text(a, "Tern fills passwords through Android's autofill, so the passwords you saved in Chrome appear when you tap a sign-in box — as long as Google is your autofill service. New passwords you enter are offered to Google Password Manager too.", 14, Ui.TEXT2, false);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        c.addView(t);
        c.addView(actionRow(R.drawable.ic_settings, "Check autofill service", "Settings → Passwords & accounts → Autofill: choose Google", new Runnable() {
            public void run() {
                try {
                    a.suppressLock = true;
                    a.startActivity(new Intent("android.settings.REQUEST_SET_AUTOFILL_SERVICE").setData(Uri.parse("package:com.google.android.gms")));
                } catch (Exception e) {
                    try { a.startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) {}
                }
            }
        }));
        c.addView(actionRow(R.drawable.ic_lock, "Open Google Password Manager", "View, edit and check your saved passwords", new Runnable() {
            public void run() { a.closeOverlays(); a.openTab("https://passwords.google.com/", false); }
        }));
        sheet(c);
    }

    boolean bookmarked(String url) {
        for (Store.Item b : a.store.bookmarks) if (b.url.equals(url)) return true;
        return false;
    }

    void toggleBookmark() {
        Store.Tab t = a.currentTab();
        if (t == null || Store.HOME.equals(t.url)) return;
        for (final Store.Item b : a.store.bookmarks) if (b.url.equals(t.url)) {
            final int at = a.store.bookmarks.indexOf(b);
            a.store.bookmarks.remove(b);
            snackbar("Bookmark removed", "Undo", new Runnable() { public void run() { a.store.bookmarks.add(Math.min(at, a.store.bookmarks.size()), b); flash("Bookmark restored"); } });
            return;
        }
        final Store.Item bm = new Store.Item(Ui.prettyName(t.title, t.url), t.url, null, System.currentTimeMillis());
        a.store.bookmarks.add(0, bm);
        snackbar("Bookmarked", "Rename", new Runnable() {
            public void run() {
                prompt("Bookmark name", bm.title, "Name", new TextHandler() {
                    public void done(String text) { if (!text.trim().isEmpty()) { bm.title = text.trim(); a.store.save(); flash("Renamed"); } }
                });
            }
        });
    }

    void pickBookmarksFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        a.suppressLock = true;
        a.startActivityForResult(i, MainActivity.REQ_IMPORT);
        a.toast("Choose the bookmarks .html file exported from Chrome");
    }

    /** Imports a Chrome / Netscape bookmarks HTML export. */
    void importBookmarks(final Uri uri) {
        new Thread(new Runnable() {
            public void run() {
                int n = 0;
                final List<Store.Item> found = new ArrayList<>();
                try {
                    String html = new String(Ext.readAll(a.getContentResolver().openInputStream(uri)), "UTF-8");
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("<A[^>]*HREF=\"([^\"]+)\"[^>]*>(.*?)</A>", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL).matcher(html);
                    while (m.find()) {
                        String url = m.group(1);
                        if (!url.startsWith("http")) continue;
                        String title = android.text.Html.fromHtml(m.group(2), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
                        found.add(new Store.Item(title, url, null, System.currentTimeMillis() - found.size()));
                    }
                } catch (Exception ignored) {}
                a.ui.post(new Runnable() {
                    public void run() {
                        int added = 0;
                        for (Store.Item it : found) if (!bookmarked(it.url)) { a.store.bookmarks.add(it); added++; }
                        a.toast(found.isEmpty() ? "No bookmarks found in that file" : "Imported " + added + " bookmarks");
                        if (added > 0) { a.closeOverlays(); libraryPage(4); }
                    }
                });
            }
        }).start();
    }

    private void fillDevices(LinearLayout c) {
        GoogleAccount g = a.account;
        if (!g.signedIn()) {
            TextView e = Ui.text(a, "Sign in with Google in Settings to see tabs open on your other devices.", 14, Ui.MUTED, false);
            e.setPadding(0, Ui.dp(24), 0, Ui.dp(12));
            c.addView(e);
            TextView b = Ui.pillButton(a, "Sign in", a.accent(), Ui.ON_ACCENT);
            click(b, new Runnable() { public void run() { a.account.choose(); } });
            c.addView(b, Ui.lp(-2, Ui.dp(42)));
            return;
        }
        java.util.Iterator<String> it = g.devices.keys();
        boolean any = false;
        while (it.hasNext()) {
            JSONObject d = g.devices.optJSONObject(it.next());
            if (d == null) continue;
            any = true;
            c.addView(section(d.optString("name", "Device") + " · " + Ui.ago(d.optLong("t")) + " ago"));
            JSONArray tabs = d.optJSONArray("tabs");
            if (tabs != null) for (int i = 0; i < Math.min(50, tabs.length()); i++) {
                final JSONObject t = tabs.optJSONObject(i);
                if (t == null) continue;
                c.addView(actionRow(R.drawable.ic_sidebar, t.optString("title"), Ui.host(t.optString("url")) + " · " + t.optString("space"), new Runnable() {
                    public void run() { a.closeOverlays(); a.openTab(t.optString("url"), false); }
                }));
            }
        }
        if (!any) {
            TextView e = Ui.text(a, "No other devices yet. Install Tern on another phone or tablet and sign in with the same account.", 14, Ui.MUTED, false);
            e.setPadding(0, Ui.dp(24), 0, Ui.dp(12));
            c.addView(e);
        }
    }


    // ------------------------------------------------------------------ 1.6 helpers

    /** Add/remove entries in a list setting (filter list URLs or blocked domains). */
    void editList(final JSONArray list, final String title, final String hint, final boolean urls, final Runnable again) {
        final String[] items = new String[list.length() + 1];
        items[0] = "Add…";
        for (int i = 0; i < list.length(); i++) items[i + 1] = list.optString(i) + "  ✕";
        choose(title, items, new ChoiceHandler() {
            public void pick(int w) {
                if (w == 0) {
                    prompt(title, "", hint, new TextHandler() {
                        public void done(String t) {
                            t = t.trim();
                            if (t.isEmpty()) return;
                            if (!urls) t = Ui.host(t.contains("://") ? t : "https://" + t);
                            if (urls && !t.startsWith("http")) { a.toast("Enter a web address"); return; }
                            list.put(t);
                            if (urls) updateFilters(); else a.shield.setMine(a.store.myBlocked);
                            again.run();
                        }
                    });
                } else {
                    list.remove(w - 1);
                    if (!urls) a.shield.setMine(a.store.myBlocked);
                    again.run();
                }
            }
        });
    }

    void sendToDevice() {
        final Store.Tab t = a.currentTab();
        if (t == null) return;
        final List<String> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        java.util.Iterator<String> it = a.account.devices.keys();
        while (it.hasNext()) {
            String id = it.next();
            JSONObject d = a.account.devices.optJSONObject(id);
            if (d == null) continue;
            ids.add(id);
            names.add(d.optString("name", "Device"));
        }
        if (ids.isEmpty()) { a.toast("No other devices yet"); return; }
        choose("Send to", names.toArray(new String[0]), new ChoiceHandler() {
            public void pick(int w) { a.account.send(ids.get(w), t.url, Ui.prettyName(t.title, t.url)); }
        });
    }

}
