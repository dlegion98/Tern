package com.bastion.browser;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Links opened from other apps land here, like Chrome's Custom Tabs: a quick viewer that runs inside the app that
 * opened the link, so back (or ✕) returns straight to that app. "Open in Tern" moves the page to the full browser.
 */
public class LinkActivity extends Activity {
    static final String PREFS = "links";
    private WebView web;
    private Shield shield;
    private Store store;
    private TextView title, host;
    private ImageButton lock;
    private ValueCallback<Uri[]> fileCb;
    private View customView;
    private FrameLayout root;

    static boolean quickView(android.content.Context c) { return c.getSharedPreferences(PREFS, 0).getBoolean("quick", true); }
    static void setQuickView(android.content.Context c, boolean on) { c.getSharedPreferences(PREFS, 0).edit().putBoolean("quick", on).apply(); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        String url = urlOf(in);
        if (url == null) { finish(); return; }
        if (!quickView(this) || !(url.startsWith("http://") || url.startsWith("https://"))) { openInBastion(url); return; }
        installCrashHandler();
        try {
            build(in, url, b);
        } catch (Throwable e) {
            // Never leave the user with a crash: record what went wrong and open the link as a normal tab instead.
            MainActivity.writeCrash(this, Thread.currentThread(), e);
            openInBastion(url);
        }
    }

    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        if (prev != null && prev.getClass().getName().contains("Bastion")) return;
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                MainActivity.writeCrash(getApplicationContext(), t, e);
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    private void build(Intent in, String url, Bundle b) {
        Ui.init(this);
        store = new Store(this);
        MainActivity.rejectGoogleConsent(store.cookieBanners);
        boolean dark = store.theme == 2 || (store.theme == 0 && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES);
        Ui.apply(dark);
        int barColor = Ui.BG;
        int tc = in.getIntExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0);
        if (tc != 0) barColor = tc | 0xFF000000;
        final boolean lightBar = Color.luminance(barColor) > 0.5f;
        int fg = lightBar ? 0xFF111114 : 0xFFF2F2F3, fg2 = lightBar ? 0xFF6B6B73 : 0xFF9A9AA2;
        getWindow().setStatusBarColor(barColor);
        getWindow().setNavigationBarColor(Ui.BG);
        shield = Shield.shared(this);

        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // toolbar: ✕ | title + site | open in Bastion | ⋮
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(barColor);
        bar.setPadding(Ui.dp(4), 0, Ui.dp(4), 0);
        ImageButton close = Ui.iconButton(this, R.drawable.ic_close, fg, 0, 48, "Close and go back");
        close.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { finish(); } });
        bar.addView(close);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Ui.dp(4), 0, Ui.dp(4), 0);
        title = Ui.text(this, "", 15, fg, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout hrow = new LinearLayout(this);
        hrow.setGravity(Gravity.CENTER_VERTICAL);
        lock = new ImageButton(this);
        lock.setImageResource(R.drawable.ic_lock);
        lock.setColorFilter(fg2);
        lock.setBackground(null);
        lock.setPadding(0, 0, Ui.dp(4), 0);
        lock.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        hrow.addView(lock, new LinearLayout.LayoutParams(Ui.dp(16), Ui.dp(12)));
        host = Ui.text(this, Ui.host(url), 12, fg2, false);
        host.setSingleLine(true);
        host.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hrow.addView(host);
        texts.addView(title);
        texts.addView(hrow);
        bar.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton open = Ui.iconButton(this, R.drawable.ic_forward, fg, 0, 48, "Open in Tern");
        open.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openInBastion(currentUrl()); } });
        bar.addView(open);
        final ImageButton more = Ui.iconButton(this, R.drawable.ic_more, fg, 0, 48, "More");
        more.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { menu(more); } });
        bar.addView(more);
        col.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(56)));

        final ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        FrameLayout webBox = new FrameLayout(this);
        web = new WebView(new android.view.ContextThemeWrapper(this, dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSupportMultipleWindows(false);
        s.setUserAgentString(MainActivity.userAgent(s.getUserAgentString(), false));
        if (Build.VERSION.SDK_INT >= 33) s.setAlgorithmicDarkeningAllowed(store.darkPages);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, !store.block3pCookies);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String scheme = r.getUrl().getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) return false;
                try {
                    Intent i = Intent.parseUri(r.getUrl().toString(), Intent.URI_INTENT_SCHEME);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    i.setSelector(null);
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        Intent i = Intent.parseUri(r.getUrl().toString(), Intent.URI_INTENT_SCHEME);
                        String fb = i.getStringExtra("browser_fallback_url");
                        if (fb != null) v.loadUrl(fb);
                    } catch (Exception ignored) {}
                }
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                try {
                    if (r.isForMainFrame() || r.getUrl().getHost() == null || store.shieldLevel == 0) return null;
                    String page = pageHost;
                    if (page != null && store.shieldAllow.contains(page)) return null;
                    return shield.classify(r.getUrl().getHost(), page, store.shieldLevel) != null ? Shield.empty() : null;
                } catch (Throwable e) { return null; }
            }

            @Override
            public void onPageStarted(WebView v, String u, Bitmap fav) {
                pageHost = Ui.host(u);
                updateBar(u, null);
            }

            @Override
            public void onPageFinished(WebView v, String u) {
                updateBar(u, v.getTitle());
                if (store.shieldLevel > 0 && !store.shieldAllow.contains(Ui.host(u))) {
                    StringBuilder css = new StringBuilder(Shield.COSMETIC_CSS);
                    if (store.cookieBanners) css.append(Shield.COOKIE_CSS);
                    v.evaluateJavascript("(function(){if(document.getElementById('__bastion_shield'))return;var s=document.createElement('style');s.id='__bastion_shield';s.textContent="
                            + org.json.JSONObject.quote(css.toString()) + ";(document.head||document.documentElement).appendChild(s);})()", null);
                    if (store.cookieBanners) {
                        try { v.evaluateJavascript(new String(Ext.readAll(getAssets().open("consent.js")), "UTF-8"), null); } catch (Exception ignored) {}
                    }
                    try { v.evaluateJavascript(new String(Ext.readAll(getAssets().open("antiadblock.js")), "UTF-8"), null); } catch (Exception ignored) {}
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                progress.setProgress(p);
                progress.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView v, String t) { updateBar(v.getUrl(), t); }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try { startActivityForResult(p.createIntent(), 1); } catch (Exception e) { fileCb = null; return false; }
                return true;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) {
                customView = view;
                root.addView(view, new FrameLayout.LayoutParams(-1, -1));
            }

            @Override
            public void onHideCustomView() {
                if (customView != null) root.removeView(customView);
                customView = null;
            }
        });
        web.setDownloadListener(new android.webkit.DownloadListener() {
            public void onDownloadStart(String u, String ua, String cd, String mime, long len) { openInBastion(u); }
        });
        webBox.addView(web, new FrameLayout.LayoutParams(-1, -1));
        webBox.addView(progress, new FrameLayout.LayoutParams(-1, Ui.dp(3)));
        col.addView(webBox, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        root.setFitsSystemWindows(true);
        setContentView(root);
        // the window only exists once content is set; asking for its insets controller earlier crashes on newer Android
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsetsController ic = getWindow().getDecorView().getWindowInsetsController();
                if (ic != null) ic.setSystemBarsAppearance(lightBar ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            } catch (Throwable ignored) {}
        }
        pageHost = Ui.host(url);
        if (b != null) web.restoreState(b); else web.loadUrl(url);
    }

    private volatile String pageHost;

    private void updateBar(String u, String t) {
        if (u == null || title == null) return;
        host.setText(Ui.host(u));
        lock.setVisibility(u.startsWith("https://") ? View.VISIBLE : View.GONE);
        title.setText(t == null || t.isEmpty() || t.startsWith("http") ? Ui.host(u) : t);
    }

    private String currentUrl() {
        String u = web == null ? null : web.getUrl();
        return u != null ? u : urlOf(getIntent());
    }

    static String urlOf(Intent i) {
        if (i == null) return null;
        if (i.getData() != null) return i.getData().toString();
        return null;
    }

    private void openInBastion(String url) {
        Intent i = new Intent(this, MainActivity.class);
        i.setAction(Intent.ACTION_VIEW);
        if (url != null) i.setData(Uri.parse(url));
        i.putExtra("fromLinkView", true);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception ignored) {}
        finish();
    }

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Open in Tern");
        m.getMenu().add(0, 2, 0, "Share");
        m.getMenu().add(0, 3, 0, "Copy link");
        m.getMenu().add(0, 4, 0, "Reload");
        m.getMenu().add(0, 5, 0, "Open in another app");
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            public boolean onMenuItemClick(android.view.MenuItem it) {
                String u = currentUrl();
                switch (it.getItemId()) {
                    case 1: openInBastion(u); break;
                    case 2: startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, u), null)); break;
                    case 3:
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("link", u));
                        Toast.makeText(LinkActivity.this, "Link copied", Toast.LENGTH_SHORT).show();
                        break;
                    case 4: web.reload(); break;
                    case 5:
                        try { startActivity(Intent.createChooser(new Intent(Intent.ACTION_VIEW, Uri.parse(u)), null)); } catch (Exception ignored) {}
                        break;
                }
                return true;
            }
        });
        m.show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (fileCb != null) fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
        fileCb = null;
    }

    @Override
    public void onBackPressed() {
        if (customView != null) { web.getWebChromeClient().onHideCustomView(); return; }
        if (web != null && web.canGoBack()) {
            android.webkit.WebBackForwardList h = web.copyBackForwardList();
            int i = h.getCurrentIndex() - 1;
            while (i >= 0 && h.getItemAtIndex(i) != null && MainActivity.REDIRECTOR.matcher(h.getItemAtIndex(i).getUrl()).find()) i--;
            if (i >= 0) { web.goBackOrForward(i - h.getCurrentIndex()); return; }
        }
        finish(); // back to the app that opened the link
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
        if (web != null) web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        if (web != null) { web.stopLoading(); web.destroy(); }
        super.onDestroy();
    }
}
