package com.bastion.browser;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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
import android.widget.ProgressBar;

/** A site installed to the home screen, running in its own window without browser UI (like Chrome's installed apps). */
public class WebAppActivity extends Activity {
    private WebView web;
    private String home, scopeHost;
    private ValueCallback<Uri[]> fileCb;
    private View customView;
    private Shield shield;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        Ui.apply(dark);
        Uri data = getIntent().getData();
        if (data == null) { finish(); return; }
        home = data.toString();
        scopeHost = Shield.base(Ui.host(home));
        String name = getIntent().getStringExtra("name");
        int color = Ui.BG;
        try { String c = getIntent().getStringExtra("color"); if (c != null && !c.isEmpty()) color = Color.parseColor(c); } catch (Exception ignored) {}
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(Ui.BG);
        final boolean lightBar = Color.luminance(color) > 0.5f;
        if (Build.VERSION.SDK_INT >= 28) setTaskDescription(new ActivityManager.TaskDescription(name == null ? Ui.host(home) : name, null, color));
        shield = Shield.shared(this);

        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        web = new WebView(new android.view.ContextThemeWrapper(this, dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setUserAgentString(MainActivity.userAgent(s.getUserAgentString(), false));
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                String scheme = r.getUrl().getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    // links that leave the app's site open in Bastion
                    if (!Shield.base(Ui.host(u)).equals(scopeHost) && r.isForMainFrame()) {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u), WebAppActivity.this, MainActivity.class));
                        return true;
                    }
                    return false;
                }
                try {
                    Intent i = Intent.parseUri(u, Intent.URI_INTENT_SCHEME);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    startActivity(i);
                } catch (Exception ignored) {}
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (r.isForMainFrame() || r.getUrl().getHost() == null) return null;
                return shield.classify(r.getUrl().getHost(), Ui.host(home), 1) != null ? Shield.empty() : null;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                bar.setProgress(p);
                bar.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }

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

            @Override
            public void onReceivedIcon(WebView v, Bitmap icon) {}
        });
        web.setDownloadListener(new android.webkit.DownloadListener() {
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url), WebAppActivity.this, MainActivity.class));
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        root.addView(bar, new FrameLayout.LayoutParams(-1, Ui.dp(3)));
        setContentView(root);
        // the window only exists once content is set; asking for its insets controller earlier crashes on newer Android
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsetsController ic = getWindow().getDecorView().getWindowInsetsController();
                if (ic != null) ic.setSystemBarsAppearance(lightBar ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            } catch (Throwable ignored) {}
        }
        if (b != null) web.restoreState(b); else web.loadUrl(home);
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
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        super.onBackPressed();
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
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
