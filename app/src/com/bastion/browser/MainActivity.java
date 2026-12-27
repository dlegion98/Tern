package com.bastion.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.KeyguardManager;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity implements SensorEventListener {
    static final int REQ_FILE = 11, REQ_UNLOCK = 12, REQ_PERM = 13, REQ_EXT_FILE = 14, REQ_VOICE = 15, REQ_NOTIFY = 16, REQ_ACCOUNT = 17, REQ_IMPORT = 18, REQ_WALLPAPER = 19, REQ_VAULT = 20, REQ_PWCSV = 21;
    Features feat;
    Autofill autofill;
    final Island island = new Island(this);
    final Extras extras = new Extras(this);
    final More more = new More(this);
    GoogleAccount account;
    static MainActivity instance;
    final Map<String, Boolean> mediaPlaying = new HashMap<>();
    final Map<String, String> mediaTitles = new HashMap<>();
    boolean mediaInBackground;
    private String privacyJs, mediaJs;
    private final int privacySeed = new java.util.Random().nextInt(1 << 30);
    static final int MAX_LIVE = 10;

    Store store;
    Shield shield;
    Ext ext;
    ExtRuntime extRt;
    Panels panels;
    final Assistant assistant = new Assistant(this);
    final Handler ui = new Handler(Looper.getMainLooper());
    Sync sync;
    Updater updater;

    FrameLayout root, overlay, chipLayer;
    final FrameLayout[] paneFrames = new FrameLayout[2];
    final String[] paneTab = new String[2];
    int focusPane = 0;
    View progress;

    // ---------------------------------------------------------------- page pictures for Safari's swipe back

    final java.util.Map<WebView, String> shownUrl = new java.util.WeakHashMap<>();
    /** The last few pages you left, as pictures (keyed by address), newest last. Small: about a dozen. */
    final java.util.LinkedHashMap<String, Bitmap> pageShots = new java.util.LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Bitmap> e) { return size() > 12; }
    };

    /** Set while Safari's swipe has its picture over the page: the screen then shows the picture, not the page. */
    long pageCoveredUntil;
    /** Offline pages waiting to reload themselves when the connection comes back. */
    final java.util.Map<WebView, android.net.ConnectivityManager.NetworkCallback> onlineWatch = new java.util.WeakHashMap<>();

    void snapshotPage(final WebView w, final String url) {
        if (w.getWidth() == 0 || w.getHeight() == 0 || !w.isShown()) return;
        // Straight from the screen (PixelCopy) when the page is plainly on it: drawing a WebView into a bitmap by hand
        // re-renders the page in software and made tapping a link hitch for a moment.
        if (overlays.isEmpty() && w.getTranslationX() == 0 && System.currentTimeMillis() > pageCoveredUntil) {
            try {
                int[] loc = new int[2];
                w.getLocationInWindow(loc);
                final Bitmap b = Bitmap.createBitmap(Math.max(1, w.getWidth() / 2), Math.max(1, w.getHeight() / 2), Bitmap.Config.RGB_565);
                android.view.PixelCopy.request(getWindow(), new android.graphics.Rect(loc[0], loc[1], loc[0] + w.getWidth(), loc[1] + w.getHeight()), b,
                        new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                            public void onPixelCopyFinished(int result) {
                                if (result == android.view.PixelCopy.SUCCESS && !Features.blank(b)) pageShots.put(url, b);
                                else drawPage(w, url);
                            }
                        }, ui);
                return;
            } catch (Throwable ignored) {}
        }
        drawPage(w, url);
    }

    private void drawPage(WebView w, String url) {
        if (w.getWidth() == 0 || w.getHeight() == 0) return;
        try {
            float sc = 0.5f;
            Bitmap b = Bitmap.createBitmap((int) (w.getWidth() * sc), (int) (w.getHeight() * sc), Bitmap.Config.RGB_565);
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            c.scale(sc, sc);
            c.translate(-w.getScrollX(), -w.getScrollY());
            w.draw(c);
            pageShots.put(url, b);
        } catch (Throwable ignored) {}
    }
    Styles.Progress progressDrawable;
    int progressLevel;
    private android.animation.ValueAnimator progressAnim;

    /** Moves the loading indicator to a level (0..10000) over a moment. */
    void animateProgress(int level, long ms, final Runnable done) {
        if (progressAnim != null) progressAnim.cancel();
        if (ms <= 0 || progressDrawable == null) {
            progressLevel = level;
            if (progressDrawable != null) progressDrawable.setLevel(level);
            if (done != null) done.run();
            return;
        }
        progressAnim = android.animation.ValueAnimator.ofInt(progressLevel, level);
        progressAnim.setDuration(Ui.d(ms));
        progressAnim.setInterpolator(Ui.iosEase());
        progressAnim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(android.animation.ValueAnimator a) { progressLevel = (Integer) a.getAnimatedValue(); if (progressDrawable != null) progressDrawable.setLevel(progressLevel); }
        });
        if (done != null) progressAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;
            public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
            public void onAnimationEnd(android.animation.Animator a) { if (!cancelled) done.run(); }
        });
        progressAnim.start();
    }

    final LinkedHashMap<String, WebView> webviews = new LinkedHashMap<>(16, 0.75f, true);
    final Map<String, int[]> stats = new HashMap<>();          // tabId -> {ads, trackers, popups}
    final Map<String, String> pageHosts = new HashMap<>();      // tabId -> host
    final Map<String, Bitmap> favicons = new HashMap<>();
    final Set<String> desktopTabs = new HashSet<>();
    final Set<String> unlocked = new HashSet<>();
    final List<View> overlays = new ArrayList<>();

    boolean wide, inPip;
    /** The screen size Tern last laid itself out for (dp), so a change that isn't a new size doesn't rebuild. */
    private int cfgW, cfgH, cfgDpi;
    Boolean tabletopManual;
    float hingeAngle = 180f;
    boolean hasHinge;
    View customView;
    WebChromeClient.CustomViewCallback customCb;
    ValueCallback<Uri[]> fileCb;
    PermissionRequest pendingPerm;
    GeolocationPermissions.Callback pendingGeo;
    String pendingGeoOrigin;
    int pendingUnlock = -1;
    boolean suppressLock;
    String zapTab;
    private boolean chromeQueued;
    private SensorManager sensors;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        installCrashHandler();
        Ui.init(this);
        instance = this;
        store = new Store(this);
        shield = Shield.shared(this);
        rejectGoogleConsent(store.cookieBanners);
        ext = new Ext(this);
        extRt = new ExtRuntime(this, ext);
        panels = new Panels(this);
        sync = new Sync(this);
        safariIdentity = safariWanted();
        updater = new Updater(this);
        feat = new Features(this);
        ui.postDelayed(new Runnable() { public void run() { feat.tidyThumbs(); } }, 8000);
        autofill = new Autofill(this);
        feat.clearOnStart();
        feat.launcherShortcuts();
        ui.postDelayed(new Runnable() { public void run() { if (!isFinishing()) panels.whatsNew(); } }, 2500);
        // (42) look up your favourite sites' addresses in the background, so they open faster
        ui.postDelayed(new Runnable() { public void run() { for (Store.Fav f : store.space().favs) panels.warm(f.url); } }, 4000);
        shield.setMine(store.myBlocked);
        if (store.space().locked) store.currentSpace = firstOpenSpace();
        Ui.apply(resolveDark());
        refreshPalette();

        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        for (int i = 0; i < 2; i++) {
            paneFrames[i] = new FrameLayout(this);
            paneFrames[i].setBackgroundColor(Ui.BG);
            paneFrames[i].setClipToOutline(true);
        }
        progress = new View(this);
        progress.setPivotX(0);
        overlay = new FrameLayout(this);
        chipLayer = new FrameLayout(this);
        setContentView(root);
        // (25) typing into a page: the toolbar steps aside so the page and keyboard get the room
        root.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            public void onGlobalLayout() {
                if (panels == null || Build.VERSION.SDK_INT < 30) return;
                android.view.WindowInsets wi = root.getRootWindowInsets();
                boolean ime = wi != null && wi.isVisible(android.view.WindowInsets.Type.ime());
                View f = getCurrentFocus();
                panels.setTypingInPage(ime && f instanceof WebView && !wide);
            }
        });
        paintWindow();

        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        Sensor hinge = Build.VERSION.SDK_INT >= 30 ? sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) : null;
        hasHinge = hinge != null;

        wide = isWideNow();
        cfgW = getResources().getConfiguration().screenWidthDp;
        cfgH = getResources().getConfiguration().screenHeightDp;
        cfgDpi = getResources().getConfiguration().densityDpi;
        Store.Space s = store.space();
        Store.Tab cur = s.current();
        paneTab[0] = cur.id;
        if (store.splitOn) paneTab[1] = otherTab(s, cur.id);
        layoutChrome();
        extRt.startAll();
        account = new GoogleAccount(this);
        if (account.signedIn()) ui.postDelayed(new Runnable() { public void run() { account.sync(false); } }, 4000);
        // Android re-sends the last link when Bastion is reopened from Recents; don't open it twice.
        boolean fromHistory = (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        if (b == null && !fromHistory) handleIntent(getIntent());
        setIntent(new Intent(this, MainActivity.class));
        ui.postDelayed(new Runnable() { public void run() { showCrashReport(); } }, 1200);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(new Intent(this, MainActivity.class));
        handleIntent(intent);
        ui.postDelayed(new Runnable() { public void run() { showCrashReport(); } }, 1200);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // links opening in Chrome? say why (at most every few days), with a one-tap fix
        ui.postDelayed(new Runnable() {
            public void run() {
                if (panels == null || panels.isDefaultBrowser()) return;
                android.content.SharedPreferences sp = getSharedPreferences("ui", 0);
                long last = sp.getLong("defaultNag", 0);
                if (System.currentTimeMillis() - last < 3L * 24 * 3600 * 1000) return;
                sp.edit().putLong("defaultNag", System.currentTimeMillis()).apply();
                panels.snackbar("Links from apps open in Chrome because Tern isn't your default browser", "Fix", new Runnable() { public void run() { panels.makeDefault(); } });
            }
        }, 1500);
        suppressLock = false;
        if (mediaInBackground) {
            mediaInBackground = false;
            stopService(new Intent(this, MediaService.class));
        }
        if (hasHinge && Build.VERSION.SDK_INT >= 30)
            sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE), SensorManager.SENSOR_DELAY_NORMAL);
        List<String> gone = store.autoArchive(dirtyTabs);
        if (!gone.isEmpty()) {
            for (String id : gone) destroyWebView(id);
            Store.Tab c = store.space().current();
            if (c == null) c = store.newTab(store.space(), Store.HOME);
            paneTab[0] = c.id;
            paneTab[1] = null;
            renderPanes();
        }
        activityResumed = true;
        applyShake();
        for (WebView w : webviews.values()) w.onResume();
        applyTabPriorities();
        more.tick(currentUrl(), true);
        more.applyNight();
        more.reopenDue();
        feat.applyFullscreen();
        refreshChrome();
        ui.postDelayed(new Runnable() { public void run() { if (sync != null && activityResumed) sync.auto(); } }, 1200);
        ui.postDelayed(new Runnable() { public void run() { if (updater != null && activityResumed && overlays.isEmpty()) updater.autoCheck(); } }, 4000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Store.Tab thumbTab = currentTab();
        if (thumbTab != null && overlays.isEmpty()) feat.captureThumb(thumbTab.id);
        activityResumed = false;
        more.tick(null, false);
        if (hasHinge) sensors.unregisterListener(this);
        if (shakeOn) { sensors.unregisterListener(this); shakeOn = false; }
        store.save();
        CookieManager.getInstance().flush();
        if (account != null) account.maybeSync();
        if (sync != null) sync.auto();
        String playingTab = playingTab();
        if (store.bgPlay && playingTab != null && !inPip) {
            // keep the page running and show a media notification
            Store.Tab t = store.findTab(playingTab);
            Intent i = new Intent(this, MediaService.class);
            i.putExtra("title", mediaTitles.get(playingTab));
            i.putExtra("site", t == null ? "" : Ui.host(t.url));
            try {
                startForegroundService(i);
                mediaInBackground = true;
                return;
            } catch (Exception ignored) {}
        }
        if (!inPip && customView == null) for (WebView w : webviews.values()) w.onPause();
    }

    String playingTab() {
        for (Map.Entry<String, Boolean> e : mediaPlaying.entrySet()) if (e.getValue() && webviews.containsKey(e.getKey())) return e.getKey();
        return null;
    }

    void pauseAllMedia() {
        for (WebView w : webviews.values()) w.evaluateJavascript("window.__bastionPauseAll&&window.__bastionPauseAll()", null);
        mediaPlaying.clear();
    }

    final class MediaBridge {
        final String tabId;
        MediaBridge(String id) { tabId = id; }

        @JavascriptInterface
        public void state(final boolean playing, final String title) {
            ui.post(new Runnable() {
                public void run() {
                    mediaPlaying.put(tabId, playing);
                    mediaTitles.put(tabId, title);
                    island.onMedia(tabId, playing);
                    refreshChrome(); // sidebar play/pause badges
                    if (playing && store.bgPlay && Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            && !getPreferences(MODE_PRIVATE).getBoolean("askedNotify", false)) {
                        getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotify", true).apply();
                        suppressLock = true;
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
                    }
                }
            });
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (suppressLock || inPip) return;
        unlocked.clear();
        if (store.space().locked) {
            store.currentSpace = firstOpenSpace();
            Store.Tab t = store.space().current();
            paneTab[0] = t.id;
            paneTab[1] = null;
            closeOverlays();
            layoutChrome();
        }
    }

    @Override
    protected void onDestroy() {
        if (instance == this) instance = null;
        if (mediaInBackground) stopService(new Intent(this, MediaService.class));
        for (WebView w : webviews.values()) w.destroy();
        webviews.clear();
        panels.shutdown();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (store.theme == 0 && resolveDark() != Ui.dark) { applyTheme(); return; }
        // Connecting a keyboard, a mouse or a car (or a night-mode change Tern ignores) doesn't change the screen:
        // rebuilding the toolbars then only threw away what you were typing in the address field.
        if (c.screenWidthDp == cfgW && c.screenHeightDp == cfgH && c.densityDpi == cfgDpi) return;
        cfgW = c.screenWidthDp;
        cfgH = c.screenHeightDp;
        cfgDpi = c.densityDpi;
        boolean w = isWideNow();
        boolean changed = w != wide || landscape != isLandscapeNow();
        // Folding or unfolding: keep every tab, scroll position and video alive and just re-flow the chrome.
        wide = w;
        layoutChrome();
        if (changed) foldTransition();
    }

    /**
     * iPhone Duo-style fold / unfold: the new layout blooms out of the old one, the page settling into place
     * from slightly smaller while the chrome around it fades up.
     */
    void foldTransition() {
        if (blurTarget == null || customView != null) return;
        final View v = blurTarget;
        v.animate().cancel();
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(v.getHeight() / 2f);
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.setAlpha(0.55f);
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Ui.d(560)).setInterpolator(Ui.spring()).start();
    }

    boolean landscape;

    boolean isLandscapeNow() {
        Configuration c = getResources().getConfiguration();
        return c.screenWidthDp > c.screenHeightDp * 1.15f;
    }

    /** iPhone Duo: in landscape the controls move to a slim column on the right, so the page keeps its full height. */
    boolean sideToolbar() { return landscape && !isTabletop() && !inPip && getSharedPreferences("ui", 0).getBoolean("sideToolbar", true); }

    @Override
    public void onPictureInPictureModeChanged(boolean pip, Configuration c) {
        super.onPictureInPictureModeChanged(pip, c);
        inPip = pip;
        layoutChrome();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (customView != null) enterPip();
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getKeyCode() == android.view.KeyEvent.KEYCODE_ESCAPE && e.getAction() == android.view.KeyEvent.ACTION_DOWN && popOverlay()) return true;
        if (feat != null && feat.onKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        if (customView != null) { if (customCb != null) customCb.onCustomViewHidden(); hideCustomView(); return; }
        if (zapTab != null) { panels.endZap(); return; }
        if (popOverlay()) return;
        WebView w = currentWebView();
        Store.Tab cur = currentTab();
        Opener o = cur == null ? null : openers.get(cur.id);
        if (o != null && w != null && w.copyBackForwardList().getCurrentIndex() <= o.base) { returnToApp(cur, o); return; }
        if (w != null && w.canGoBack()) { goBackSkippingRedirects(w); return; }
        if (backToOpenerTab()) return;
        leaveApp();
    }

    /** The tab the current one was opened from, when Back has no page left to go to in this tab; else null. */
    Store.Tab openerTab() {
        Store.Tab cur = currentTab();
        WebView w = currentWebView();
        if (cur == null || cur.pinned || dirtyTabs.contains(cur.id) || Store.HOME.equals(cur.url) || (w != null && w.canGoBack())) return null;
        Store.Tab from = store.findTab(openedBy.get(cur.id));
        Store.Space cs = store.spaceOf(cur);
        return from != null && from != cur && cs != null && cs.tabs.contains(from) ? from : null;
    }

    /** Safari / Chrome: Back on the first page of a tab you opened from a link closes it and returns to where you were (with Undo). */
    boolean backToOpenerTab() {
        Store.Tab cur = currentTab();
        if (cur == null || openerTab() == null) return false;
        closeTab(cur, false);
        return true;
    }

    /** The opener of the current tab, when going back now would return to the app that sent the link. */
    Opener returnOpener() {
        Store.Tab cur = currentTab();
        WebView w = currentWebView();
        Opener o = cur == null ? null : openers.get(cur.id);
        return o != null && w != null && w.copyBackForwardList().getCurrentIndex() <= o.base ? o : null;
    }

    /** The toolbar's Back: the page before, or (on the first page of a link from another app) back to that app, like the system Back. */
    void toolbarBack() {
        WebView w = currentWebView();
        Opener o = returnOpener();
        if (o != null) { returnToApp(currentTab(), o); return; }
        if (w != null && w.canGoBack()) goBackSmart(w);
        else backToOpenerTab();
    }

    private long lastBackAt;

    /** Nothing left to go back to: ask for a second swipe before Tern goes to the background. */
    void leaveApp() {
        if (getSharedPreferences("ui", 0).getBoolean("backTwice", true)) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastBackAt > 2000) {
                lastBackAt = now;
                panels.flash("Swipe back again to leave Tern");
                return;
            }
        }
        lastBackAt = 0;
        moveTaskToBack(true);
    }

    // ---------------------------------------------------------------- tabs opened by other apps

    /** A tab opened from a link in another app. Back on its first page returns to that app, like Chrome. */
    static final class Opener {
        String pkg, label;
        long at = System.currentTimeMillis();
        boolean touched;
        int base;
    }
    final java.util.HashMap<String, Opener> openers = new java.util.HashMap<>();

    String callerPackage(Intent i) {
        String pkg = null;
        try {
            Uri r = getReferrer();
            if (r != null && "android-app".equals(r.getScheme())) pkg = r.getHost();
        } catch (Exception ignored) {}
        if (pkg == null) {
            Object ex = i.getParcelableExtra(Intent.EXTRA_REFERRER);
            if (ex instanceof Uri && "android-app".equals(((Uri) ex).getScheme())) pkg = ((Uri) ex).getHost();
        }
        return pkg == null || pkg.equals(getPackageName()) ? null : pkg;
    }

    String appLabel(String pkg) {
        if (pkg == null) return null;
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return null; }
    }

    void returnToApp(Store.Tab t, Opener o) {
        openers.remove(t.id);
        closeTab(t, true);
        panels.hideSnackbar();
        // Bring the app that sent the link back to the front exactly as it was, the same way tapping its icon does.
        // Just sending Bastion to the background isn't enough: many phones then show the home screen instead.
        boolean back = false;
        if (o.pkg != null) {
            Intent l = getPackageManager().getLaunchIntentForPackage(o.pkg);
            if (l != null) {
                l.setPackage(null);
                l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                try {
                    startActivity(l);
                    overridePendingTransition(android.R.anim.slide_in_left, android.R.anim.slide_out_right);
                    back = true;
                } catch (Exception ignored) {}
            }
        }
        if (!back) moveTaskToBack(true);
    }

    static final java.util.regex.Pattern REDIRECTOR = java.util.regex.Pattern.compile(
            "^https?://((www\\.)?google\\.[a-z.]+/url\\?|l\\.facebook\\.com/|lm\\.facebook\\.com/|l\\.instagram\\.com/|t\\.co/|out\\.reddit\\.com/|click\\.redditmail\\.com/|"
                    + "l\\.messenger\\.com/|href\\.li/|www\\.youtube\\.com/redirect|lnkd\\.in/|linkedin\\.com/redir|safelinks\\.protection\\.outlook\\.com/|discord\\.com/ra/|steamcommunity\\.com/linkfilter)");

    /** Going back onto a page that just forwards you on again traps you, so jump over those pages. */
    final Gestures.PageNav pageNav = new Gestures.PageNav(this);

    /** Back from a swipe: skips redirect pages but never leaves Bastion. */
    // ---------------------------------------------------------------- Chrome-style actions on selected text

    @Override
    public void onActionModeStarted(final android.view.ActionMode mode) {
        super.onActionModeStarted(mode);
        final WebView w = currentWebView();
        if (w == null || !w.hasFocus() || mode.getType() != android.view.ActionMode.TYPE_FLOATING) return;
        android.view.Menu m = mode.getMenu();
        String[] names = {"Search", "Copy link to highlight", "Translate", "Save highlight", "Find on page", "Copy with link", "Listen", "Define", "Open as link"};
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            m.add(android.view.Menu.NONE, 0x7e00 + i, 1 + i, names[i]).setOnMenuItemClickListener(new android.view.MenuItem.OnMenuItemClickListener() {
                public boolean onMenuItemClick(android.view.MenuItem it) {
                    w.evaluateJavascript("(window.getSelection&&getSelection().toString())||''", new android.webkit.ValueCallback<String>() {
                        public void onReceiveValue(String v) {
                            String sel;
                            try { sel = new JSONArray("[" + v + "]").getString(0).trim(); } catch (Exception e) { sel = ""; }
                            if (sel.isEmpty()) return;
                            if (k == 0) openTab(toUrl(sel.length() > 200 ? sel.substring(0, 200) : sel), false);
                            else if (k == 1) { copy(Extras.highlightLink(w.getUrl() == null ? currentUrl() : w.getUrl(), sel)); toast("Link to highlight copied"); }
                            else if (k == 3) { Store.Tab ht = currentTab(); more.addHighlight(sel, w.getUrl() == null ? currentUrl() : w.getUrl(), ht == null ? "" : Ui.prettyName(ht.title, ht.url)); }
                            else if (k == 4) panels.findText(sel.length() > 80 ? sel.substring(0, 80) : sel);
                            else if (k == 6) panels.speakText(sel);
                            else if (k == 7) openTab("https://www.google.com/search?q=" + Uri.encode("define " + (sel.length() > 60 ? sel.substring(0, 60) : sel)), false);
                            else if (k == 8) { String u = toUrl(sel.replaceAll("\\s+", "")); if (looksLikeUrl(sel.replaceAll("\\s+", ""))) openTab(u, false); else panels.flash("That doesn't look like a web address"); }
                            else if (k == 5) {
                                // the quote, then where it came from
                                Store.Tab qt = currentTab();
                                String src = w.getUrl() == null ? currentUrl() : w.getUrl();
                                copy("“" + sel + "”\n— " + (qt == null ? Ui.host(src) : Ui.prettyName(qt.title, qt.url)) + "\n" + (Lens.enabled(MainActivity.this) ? Lens.clean(src) : src));
                                panels.flash("Quote copied with link");
                            }
                            else panels.peek("https://translate.google.com/?sl=auto&tl=" + java.util.Locale.getDefault().getLanguage() + "&op=translate&text=" + Uri.encode(sel));
                        }
                    });
                    mode.finish();
                    return true;
                }
            });
        }
        if (assistant.writingHelp()) {
            String[] ai = {"Ask Tern", "Rewrite"};
            for (int i = 0; i < ai.length; i++) {
                final boolean rewrite = i == 1;
                m.add(android.view.Menu.NONE, 0x7e10 + i, 10 + i, ai[i]).setOnMenuItemClickListener(new android.view.MenuItem.OnMenuItemClickListener() {
                    public boolean onMenuItemClick(android.view.MenuItem it) {
                        assistant.fromSelection(w, rewrite);
                        mode.finish();
                        return true;
                    }
                });
            }
        }
    }

    /** Runs Tern's page tools: restores typed text, and works out which smart buttons this page needs. */
    void pageTools(final WebView w, final boolean loaded) {
        if (w == null) return;
        if (loaded) {
            // a tab that was unloaded to save memory comes back where you left it
            for (java.util.Map.Entry<String, WebView> e : webviews.entrySet()) {
                if (e.getValue() != w) continue;
                final Integer y = savedScroll.remove(e.getKey());
                if (y != null && y > 0) w.postDelayed(new Runnable() { public void run() { w.scrollTo(0, y); } }, 250);
                break;
            }
        }
        {
            String u = w.getUrl();
            if (u != null && u.startsWith("http")) {
                w.evaluateJavascript(asset("lift.js") + "(" + (liftOn(u) ? pageCover() : 0) + ")", null);
                // stand-ins for blocked analytics, so sites' buttons don't break on a missing tracker
                if (loaded && store.shieldLevel > 0 && !store.shieldAllow.contains(Ui.host(u))) w.evaluateJavascript(asset("stubs.js"), null);
            }
        }
        final boolean loadedNow = loaded;
        if (w == null || w.getUrl() == null || !w.getUrl().startsWith("http")) { if (w == currentWebView()) panels.setSmart(null); return; }
        String js = asset("lens.js") + "\n;JSON.stringify({d:JSON.parse(__tern.detect()),r:" + (loaded ? "__tern.forms()" : "0") + "})";
        w.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            public void onReceiveValue(String v) {
                try {
                    JSONObject o = new JSONObject(new JSONArray("[" + v + "]").getString(0));
                    if (o.optInt("r") > 0 && w == currentWebView()) panels.flash("Restored what you typed");
                    if (w == currentWebView()) panels.setSmart(o.optJSONObject("d"));
                    // per-site "always open in Reader"
                    JSONObject st = store.siteIfAny(Ui.host(w.getUrl()));
                    if (loadedNow && w == currentWebView() && st != null && st.optBoolean("reader") && o.optJSONObject("d") != null && o.optJSONObject("d").optBoolean("article")) panels.openReader();
                } catch (Exception ignored) {}
            }
        });
    }

    void goBackSmart(WebView w) {
        int steps = backSteps(w);
        if (steps < 0) w.goBackOrForward(steps);
    }

    /** How far back "back" really goes (skipping redirect hops, so you don't bounce forward again); 0 if it can't. */
    int backSteps(WebView w) {
        android.webkit.WebBackForwardList h = w.copyBackForwardList();
        int i = h.getCurrentIndex() - 1;
        while (i > 0 && h.getItemAtIndex(i) != null && REDIRECTOR.matcher(h.getItemAtIndex(i).getUrl()).find()) i--;
        return i >= 0 ? i - h.getCurrentIndex() : 0;
    }

    /** Swipe the bar: change tab with a little slide so it's clear which way you went. */
    void swipeTab(int dir) {
        Store.Space s = store.space();
        if (s.tabs.size() < 2) { panels.flash("This is your only tab"); return; }
        quietSwitch = true;
        switchTabRelative(dir);
        quietSwitch = false;
        root.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        Store.Tab t = currentTab();
        panels.flash(t == null || Store.HOME.equals(t.url) ? "New tab" : Ui.prettyName(t.title, t.url));
        View pane = paneFrames[focusPane];
        pane.setTranslationX(dir * Ui.dp(Ui.rich() ? 90 : 40));
        pane.setAlpha(0.3f);
        pane.setScaleX(Ui.rich() ? 0.96f : 1f);
        pane.setScaleY(Ui.rich() ? 0.96f : 1f);
        pane.animate().translationX(0).alpha(1f).scaleX(1f).scaleY(1f).setDuration(Ui.d(420)).setInterpolator(Ui.spring()).start();
    }

    // ---------------------------------------------------------------- open links in installed apps

    static final java.util.regex.Pattern SEARCH_SITES = java.util.regex.Pattern.compile(
            "^(www\\.)?(google\\.[a-z.]+|bing\\.com|duckduckgo\\.com|ecosia\\.org|search\\.brave\\.com|startpage\\.com|search\\.yahoo\\.com|kagi\\.com|qwant\\.com)$");

    boolean openAppsEnabled() { return getSharedPreferences("ui", 0).getBoolean("openApps", true); }

    /** 0 = always open the app, 1 = ask, 2 = stay in Tern. */
    int appMode() { return !openAppsEnabled() ? 2 : getSharedPreferences("ui", 0).getBoolean("askApps", false) ? 1 : 0; }

    void refreshHome() { renderPanes(); }

    // ---------------------------------------------------------------- Zen view (Orion's Focus Mode)

    boolean zen;
    private View zenHandle;

    /** Just the page: the toolbar and the system bars slide away. Tap the little handle (or swipe up on it) to come back. */
    void setZen(boolean on) {
        if (on == zen) return;
        zen = on;
        View chrome = panels.liquidBarView();
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                if (on) { c.hide(android.view.WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
                else { c.show(android.view.WindowInsets.Type.navigationBars()); feat.applyFullscreen(); }
            }
        }
        if (chrome != null) {
            final View ch = chrome;
            if (on) ch.animate().alpha(0f).translationY(Ui.dp(40)).setDuration(Ui.d(240)).setInterpolator(Ui.iosEase()).withEndAction(new Runnable() { public void run() { if (zen) ch.setVisibility(View.GONE); } }).start();
            else { ch.setVisibility(View.VISIBLE); ch.animate().alpha(1f).translationY(0).setDuration(Ui.d(300)).setInterpolator(Ui.spring()).start(); }
        }
        if (on) {
            FrameLayout h = new FrameLayout(this);
            View pill = new View(this);
            pill.setBackground(Ui.round(Ui.dark ? 0x99FFFFFF : 0x66000000, 3));
            h.addView(pill, Ui.flp(Ui.dp(44), Ui.dp(5), Gravity.CENTER));
            h.setContentDescription("Leave Zen view");
            h.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { setZen(false); } });
            h.setOnTouchListener(new View.OnTouchListener() {
                float y0;
                public boolean onTouch(View v, android.view.MotionEvent e) {
                    if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) y0 = e.getRawY();
                    else if (e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE && y0 - e.getRawY() > Ui.dp(24)) { setZen(false); return true; }
                    return false;
                }
            });
            FrameLayout.LayoutParams lp = Ui.flp(Ui.dp(120), Ui.dp(28), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = Ui.dp(6);
            chipLayer.addView(h, lp);
            zenHandle = h;
            panels.flash("Zen view · tap the handle at the bottom to leave");
        } else if (zenHandle != null) { detach(zenHandle); zenHandle = null; }
    }

    // ---------------------------------------------------------------- shake to reopen a closed tab

    private boolean shakeOn;
    private long shakeFirst, shakeLast;
    private int shakeCount;

    void applyShake() {
        boolean want = activityResumed && getSharedPreferences("ui", 0).getBoolean("g_shake", true);
        if (want == shakeOn || sensors == null) return;
        Sensor acc = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (acc == null) return;
        if (want) sensors.registerListener(this, acc, SensorManager.SENSOR_DELAY_UI);
        else sensors.unregisterListener(this, acc);
        shakeOn = want;
    }

    private void onShake(SensorEvent e) {
        float x = e.values[0] / SensorManager.GRAVITY_EARTH, y = e.values[1] / SensorManager.GRAVITY_EARTH, z = e.values[2] / SensorManager.GRAVITY_EARTH;
        double g = Math.sqrt(x * x + y * y + z * z);
        long now = System.currentTimeMillis();
        if (g < 2.6) return;
        if (now - shakeFirst > 900) { shakeFirst = now; shakeCount = 0; }
        if (++shakeCount < 3 || now - shakeLast < 2500) return;   // a real shake, not a bump
        shakeLast = now;
        shakeCount = 0;
        if (store.archive.isEmpty() || store.space().isPrivate) return;
        final Store.Item it = store.archive.get(0);
        if (now - it.time > 30 * 60000L) return;
        getWindow().getDecorView().performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        panels.snackbar("Reopen " + Ui.prettyName(it.title, it.url) + "?", "Reopen", new Runnable() { public void run() { reopenClosedTab(); } });
    }

    // ---------------------------------------------------------------- two-finger tap, pinch for tabs

    Gestures.MultiTouch multiTouch(final WebView w) {
        return new Gestures.MultiTouch() {
            public boolean pinchAllowed() { return false; }   // the page's own pinch detector does this (one gesture, one overview)
            public void pinchIn() { if (!zen) feat.tabOverview(); }
            public void twoFingerTap(float x, float y) {
                if (!panels.gest("twoTap")) return;
                w.evaluateJavascript("(function(X,Y){var d=window.devicePixelRatio||1,v=window.visualViewport,s=v?v.scale:1,ox=v?v.offsetLeft:0,oy=v?v.offsetTop:0;"
                        + "var best=null,bd=1e9;for(var dx=-14;dx<=14;dx+=14)for(var dy=-14;dy<=14;dy+=14){var el=document.elementFromPoint(X/(d*s)+ox+dx,Y/(d*s)+oy+dy);"
                        + "var a=el&&el.closest?el.closest('a[href]'):null;if(a&&/^https?:/.test(a.href)){var k=Math.abs(dx)+Math.abs(dy);if(k<bd){bd=k;best=a.href;}}}return best||'';})(" + x + "," + y + ")",
                        new android.webkit.ValueCallback<String>() {
                            public void onReceiveValue(String v) {
                                if (v == null) return;
                                String u = v.replaceAll("^\"|\"$", "").replace("\\u0026", "&").replace("\\/", "/");
                                if (!u.startsWith("http")) return;
                                w.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
                                Store.Tab cur = currentTab();
                                Store.Tab nt = openTab(u, true);
                                if (cur != null && nt != null) openers.remove(nt.id);
                                refreshChrome();
                                panels.snackbar("Opened in a new tab", "Show", new Runnable() { public void run() { Store.Tab f = findOpen(u, null); if (f != null) selectTab(f); } });
                            }
                        });
            }
        };
    }

    java.util.Set<String> stayHosts() {
        return new java.util.HashSet<>(getSharedPreferences("ui", 0).getStringSet("stayHosts", new java.util.HashSet<String>()));
    }

    void setStay(String base, boolean stay) {
        java.util.Set<String> s = stayHosts();
        if (stay) s.add(base); else s.remove(base);
        getSharedPreferences("ui", 0).edit().putStringSet("stayHosts", s).apply();
    }

    /**
     * Hands a web link to the site's own app when one is installed (Amazon, Facebook, Reddit, YouTube…).
     * Android only allows this when a real, non-browser app claims the link, so ordinary sites stay here.
     */
    boolean tryOpenInApp(final Store.Tab t, final String url) {
        if (Build.VERSION.SDK_INT < 30 || !openAppsEnabled() || url == null || !url.startsWith("http")) return false;
        final String host = Ui.host(url);
        final String base = Shield.base(host);
        if (host.isEmpty() || SEARCH_SITES.matcher(host).find() || stayHosts().contains(base)) return false;
        Store.Space sp = t == null ? null : store.spaceOf(t);
        if (sp != null && sp.isPrivate) return false;               // private browsing stays private
        Opener o = t == null ? null : openers.get(t.id);
        if (o != null && !o.touched) return false;                   // the app just sent this link here: don't bounce it back
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER);
        String label = null, pkg = null;
        try {
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) {
                pkg = ri.activityInfo.packageName;
                label = ri.loadLabel(getPackageManager()).toString();
            }
        } catch (Exception ignored) {}
        if (pkg != null && (pkg.equals(getPackageName()) || (o != null && pkg.equals(o.pkg)))) return false;
        if (pkg != null && appMode() == 1) {   // Ask: keep loading here, offer the app
            final Intent fi = i;
            final String an = label == null || label.isEmpty() ? base : label;
            ui.post(new Runnable() {
                public void run() {
                    panels.snackbar("Open in the " + an + " app?", "Open", new Runnable() {
                        public void run() { try { suppressLock = true; startActivity(fi); } catch (Exception e) { toast("Couldn't open " + an); } }
                    });
                }
            });
            return false;
        }
        try {
            suppressLock = true;
            startActivity(i);
        } catch (android.content.ActivityNotFoundException e) {
            return false; // no app for this site, or several and none chosen: keep browsing here
        } catch (Exception e) {
            return false;
        }
        final String name = label == null || label.isEmpty() ? base : label;
        panels.snackbar("Opened in " + name, "Stay in Tern", new Runnable() {
            public void run() {
                setStay(base, true);
                Store.Tab tt = t != null && store.findTab(t.id) != null ? t : null;
                if (tt != null) load(tt, url); else openTab(url, false);
                toast(base + " will now open in Tern");
            }
        });
        return true;
    }

    void goBackSkippingRedirects(WebView w) {
        android.webkit.WebBackForwardList h = w.copyBackForwardList();
        int i = h.getCurrentIndex() - 1;
        while (i > 0 && h.getItemAtIndex(i) != null && REDIRECTOR.matcher(h.getItemAtIndex(i).getUrl()).find()) i--;
        if (i >= 0 && h.getItemAtIndex(i) != null && REDIRECTOR.matcher(h.getItemAtIndex(i).getUrl()).find()) {
            leaveApp(); // only redirect pages behind us: nothing real to go back to
            return;
        }
        w.goBackOrForward(i - h.getCurrentIndex());
    }

    // ---------------------------------------------------------------- theme

    boolean resolveDark() {
        if (store.theme == 1) return false;
        if (store.theme == 2) return true;
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    void paintWindow() {
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        getWindow().getDecorView().setBackgroundColor(Ui.BG);
        root.setBackgroundColor(Ui.BG);
        for (FrameLayout f : paneFrames) f.setBackgroundColor(Ui.BG);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(Ui.dark ? 0 : light, light);
            }
        } else {
            View d = getWindow().getDecorView();
            int f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            d.setSystemUiVisibility(Ui.dark ? d.getSystemUiVisibility() & ~f : d.getSystemUiVisibility() | f);
        }
    }

    /** Switches between light and AMOLED dark. Open pages are re-created so sites pick up the new colour scheme. */
    void applyTheme() {
        boolean d = resolveDark();
        Ui.apply(d);
        refreshPalette();
        paintWindow();
        closeOverlays();
        for (String id : new ArrayList<>(webviews.keySet())) {
            WebView w = webviews.get(id);
            Store.Tab t = store.findTab(id);
            if (t != null && w != null && w.getUrl() != null && !w.getUrl().startsWith("about:")) t.url = w.getUrl();
            sleepWebView(id);   // rebuilt in the new theme, with its back history
        }
        layoutChrome();
    }

    // ---------------------------------------------------------------- crash reports

    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        if (prev instanceof CrashHandler) return;
        Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(prev));
    }

    static void writeCrash(android.content.Context c, Thread t, Throwable e) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            String info = "Tern " + c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName + " on " + Build.MANUFACTURER + " " + Build.MODEL
                    + " (Android " + Build.VERSION.RELEASE + ", WebView " + (WebView.getCurrentWebViewPackage() == null ? "?" : WebView.getCurrentWebViewPackage().versionName) + ")\n"
                    + "Thread: " + (t == null ? "main" : t.getName()) + "\n\n" + sw;
            java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(c.getFilesDir(), "crash.txt"));
            o.write(info.getBytes("UTF-8"));
            o.close();
        } catch (Throwable ignored) {}
    }

    final class CrashHandler implements Thread.UncaughtExceptionHandler {
        final Thread.UncaughtExceptionHandler prev;
        CrashHandler(Thread.UncaughtExceptionHandler p) { prev = p; }

        public void uncaughtException(Thread t, Throwable e) {
            writeCrash(MainActivity.this, t, e);
            if (prev != null) prev.uncaughtException(t, e);
        }
    }

    /** After a crash, offer the report so it can be sent for fixing. */
    void showCrashReport() {
        final java.io.File f = new java.io.File(getFilesDir(), "crash.txt");
        if (!f.exists()) return;
        try {
            final String report = new String(Ext.readAll(new java.io.FileInputStream(f)), "UTF-8");
            f.delete();
            new AlertDialog.Builder(this, Ui.dialogTheme())
                    .setTitle("Tern closed unexpectedly")
                    .setMessage("A crash report was saved. Sharing it helps get this fixed.\n\n" + (report.length() > 600 ? report.substring(0, 600) + "…" : report))
                    .setPositiveButton("Share report", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) {
                            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report).putExtra(Intent.EXTRA_SUBJECT, "Tern crash report");
                            suppressLock = true;
                            startActivity(Intent.createChooser(i, "Share crash report"));
                        }
                    })
                    .setNeutralButton("Copy", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) { copy(report); toast("Crash report copied"); }
                    })
                    .setNegativeButton("Dismiss", null).show();
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- fold posture

    boolean isWideNow() {
        return getResources().getConfiguration().screenWidthDp >= 600;
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) { onShake(e); return; }
        float a = e.values[0];
        boolean before = isTabletop();
        hingeAngle = a;
        if (a > 165) tabletopManual = null;
        if (before != isTabletop()) {
            layoutChrome();
            if (isTabletop()) ui.postDelayed(new Runnable() { public void run() { panels.flash("Flex mode · bottom half is a touchpad"); } }, 350);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor s, int a) {}

    private boolean wasHalfOpen;

    /**
     * Half-open (Flex mode). Entering and leaving use slightly different angles, so holding the hinge near the edge
     * doesn't flip the whole layout back and forth.
     */
    boolean halfOpen() {
        if (!hasHinge) return false;
        boolean now = wasHalfOpen ? hingeAngle > 28 && hingeAngle < 158 : hingeAngle > 35 && hingeAngle < 150;
        wasHalfOpen = now;
        return now;
    }

    /** True when the fold line runs horizontally across the screen (laptop-style posture). */
    boolean horizontalFold() {
        Configuration c = getResources().getConfiguration();
        float w = c.screenWidthDp, h = c.screenHeightDp;
        float ratio = Math.max(w, h) / Math.max(1f, Math.min(w, h));
        boolean portrait = h >= w;
        return ratio > 1.8f ? portrait : !portrait;
    }

    boolean isTabletop() {
        if (inPip) return false;
        if (tabletopManual != null) return tabletopManual;
        if (!getSharedPreferences("ui", 0).getBoolean("flexAuto", true)) return false;
        return halfOpen() && horizontalFold();
    }

    // ---------------------------------------------------------------- layout

    boolean splitActive() {
        if (!wide || !store.splitOn || paneTab[1] == null || isTabletop()) return false;
        Store.Space s = store.space();
        boolean a = false, b = false;
        for (Store.Tab t : s.tabs) { if (t.id.equals(paneTab[0])) a = true; if (t.id.equals(paneTab[1])) b = true; }
        return a && b && !paneTab[0].equals(paneTab[1]);
    }

    /** Docked sidebar width, kept between 200dp and 45% of the screen. */
    boolean activityResumed;
    View sideView;
    private boolean sideAnimating;

    /** Hide or show the docked sidebar on large screens, with a quick slide. */
    void toggleSidebar() {
        if (!wide || isTabletop() || sideAnimating) { if (!wide) panels.openDrawer(); return; }
        final int full = sidebarWidthPx();
        if (store.sidebarDocked && sideView != null) {
            final View side = sideView;
            sideAnimating = true;
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(1f, 0f);
            va.setDuration(Ui.d(380));
            va.setInterpolator(Ui.iosEase());
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator x) {
                    float f = (Float) x.getAnimatedValue();
                    side.getLayoutParams().width = Math.max(1, (int) (full * f));
                    side.setAlpha(f);
                    side.requestLayout();
                }
            });
            va.addListener(new android.animation.AnimatorListenerAdapter() {
                public void onAnimationEnd(android.animation.Animator x) {
                    sideAnimating = false;
                    store.sidebarDocked = false;
                    layoutChrome();
                }
            });
            va.start();
        } else {
            store.sidebarDocked = true;
            layoutChrome();
            final View side = sideView;
            if (side == null) return;
            sideAnimating = true;
            side.getLayoutParams().width = 1;
            side.setAlpha(0f);
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(Ui.d(420));
            va.setInterpolator(Ui.iosEase());
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator x) {
                    float f = (Float) x.getAnimatedValue();
                    side.getLayoutParams().width = Math.max(1, (int) (full * f));
                    side.setAlpha(f);
                    side.requestLayout();
                }
            });
            va.addListener(new android.animation.AnimatorListenerAdapter() {
                public void onAnimationEnd(android.animation.Animator x) { sideAnimating = false; }
            });
            va.start();
        }
    }

    // ---------------------------------------------------------------- speed: only the visible tabs get the CPU

    /** Visible tabs run at full priority and pre-render; hidden tabs are paused (unless playing media). */
    void applyTabPriorities() {
        java.util.Set<String> visible = new java.util.HashSet<>();
        visible.add(paneTab[0]);
        if (splitActive() && paneTab[1] != null) visible.add(paneTab[1]);
        boolean fg = activityResumed;
        for (Map.Entry<String, WebView> e : webviews.entrySet()) {
            WebView w = e.getValue();
            boolean on = visible.contains(e.getKey());
            boolean keep = on || Boolean.TRUE.equals(mediaPlaying.get(e.getKey()));
            try {
                if (on) {
                    w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
                    w.getSettings().setOffscreenPreRaster(true);
                } else {
                    w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true);
                    w.getSettings().setOffscreenPreRaster(false);
                }
                if (keep && fg) w.onResume(); else if (!keep) w.onPause();
            } catch (Throwable ignored) {}
        }
    }

    int sidebarWidthPx() {
        if (panels != null && panels.railMode()) return Ui.dp(64);
        int max = (int) (getResources().getDisplayMetrics().widthPixels * 0.45f);
        return Math.max(Ui.dp(200), Math.min(max, Ui.dp(store.sidebarWidth)));
    }

    private int dynAccent;

    /** Material You: Tern's accent comes from your wallpaper (Android 12+), unless you choose Space colours. */
    boolean materialYou() { return Build.VERSION.SDK_INT >= 31 && getSharedPreferences("ui", 0).getBoolean("materialYou", true); }

    void refreshPalette() {
        dynAccent = 0;
        if (materialYou() || (Ui.style == Ui.MATERIAL && styleAccentOn())) {
            try { dynAccent = getColor(Ui.dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600); } catch (Exception ignored) {}
        }
        Ui.dynamic = dynAccent != 0;
        Ui.applyTonal(accent());
    }

    int accent() {
        if (styleAccentOn()) return Ui.style == Ui.MATERIAL && dynAccent != 0 ? dynAccent : Ui.styleAccent();
        return dynAccent != 0 ? dynAccent : Ui.accent(store.space().color);
    }

    /** "Colours: Style" — the accent comes from the UI style (iOS blue, One UI blue, Nothing red…). */
    boolean styleAccentOn() { return getSharedPreferences("ui", 0).getBoolean("styleAccent", false); }

    int dynAccentOrZero() {
        if (Build.VERSION.SDK_INT < 31) return 0;
        try { return getColor(Ui.dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600); } catch (Exception e) { return 0; }
    }

    /** Switches the whole app to another UI style, then reopens Settings on Appearance. */
    void applyStyle(int k) {
        android.content.SharedPreferences.Editor e = getSharedPreferences("ui", 0).edit().putInt("uiStyle", k);
        // each style brings its own toolbar (Samsung Internet's, Chrome's, Edge's…) unless you've arranged yours
        if (!getSharedPreferences("ui", 0).getBoolean("bar_custom", false)) e.remove("bar_folded").remove("bar_unfolded");
        // each style brings its own colours: Material You follows your wallpaper, the others their own accent
        if (k == Ui.MATERIAL) e.putBoolean("styleAccent", true).putBoolean("materialYou", Build.VERSION.SDK_INT >= 31);
        else if (k != Ui.IOS) e.putBoolean("styleAccent", true);
        e.apply();
        Ui.loadLook(this);
        Ui.apply(Ui.dark);
        applySafariIdentity();
        refreshPalette();
        paintWindow();
        closeOverlays();
        layoutChrome();
        panels.settingsPage();
        panels.flash(Ui.STYLES[k] + " style");
    }

    /** Rebuilds the browser chrome for the current posture: phone, unfolded, tabletop or picture-in-picture. */
    void layoutChrome() {
        if (zen) setZen(false);   // a new layout (rotation, folding) brings the toolbar back
        applyPrivacyWindow();
        Ui.applyTonal(accent()); // surfaces follow the current colour (wallpaper or Space)
        for (FrameLayout f : paneFrames) detach(f);
        detach(progress);
        detach(overlay);
        detach(chipLayer);
        detach(customView);
        detach(extRt.host);
        root.removeAllViews();
        root.addView(extRt.host, new FrameLayout.LayoutParams(1, 1));

        if (inPip) {
            root.addView(paneFrames[splitActive() ? focusPane : 0], new FrameLayout.LayoutParams(-1, -1));
            renderPanes();
            attachCustomView();
            return;
        }

        LinearLayout mainRow = Ui.row(this);
        mainRow.setGravity(Gravity.TOP);
        root.addView(mainRow, new FrameLayout.LayoutParams(-1, -1));
        blurTarget = mainRow;
        // unfolded: the chrome around the page is Safari's calm grey, so there's no black gap beside the sidebar
        if (wide) root.setBackgroundColor(Panels.safariBgColor()); else root.setBackgroundColor(Ui.BG);

        boolean tabletop = isTabletop();
        landscape = isLandscapeNow();
        final boolean sideBar = sideToolbar();
        sideView = null;
        if (wide && store.sidebarDocked && !tabletop) {
            View side = panels.sidebar(true);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(sidebarWidthPx(), -1);
            sl.setMargins(Ui.dp(4), Ui.dp(4), 0, Ui.dp(4));
            mainRow.addView(side, sl);
            sideView = side;
        }

        LinearLayout content = Ui.col(this);
        mainRow.addView(content, new LinearLayout.LayoutParams(0, -1, 1f));

        final boolean barBottom = wideBarBottom();
        if (wide && !tabletop && !barBottom && !sideBar) content.addView(panels.topBar(), Ui.margins(Ui.lp(-1, Ui.dp(52)), 8, 8, 8, 2));

        FrameLayout progressHolder = new FrameLayout(this);
        // each style's own loading indicator; the wavy and dotted ones are taller and float over the page's top edge
        progressHolder.setClipChildren(false);
        content.setClipChildren(false);
        progressHolder.setOutlineProvider(null);
        progressHolder.setTranslationZ(Ui.dp(1));
        detach(progress);
        progress.setScaleX(1f);
        progress.setBackground(progressDrawable = new Styles.Progress(accent()));
        progressDrawable.setLevel(progressLevel);
        progressHolder.addView(progress, new FrameLayout.LayoutParams(-1, Styles.progressHeight()));
        content.addView(progressHolder, Ui.lp(-1, Ui.dp(2)));

        LinearLayout panes = Ui.row(this);
        panesRow = panes;
        panes.setGravity(Gravity.FILL);
        boolean split = splitActive();
        // unfolded with the bar at the bottom: the page can run behind the floating bar (Pages show behind the bar)
        final boolean floatBar = wide && !tabletop && barBottom && pagesUnderBar() && !sideBar;
        if (wide && !tabletop) panes.setPadding(Ui.dp(8), Ui.dp(sideBar ? 8 : barBottom ? 8 : 4), Ui.dp(sideBar ? 4 : 8), floatBar || sideBar ? (sideBar ? Ui.dp(8) : 0) : Ui.dp(barBottom ? 4 : 8));
        float r = Math.max(0.2f, Math.min(0.8f, store.splitRatio));
        panes.addView(paneFrames[0], new LinearLayout.LayoutParams(0, -1, split ? r : 1f));
        if (split) {
            panes.addView(panels.splitHandle(panes), new LinearLayout.LayoutParams(Ui.dp(16), -1));
            panes.addView(paneFrames[1], new LinearLayout.LayoutParams(0, -1, 1f - r));
        }
        FrameLayout paneHost = new FrameLayout(this);
        paneHost.addView(panes, new FrameLayout.LayoutParams(-1, -1));
        paneHost.addView(chipLayer, new FrameLayout.LayoutParams(-1, -1));

        if (tabletop) {
            // top half: the page; bottom half: controls, split along the hinge
            content.addView(paneHost, new LinearLayout.LayoutParams(-1, 0, 1f));
            View hinge = new View(this);
            hinge.setBackgroundColor(Ui.SURFACE);
            content.addView(hinge, Ui.lp(-1, Ui.dp(12)));
            content.addView(panels.tabletopControls(), new LinearLayout.LayoutParams(-1, 0, 1f));
        } else {
            content.addView(paneHost, new LinearLayout.LayoutParams(-1, 0, 1f));
            // unfolded: the toolbar sits at the bottom, within thumb reach (or at the top, in Settings → Layout)
            if (sideBar) {
                // controls in a column on the right (iPhone Duo landscape)
                mainRow.addView(panels.sideToolbar(), Ui.margins(new LinearLayout.LayoutParams(Ui.dp(60), -1), 0, 6, 6, 6));
            } else if (floatBar) {
                FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(-1, Ui.dp(52), Gravity.BOTTOM);
                fl.setMargins(Ui.dp(20), 0, Ui.dp(20), Ui.dp(12));
                paneHost.addView(panels.topBar(), fl);
            } else if (wide && barBottom) content.addView(panels.topBar(), Ui.margins(Ui.lp(-1, Ui.dp(52)), 8, 2, 8, 8));
            if (!wide && !sideBar) {
                // the glass bar floats over the page
                FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-1, Ui.dp(76), Gravity.BOTTOM);
                bl.setMargins(Ui.dp(12), 0, Ui.dp(12), Ui.dp(10));
                paneHost.addView(panels.bottomBar(), bl);
            }
        }

        for (int i = 0; i < 2; i++) {
            boolean show = i == 0 || split;
            paneFrames[i].setBackground(show && split ? Ui.roundStroke(Ui.BG, 16, i == focusPane ? accent() : Ui.LINE, 2)
                    : (wide && !tabletop ? Ui.round(Ui.BG, 16) : null));
            int p = show && split ? Ui.dp(2) : 0;
            paneFrames[i].setPadding(p, p, p, p);
        }

        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        more.applyNight();
        updatePageInset();
        renderPanes();
        attachCustomView();
        refreshChrome();
    }

    private String consentJs;
    private final Map<String, String> assetCache = new HashMap<>();

    String asset(String name) {
        String s = assetCache.get(name);
        if (s == null) {
            try { s = new String(Ext.readAll(getAssets().open(name)), "UTF-8"); } catch (Exception e) { s = ""; }
            assetCache.put(name, s);
        }
        return s;
    }

    /** Pre-answers YouTube's and Google's cookie wall with "Reject all" (unless you've already made a choice there). */
    static void rejectGoogleConsent(boolean on) {
        if (!on) return;
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            String[] sites = {"youtube.com", "google.com", "google.co.uk", "google.it", "google.de", "google.fr", "google.es", "google.nl", "google.ie"};
            for (String d : sites) {
                String u = "https://www." + d;
                String have = cm.getCookie(u);
                if (have != null && have.contains("SOCS=")) continue;
                cm.setCookie(u, "SOCS=CAI; Domain=." + d + "; Path=/; Max-Age=34560000; Secure; SameSite=Lax");
            }
            cm.flush();
        } catch (Throwable ignored) {}
    }

    String consentJs() {
        if (consentJs == null) {
            try { consentJs = new String(Ext.readAll(getAssets().open("consent.js")), "UTF-8"); } catch (Exception e) { consentJs = ""; }
        }
        return consentJs;
    }

    // ---------------------------------------------------------------- site icons (home shortcuts, sidebar, tabs)

    interface IconReady { void ready(Bitmap b); }
    private final java.util.Set<String> iconMisses = new java.util.HashSet<>();
    private final Map<String, java.util.List<IconReady>> iconWaiting = new HashMap<>();
    private final java.util.concurrent.ExecutorService iconPool = java.util.concurrent.Executors.newFixedThreadPool(3);

    private java.io.File iconFile(String host) {
        java.io.File d = new java.io.File(getFilesDir(), "icons");
        d.mkdirs();
        return new java.io.File(d, host.replaceAll("[^a-zA-Z0-9.-]", "_") + ".png");
    }

    /** A site's icon from memory or the on-disk cache. */
    Bitmap iconFor(String host) {
        Bitmap b = favicons.get(host);
        if (b != null) return b;
        java.io.File f = iconFile(host);
        if (f.exists()) {
            b = android.graphics.BitmapFactory.decodeFile(f.getPath());
            if (b != null) { favicons.put(host, b); return b; }
        }
        return null;
    }

    void saveIcon(final String host, final Bitmap b) {
        if (host == null || host.isEmpty() || b == null) return;
        iconPool.execute(new Runnable() {
            public void run() {
                try {
                    java.io.File f = iconFile(host);
                    Bitmap old = f.exists() ? android.graphics.BitmapFactory.decodeFile(f.getPath()) : null;
                    if (old != null && old.getWidth() >= b.getWidth()) return; // keep the sharper one
                    java.io.FileOutputStream o = new java.io.FileOutputStream(f);
                    b.compress(Bitmap.CompressFormat.PNG, 100, o);
                    o.close();
                } catch (Exception ignored) {}
            }
        });
    }

    /** Downloads a site's icon (apple-touch-icon, then favicon.ico) straight from the site, once. */
    void fetchIcon(final String host, IconReady cb) {
        if (iconMisses.contains(host)) return;
        java.util.List<IconReady> w = iconWaiting.get(host);
        if (w != null) { w.add(cb); return; }
        w = new java.util.ArrayList<>();
        w.add(cb);
        iconWaiting.put(host, w);
        iconPool.execute(new Runnable() {
            public void run() {
                Bitmap got = null;
                String[] paths = {"/apple-touch-icon.png", "/apple-touch-icon-precomposed.png", "/favicon.ico"};
                for (String p : paths) {
                    got = download("https://" + host + p);
                    if (got == null && !host.startsWith("www.")) got = download("https://www." + host + p);
                    if (got != null) break;
                }
                final Bitmap res = got;
                if (res != null) saveIcon(host, res);
                ui.post(new Runnable() {
                    public void run() {
                        java.util.List<IconReady> l = iconWaiting.remove(host);
                        if (res == null) { iconMisses.add(host); return; }
                        favicons.put(host, res);
                        if (l != null) for (IconReady r : l) r.ready(res);
                    }
                });
            }
        });
    }

    private static Bitmap download(String u) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36");
            if (c.getResponseCode() != 200) return null;
            String type = c.getContentType();
            if (type != null && type.startsWith("text/")) return null;
            byte[] data = Ext.readAll(c.getInputStream());
            if (data.length > 512 * 1024) return null;
            Bitmap b = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length);
            return b != null && b.getWidth() >= 16 ? b : null;
        } catch (Throwable e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Where the toolbar goes when the phone is unfolded. Bottom by default. */
    boolean wideBarBottom() { return getSharedPreferences("ui", 0).getBoolean("wideBarBottom", true); }

    LinearLayout panesRow;

    /** Pages under the floating bar lose their own bottom menus (YouTube's Home / You…), so pages end above the bar. */
    boolean pagesUnderBar() { return getSharedPreferences("ui", 0).getBoolean("underBar", true); }

    void updatePageInset() {
        if (panesRow == null) return;
        // the small capsule floats over the page (no black strip behind it)
        int pad = wide || isTabletop() || sideToolbar() || pagesUnderBar() || panels.barCollapsed ? 0 : Ui.dp(80);
        liftPages();
        if (wide && !isTabletop()) return; // large screens manage their own padding
        if (panesRow.getPaddingBottom() != pad) panesRow.setPadding(panesRow.getPaddingLeft(), panesRow.getPaddingTop(), panesRow.getPaddingRight(), pad);
    }

    /** How much of the bottom of the page the floating toolbar covers (CSS pixels; 0 when it covers nothing). */
    int pageCover() {
        if (isTabletop() || sideToolbar() || panels == null) return 0;
        if (wide) return wideBarBottom() && pagesUnderBar() ? 70 : 0;
        if (!pagesUnderBar()) return panels.barCollapsed ? 48 : 0;
        return panels.barCollapsed ? 48 : 76;
    }

    private int lastCover = -1;

    /** Saves an image from a page to Pictures/Tern and opens the share sheet for it. */
    void shareImage(final String imgUrl) {
        final String cookie = CookieManager.getInstance().getCookie(imgUrl);
        panels.flash("Getting the image…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(imgUrl).openConnection();
                    if (cookie != null) c.setRequestProperty("Cookie", cookie);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    String type = c.getContentType() == null ? "image/jpeg" : c.getContentType().split(";")[0];
                    byte[] data = Ext.readAll(c.getInputStream());
                    String ext = type.contains("png") ? ".png" : type.contains("webp") ? ".webp" : type.contains("gif") ? ".gif" : ".jpg";
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "Tern image " + System.currentTimeMillis() + ext);
                    cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, type);
                    if (Build.VERSION.SDK_INT >= 29) cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Tern");
                    final Uri u = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    java.io.OutputStream os = getContentResolver().openOutputStream(u);
                    os.write(data);
                    os.close();
                    final String ft = type;
                    ui.post(new Runnable() {
                        public void run() {
                            suppressLock = true;
                            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(ft).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share image"));
                        }
                    });
                } catch (Throwable e) {
                    ui.post(new Runnable() { public void run() { panels.flash("Couldn't get that image"); } });
                }
            }
        }, "share-image").start();
    }

    /** Shares a picture of what's on screen in the current tab. */
    void shareScreenshot() {
        WebView w = currentWebView();
        if (w == null || w.getWidth() == 0) return;
        try {
            Bitmap b = Bitmap.createBitmap(w.getWidth(), w.getHeight(), Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            c.translate(-w.getScrollX(), -w.getScrollY());
            w.draw(c);
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "Tern " + new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.UK).format(new java.util.Date()) + ".png");
            cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= 29) cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Tern");
            Uri u = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (u == null) throw new Exception();
            java.io.OutputStream os = getContentResolver().openOutputStream(u);
            b.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.close();
            b.recycle();
            suppressLock = true;
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share screenshot"));
            panels.flash("Also saved to Pictures/Tern");
        } catch (Throwable e) { toast("Couldn't take a screenshot"); }
    }

    /** Opens the page in another browser (for the rare site that won't work here). */
    void openElsewhere(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
            java.util.List<android.content.pm.ResolveInfo> all = getPackageManager().queryIntentActivities(i, 0);
            java.util.List<Intent> others = new java.util.ArrayList<>();
            for (android.content.pm.ResolveInfo ri : all) if (!ri.activityInfo.packageName.equals(getPackageName())) others.add(new Intent(i).setPackage(ri.activityInfo.packageName));
            if (others.isEmpty()) { toast("No other browser installed"); return; }
            suppressLock = true;
            Intent chooser = Intent.createChooser(others.remove(0), "Open in");
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, others.toArray(new android.os.Parcelable[0]));
            startActivity(chooser);
        } catch (Exception e) { toast("Couldn't open another browser"); }
    }

    private final java.util.Set<String> confirmedRisky = new java.util.HashSet<>();

    final java.util.Map<String, String> openedBy = new java.util.HashMap<>();   // tab → the tab it was opened from
    String previousTab;                                                          // for double-tapping the tabs button
    final java.util.Map<String, Integer> savedScroll = new java.util.HashMap<>();

    boolean isOnline() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) { return true; }
    }

    /** Double-tapping the tabs button while the overview is opening: close it again. */
    void removeTopOverlayIfOverview() {
        if (!overlays.isEmpty()) { View top = overlays.get(overlays.size() - 1); if (top instanceof LinearLayout && "overview".equals(top.getTag())) removeOverlayNow(top); }
    }

    /** (12) Jump back to the tab you were on before this one. */
    void previousTab() {
        Store.Tab p = previousTab == null ? null : store.findTab(previousTab);
        if (p == null || p == currentTab()) { panels.flash("No previous tab"); return; }
        selectTab(p);
    }

    final java.util.Set<String> mutedTabs = new java.util.HashSet<>();

    /** Silences (or un-silences) everything playing in a tab. */
    void setMuted(Store.Tab t, boolean mute) {
        if (mute) mutedTabs.add(t.id); else mutedTabs.remove(t.id);
        WebView w = webviews.get(t.id);
        if (w != null) w.evaluateJavascript("(function(m){window.__ternMuted=m;document.querySelectorAll('video,audio').forEach(function(e){e.muted=m});"
                + "if(!window.__ternMuteObs){window.__ternMuteObs=new MutationObserver(function(){if(window.__ternMuted)document.querySelectorAll('video,audio').forEach(function(e){e.muted=true})});"
                + "window.__ternMuteObs.observe(document.documentElement,{childList:true,subtree:true})}})(" + mute + ")", null);
        panels.flash(mute ? "Tab muted" : "Tab unmuted");
        refreshChrome();
    }

    /** The name of an installed (non-browser) app that opens this link, or null. */
    String appNameFor(String url) {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            java.util.Set<String> browsers = new java.util.HashSet<>();
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")), 0)) browsers.add(ri.activityInfo.packageName);
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE), 0)) {
                String pkg = ri.activityInfo.packageName;
                if (browsers.contains(pkg) || pkg.equals(getPackageName())) continue;
                return String.valueOf(ri.loadLabel(pm));
            }
        } catch (Exception ignored) {}
        return null;
    }

    void openInApp(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 30) i.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER);
            startActivity(i);
        } catch (Exception e) { toast("No app can open this link"); }
    }

    private String oneShotHost;

    /** Shield off for this host until you go to another site (Reload without Shield). */
    void oneShotAllow(String host) {
        if (store.shieldAllow.contains(host)) return;
        store.shieldAllow.add(host);
        oneShotHost = host;
        panels.flash("Shield off for this load");
    }

    boolean liftOn(String url) {
        JSONObject st = store.siteIfAny(Ui.host(url));
        return st == null || st.optBoolean("lift", true);
    }

    // a page loaded again and again in a short time is probably not working: offer the fixes (once per site)
    private String reloadUrl;
    private long reloadAt;
    private int reloadCount;
    private final java.util.Set<String> fixOffered = new java.util.HashSet<>();

    void noteLoad(Store.Tab t, String url) {
        if (url == null || !url.startsWith("http") || t != currentTab()) return;
        long now = System.currentTimeMillis();
        if (url.equals(reloadUrl) && now - reloadAt < 45000) reloadCount++; else reloadCount = 0;
        reloadUrl = url;
        reloadAt = now;
        final String host = Ui.host(url);
        if (reloadCount >= 2 && fixOffered.add(host)) {
            ui.postDelayed(new Runnable() {
                public void run() { panels.snackbar(host + " not working?", "Fix", new Runnable() { public void run() { panels.fixSite(); } }); }
            }, 1200);
        }
    }

    /** Moves sites' own bottom buttons and bars up above Tern's floating toolbar, so they can be tapped. */
    void liftPages() {
        int h = pageCover();
        for (int p = 0; p < 2; p++) {
            WebView w = paneTab[p] == null ? null : webviews.get(paneTab[p]);
            if (w == null) continue;
            String u = w.getUrl();
            if (u == null || !u.startsWith("http")) continue;
            w.evaluateJavascript(asset("lift.js") + "(" + (liftOn(u) ? h : 0) + ")", null);
        }
        lastCover = h;
    }

    /** Keeps fullscreen video on screen through rotations, folds and picture-in-picture. */
    void attachCustomView() {
        if (customView == null) return;
        detach(customView);
        if (isTabletop() && !inPip) {
            paneFrames[focusPane].addView(customView, new FrameLayout.LayoutParams(-1, -1));
            immersive(false);
        } else {
            root.addView(customView, new FrameLayout.LayoutParams(-1, -1));
            immersive(true);
        }
    }

    static void detach(View v) {
        if (v != null && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
    }

    /** Puts the right tab content (web page or native home) into each visible pane. */
    void renderPanes() {
        Store.Space s = store.space();
        Store.Tab cur = s.current();
        if (cur == null) cur = store.newTab(s, Store.HOME);
        boolean split = splitActive();
        if (!split) { paneTab[0] = cur.id; focusPane = 0; }
        for (int i = 0; i < 2; i++) {
            FrameLayout f = paneFrames[i];
            if (i == 1 && !split) { f.removeAllViews(); continue; }
            Store.Tab t = store.findTab(paneTab[i]);
            if (t == null) { t = cur; paneTab[i] = t.id; }
            View want;
            if (Store.HOME.equals(t.url) && !webviews.containsKey(t.id)) {
                want = panels.home(t);
            } else {
                want = webviewFor(t);
            }
            if (f.getChildCount() == 1 && f.getChildAt(0) == want && !(want.getTag() instanceof String && "home".equals(want.getTag()))) continue;
            f.removeAllViews();
            detach(want);
            f.addView(want, new FrameLayout.LayoutParams(-1, -1));
        }
        if (customView != null && isTabletop() && !inPip && customView.getParent() == null)
            paneFrames[focusPane].addView(customView, new FrameLayout.LayoutParams(-1, -1));
        applyTabPriorities();
        more.tick(currentUrl(), activityResumed);
        WebView cw = currentWebView();
        if (cw != null && cw.getProgress() >= 100) pageTools(cw, false); else panels.setSmart(null);
    }

    void refreshChrome() {
        if (chromeQueued) return;
        chromeQueued = true;
        ui.postDelayed(new Runnable() {
            public void run() {
                chromeQueued = false;
                panels.refresh();
            }
        }, 60);
    }

    // ---------------------------------------------------------------- tabs

    Store.Tab currentTab() {
        Store.Tab t = store.findTab(paneTab[splitActive() ? focusPane : 0]);
        return t != null ? t : store.space().current();
    }

    WebView currentWebView() {
        Store.Tab t = currentTab();
        return t == null ? null : webviews.get(t.id);
    }

    String currentUrl() {
        Store.Tab t = currentTab();
        return t == null ? "" : t.url;
    }

    void selectTab(Store.Tab t) {
        Store.Space s = store.spaceOf(t);
        if (s == null) return;
        int idx = store.spaces.indexOf(s);
        if (idx != store.currentSpace) {
            if (s.locked && !unlocked.contains(s.id)) { requestUnlock(idx); return; }
            store.currentSpace = idx;
            paneTab[1] = null;
        }
        Store.Tab leaving = currentTab();
        if (leaving != null && leaving != t) { feat.captureThumb(leaving.id); previousTab = leaving.id; }
        t.lastActive = System.currentTimeMillis();
        s.currentTab = t.id;
        extRt.onTabActivated(t);
        if (splitActive()) {
            int other = 1 - focusPane;
            if (t.id.equals(paneTab[other])) focusPane = other;
            else paneTab[focusPane] = t.id;
        } else paneTab[0] = t.id;
        boolean changed = leaving != t;
        layoutChrome();
        if (changed) { switchFlourish(); panels.closeFindIfStale(); }
    }

    Store.Tab openTab(String url, boolean background) {
        if (Lens.enabled(this)) url = Lens.clean(url);
        Store.Space s = store.space();
        Store.Tab cur = s.current();
        Store.Tab t = new Store.Tab();
        t.url = url;
        // links open right after the tab they came from (new blank tabs still go to the end)
        int at = cur != null && !Store.HOME.equals(url) && !Store.HOME.equals(cur.url) ? s.tabs.indexOf(cur) + 1 : -1;
        if (at > 0) {
            while (at < s.tabs.size() && cur.id.equals(openedBy.get(s.tabs.get(at).id))) at++;   // keep siblings in order
            s.tabs.add(at, t);
        } else s.tabs.add(t);
        if (cur != null && !Store.HOME.equals(url)) openedBy.put(t.id, cur.id);
        extRt.onTabCreated(t);
        if (!background) {
            s.currentTab = t.id;
            selectTab(t);
        } else {
            t.lastActive = System.currentTimeMillis();
            if (cur != null) s.currentTab = cur.id;
            refreshChrome();
        }
        return t;
    }

    void newTab() {
        Store.Tab t = openTab(Store.HOME, false);
        panels.commandBar("");
    }

    /** Tabs with typed text that hasn't been sent: they stay open until you send it or choose to close. */
    final java.util.Set<String> dirtyTabs = new java.util.HashSet<>();

    void closeTab(final Store.Tab t) {
        if (t.pinned && !dirtyTabs.contains(t.id)) {
            final boolean away = t.pinnedUrl != null && !sameUrl(t.pinnedUrl).equals(sameUrl(t.url));
            java.util.List<String> opts = new ArrayList<>();
            if (away) opts.add("Back to " + Ui.host(t.pinnedUrl));
            opts.add("Unpin and close");
            panels.choose("This tab is pinned", opts.toArray(new String[0]), new Panels.ChoiceHandler() {
                public void pick(int which) {
                    if (away && which == 0) { backToPinned(t); return; }
                    t.pin(false);
                    closeTab(t, false);
                }
            });
            return;
        }
        if (dirtyTabs.contains(t.id)) {
            new android.app.AlertDialog.Builder(this, Ui.dialogTheme())
                    .setTitle("Close this tab?")
                    .setMessage("What you typed on " + Ui.host(t.url) + " hasn't been sent yet.")
                    .setPositiveButton("Close anyway", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) { dirtyTabs.remove(t.id); closeTab(t, false); }
                    })
                    .setNegativeButton("Keep it open", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) { refreshChrome(); renderPanes(); }
                    }).show();
            return;
        }
        closeTab(t, false);
    }

    /** A pinned tab that wandered off goes back to the page it was pinned on. */
    void backToPinned(Store.Tab t) {
        if (t.pinnedUrl == null) return;
        WebView w = webviews.get(t.id);
        t.url = t.pinnedUrl;
        if (w != null) w.loadUrl(t.pinnedUrl);
        else { selectTab(t); }
        refreshChrome();
    }

    /** Play protected (DRM) video, e.g. Spotify, Disney+, Prime Video. On unless you turn it off. */
    boolean drmOn() { return getSharedPreferences("ui", 0).getBoolean("drm", true); }

    /** Closes several tabs at once (one rebuild, one Undo that brings them all back). */
    void closeTabs(List<Store.Tab> list, String what) {
        final List<Closed> closed = new ArrayList<>();
        Store.Space s = null;
        for (Store.Tab t : new ArrayList<>(list)) {
            Store.Space ts = store.spaceOf(t);
            if (ts == null) continue;
            s = ts;
            if (!Store.HOME.equals(t.url)) closed.add(remember(t, ts, ts.tabs.indexOf(t)));   // before its page goes
            ts.tabs.remove(t);
            openers.remove(t.id);
            mediaPlaying.remove(t.id);
            dirtyTabs.remove(t.id);
            extRt.onTabRemoved(t, webviews.get(t.id));
            destroyWebView(t.id);
            feat.forgetThumb(t.id);
            forgetIfClosed(t.url);
            if (!Store.HOME.equals(t.url) && !ts.isPrivate)
                store.archive.add(0, new Store.Item(Ui.prettyName(t.title, t.url), t.url, ts.name, System.currentTimeMillis()));
        }
        if (s == null) return;
        final Store.Tab filler = s.tabs.isEmpty() ? store.newTab(s, Store.HOME) : null;
        if (store.findTab(s.currentTab) == null) s.currentTab = s.tabs.get(s.tabs.size() - 1).id;
        for (int p = 0; p < 2; p++) if (paneTab[p] != null && store.findTab(paneTab[p]) == null) paneTab[p] = p == 0 ? s.currentTab : null;
        if (paneTab[1] != null && paneTab[1].equals(paneTab[0])) paneTab[1] = null;
        ui.post(new Runnable() { public void run() { island.render(); } });
        layoutChrome();
        if (!closed.isEmpty()) {
            final Store.Space in = s;
            panels.snackbar(what, "Undo", new Runnable() {
                public void run() {
                    int si = store.spaces.indexOf(in);
                    if (si >= 0 && si != store.currentSpace) switchSpace(si);
                    // every tab comes back in its old place with its history (restored in reverse, so the places line up)
                    Store.Tab first = null;
                    for (int k = closed.size() - 1; k >= 0; k--) {
                        Closed c = closed.get(k);
                        if (restoreClosed(c, false)) first = c.tab;
                        else openTab(c.tab.url, true);
                    }
                    // the blank tab that stood in for an emptied Space isn't needed any more
                    if (filler != null && first != null && Store.HOME.equals(filler.url) && in.tabs.contains(filler) && in.tabs.size() > 1) {
                        in.tabs.remove(filler);
                        destroyWebView(filler.id);
                        selectTab(first);
                    } else refreshChrome();
                }
            });
        }
    }

    /** A tab closed in this session, kept so Undo, shake and "Reopen closed tab" bring back the same tab in its place. */
    static final class Closed {
        Store.Tab tab;
        Store.Space space;
        int index;
        android.os.Bundle history;
        String opener;
    }

    /** Newest first; a handful is plenty (older ones still reopen from Recently closed, just without their history). */
    final java.util.LinkedList<Closed> recentlyClosed = new java.util.LinkedList<>();

    /** The tab's back history, whether its page is open or asleep. */
    android.os.Bundle historyOf(String id) {
        android.os.Bundle b = tabState(id);
        return b != null ? b : sleptState.get(id);
    }

    private Closed remember(Store.Tab t, Store.Space s, int index) {
        Closed c = new Closed();
        c.tab = t;
        c.space = s;
        c.index = index;
        c.history = historyOf(t.id);
        c.opener = openedBy.get(t.id);
        if (!s.isPrivate) {
            recentlyClosed.addFirst(c);
            while (recentlyClosed.size() > 8) recentlyClosed.removeLast();
        }
        return c;
    }

    /** Puts a closed tab back where it was, with its history. False if that's no longer possible (its Space is gone). */
    boolean restoreClosed(Closed c, boolean show) {
        recentlyClosed.remove(c);
        // it's open again, so it leaves Recently closed (whichever way it comes back)
        for (int k = 0; k < Math.min(store.archive.size(), 12); k++)
            if (c.tab.url.equals(store.archive.get(k).url)) { store.archive.remove(k); break; }
        Store.Tab already = store.findTab(c.tab.id);
        if (already != null) { if (show) selectTab(already); return true; }   // already back (shake, then Undo)
        int si = store.spaces.indexOf(c.space);
        if (si < 0) return false;
        if (show && si != store.currentSpace) switchSpace(si);
        c.space.tabs.add(Math.max(0, Math.min(c.index, c.space.tabs.size())), c.tab);
        if (c.opener != null) openedBy.put(c.tab.id, c.opener);
        if (c.history != null) sleptState.put(c.tab.id, c.history);
        extRt.onTabCreated(c.tab);
        if (show) selectTab(c.tab);
        return true;
    }

    void closeTab(Store.Tab t, boolean quiet) {
        openers.remove(t.id);
        mediaPlaying.remove(t.id);
        dirtyTabs.remove(t.id);
        ui.post(new Runnable() { public void run() { island.render(); } });
        Store.Space s = store.spaceOf(t);
        if (s == null) return;
        final int i = s.tabs.indexOf(t);
        final Closed rec = quiet || Store.HOME.equals(t.url) ? null : remember(t, s, i);
        s.tabs.remove(t);
        extRt.onTabRemoved(t, webviews.get(t.id));
        destroyWebView(t.id);
        feat.forgetThumb(t.id);
        forgetIfClosed(t.url);
        if (rec != null) {
            panels.snackbar("Tab closed", "Undo", new Runnable() {
                public void run() {
                    // the same tab comes back where it was, with its back history
                    if (!restoreClosed(rec, true)) openTab(rec.tab.url, false);
                }
            });
        }
        if (!s.isPrivate && !Store.HOME.equals(t.url))
            store.archive.add(0, new Store.Item(Ui.prettyName(t.title, t.url), t.url, s.name, System.currentTimeMillis()));
        if (s.tabs.isEmpty()) store.newTab(s, Store.HOME);
        String back = openedBy.remove(t.id);
        if (t.id.equals(s.currentTab)) {
            // back to the tab this one was opened from, if it's still here (like Chrome)
            Store.Tab from = back == null ? null : store.findTab(back);
            s.currentTab = from != null && s.tabs.contains(from) ? from.id : s.tabs.get(Math.max(0, Math.min(i, s.tabs.size()) - 1)).id;
        }
        for (int p = 0; p < 2; p++) if (t.id.equals(paneTab[p])) paneTab[p] = p == 0 ? s.currentTab : null;
        if (paneTab[1] != null && paneTab[1].equals(paneTab[0])) paneTab[1] = null;
        layoutChrome();
    }

    /** "Forget me when I close this site": clears the site's cookies and storage once its last tab closes. */
    void forgetIfClosed(String url) {
        final String host = Ui.host(url);
        JSONObject site = store.siteIfAny(host);
        if (site == null || !site.optBoolean("forget")) return;
        for (Store.Space sp : store.spaces) for (Store.Tab o : sp.tabs) if (host.equals(Ui.host(o.url))) return;
        clearSiteData(host);
        toast("Forgot " + host);
    }

    void clearSiteData(String host) {
        CookieManager cm = CookieManager.getInstance();
        String[] bases = {"https://" + host, "https://www." + host, "http://" + host};
        for (String b : bases) {
            String raw = cm.getCookie(b);
            if (raw == null) continue;
            for (String part : raw.split(";\\s*")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String name = part.substring(0, eq);
                cm.setCookie(b, name + "=; max-age=0; path=/");
                cm.setCookie(b, name + "=; max-age=0; path=/; domain=." + Shield.base(host));
            }
            android.webkit.WebStorage.getInstance().deleteOrigin(b);
        }
        cm.flush();
    }

    void reopenClosedTab() {
        if (store.archive.isEmpty()) { toast("No recently closed tabs"); return; }
        Store.Item it = store.archive.get(0);
        // closed in this session: the same tab comes back in its place, with its back history
        for (Closed c : new ArrayList<>(recentlyClosed)) {
            if (!c.tab.url.equals(it.url)) continue;
            if (!restoreClosed(c, true)) openTab(c.tab.url, false);
            return;
        }
        store.archive.remove(0);
        openTab(it.url, false);
    }

    void switchTabRelative(int dir) {
        Store.Space s = store.space();
        Store.Tab cur = currentTab();
        int i = s.tabs.indexOf(cur);
        if (i < 0 || s.tabs.size() < 2) return;
        int n = (i + dir + s.tabs.size()) % s.tabs.size();
        selectTab(s.tabs.get(n));
    }

    void applyPrivacyWindow() {
        boolean priv = store.space().isPrivate && getSharedPreferences("ui", 0).getBoolean("privateSecure", true);
        if (priv) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!getSharedPreferences("ui", 0).getBoolean("hideRecents", false));
    }

    void switchSpace(int idx) {
        if (idx < 0 || idx >= store.spaces.size()) return;
        Store.Space s = store.spaces.get(idx);
        if (s.locked && !unlocked.contains(s.id)) { requestUnlock(idx); return; }
        boolean changed = store.currentSpace != idx;
        store.currentSpace = idx;
        applyPrivacyWindow();
        paneTab[0] = s.current().id;
        paneTab[1] = store.splitOn ? otherTab(s, paneTab[0]) : null;
        focusPane = 0;
        layoutChrome();
        if (changed && blurTarget != null) {
            root.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            blurTarget.setAlpha(0.4f);
            blurTarget.animate().alpha(1f).setDuration(Ui.d(320)).setInterpolator(Ui.iosEase()).start();
        }
    }

    int firstOpenSpace() {
        for (int i = 0; i < store.spaces.size(); i++) if (!store.spaces.get(i).locked) return i;
        return 0;
    }

    String otherTab(Store.Space s, String not) {
        Store.Tab best = null;
        for (Store.Tab t : s.tabs) if (!t.id.equals(not) && (best == null || t.lastActive > best.lastActive)) best = t;
        return best == null ? null : best.id;
    }

    void toggleSplit() {
        if (!wide) { toast("Unfold your phone to use split view"); return; }
        store.splitOn = !store.splitOn;
        if (store.splitOn) {
            Store.Space s = store.space();
            String o = otherTab(s, paneTab[0]);
            if (o == null) { Store.Tab t = new Store.Tab(); s.tabs.add(t); o = t.id; }
            paneTab[1] = o;
            focusPane = 1;
            s.currentTab = o;
        } else {
            Store.Tab cur = store.findTab(paneTab[focusPane]);
            paneTab[0] = cur != null ? cur.id : paneTab[0];
            paneTab[1] = null;
            focusPane = 0;
        }
        layoutChrome();
    }

    void openInSplit(String url) {
        if (!wide) { openTab(url, false); return; }
        Store.Space s = store.space();
        Store.Tab t = new Store.Tab();
        t.url = url;
        s.tabs.add(t);
        store.splitOn = true;
        if (!splitActive()) paneTab[0] = currentTab().id;
        paneTab[1] = t.id;
        focusPane = 1;
        s.currentTab = t.id;
        layoutChrome();
    }

    void focus(int pane) {
        if (!splitActive() || pane == focusPane) return;
        focusPane = pane;
        Store.Tab t = store.findTab(paneTab[pane]);
        if (t != null) store.space().currentTab = t.id;
        for (int i = 0; i < 2; i++)
            paneFrames[i].setBackground(Ui.roundStroke(Ui.BG, 16, i == focusPane ? accent() : Ui.LINE, 2));
        refreshChrome();
    }

    /** Addresses that belong to another app (email, phone, maps, Play Store) rather than to a web page. */
    static boolean appScheme(String s) {
        return s.matches("(?i)^(mailto:[^\\s]+|tel:[+0-9() .-]+|sms:[+0-9() .-]+.*|geo:[^\\s]+|market://\\S+|intent:\\S+)$");
    }

    /** Navigates the current tab to text typed by the user (URL or search). */
    void go(String input) {
        if (panels != null) panels.clearDraft();
        String url = toUrl(input);
        // typed "mailto:…" or "tel:…": hand it to the app for it, as tapping such a link does
        if (appScheme(url)) {
            try {
                Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                i.setComponent(null);
                i.setSelector(null);
                suppressLock = true;
                startActivity(i);
            } catch (Exception e) { toast("No app can open this"); }
            return;
        }
        Store.Tab t = currentTab();
        if (t == null) { openTab(url, false); return; }
        // already open in another tab? offer to switch instead of having it twice
        final Store.Tab other = findOpen(url, t);
        load(t, url);
        if (other != null) panels.snackbar("Already open in another tab", "Switch", new Runnable() {
            public void run() {
                Store.Tab cur = currentTab();
                selectTab(other);
                if (cur != null && cur != other && !cur.pinned) closeTab(cur, true);
            }
        });
    }

    private static String sameUrl(String u) {
        if (u == null) return "";
        return u.replaceFirst("^https?://(www\\.)?", "").replaceFirst("#.*$", "").replaceFirst("/$", "");
    }

    Store.Tab findOpen(String url, Store.Tab except) {
        String k = sameUrl(url);
        if (k.isEmpty()) return null;
        for (Store.Tab o : store.space().tabs) if (o != except && sameUrl(o.url).equals(k)) return o;
        return null;
    }

    void load(Store.Tab t, String url) {
        if (Lens.enabled(this)) url = Lens.clean(url);
        if (!Shield.sameSite(Ui.host(url), Ui.host(t.url == null ? "" : t.url)) && tryOpenInApp(t, url)) return;
        t.url = url;
        t.lastActive = System.currentTimeMillis();
        boolean existed = webviews.containsKey(t.id);
        WebView w = webviewFor(t);
        if (existed) w.loadUrl(url);
        renderPanes();
        refreshChrome();
    }

    boolean looksLikeUrl(String in) {
        String u = toUrl(in);
        return !u.startsWith(store.engineUrl());
    }

    String toUrl(String in) {
        String s = in.trim();
        if (s.isEmpty()) return Store.HOME;
        if ((s.startsWith("@") || s.startsWith("!")) && s.indexOf(' ') > 1) {
            String[] sc = Store.shortcut(s.substring(1, s.indexOf(' ')));
            String rest = s.substring(s.indexOf(' ') + 1).trim();
            if (sc != null && !rest.isEmpty()) return sc[2] + Uri.encode(rest);
        }
        if (s.matches("(?i)^(https?|file|about|data|chrome|javascript):.*")) return s;
        if (appScheme(s)) return s;
        // "example.com?q=1" and "example.com#top" are addresses too, not only "example.com/…"
        if (!s.contains(" ") && (s.matches("(?i)^[a-z0-9.-]+\\.[a-z]{2,}(:\\d+)?([/?#].*)?$") || s.matches("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?([/?#].*)?$")))
            return (s.startsWith("localhost") || s.matches("^\\d.*") ? "http://" : "https://") + s;
        return store.engineUrl() + Uri.encode(s) + store.engineSuffix();
    }

    // ---------------------------------------------------------------- web views

    WebView webviewFor(Store.Tab t) {
        WebView w = webviews.get(t.id);
        if (w != null) return w;
        w = createWebView(t);
        // a tab that was put to sleep (or closed and brought back with Undo) gets its back / forward history back
        android.os.Bundle st = sleptState.remove(t.id);
        boolean restored = false;
        if (st != null) { try { restored = w.restoreState(st) != null; } catch (Exception ignored) {} }
        if (restored && w.getUrl() != null && !Store.HOME.equals(t.url) && !sameUrl(w.getUrl()).equals(sameUrl(t.url))) restored = false;   // it was sent somewhere new meanwhile
        if (!restored && !Store.HOME.equals(t.url)) w.loadUrl(t.url);
        trimLive();
        return w;
    }

    /** Back / forward history of tabs whose page was let go to save memory, kept so they come back as they were. */
    final java.util.LinkedHashMap<String, android.os.Bundle> sleptState = new java.util.LinkedHashMap<String, android.os.Bundle>() {
        protected boolean removeEldestEntry(java.util.Map.Entry<String, android.os.Bundle> e) { return size() > 60; }
    };

    /** The page's history, or null if there's no page or it can't be saved. */
    android.os.Bundle tabState(String id) {
        WebView w = webviews.get(id);
        if (w == null) return null;
        android.os.Bundle b = new android.os.Bundle();
        try { return w.saveState(b) == null ? null : b; } catch (Exception e) { return null; }
    }

    /** Lets go of a tab's page but keeps its history, so returning to it is like it never left. */
    void sleepWebView(String id) {
        android.os.Bundle b = tabState(id);
        destroyWebView(id);
        if (b != null && store.findTab(id) != null) sleptState.put(id, b);
    }

    private void trimLive() {
        if (webviews.size() <= MAX_LIVE) return;
        // least recently used first; never a tab that's playing, or one with something typed and not yet sent
        for (String id : new ArrayList<>(webviews.keySet())) {
            if (webviews.size() <= MAX_LIVE) break;
            if (id.equals(paneTab[0]) || id.equals(paneTab[1]) || Boolean.TRUE.equals(mediaPlaying.get(id)) || dirtyTabs.contains(id)) continue;
            sleepWebView(id);
        }
    }

    void destroyWebView(String id) {
        WebView w0 = webviews.get(id);
        if (w0 != null && w0.getScrollY() > 0) savedScroll.put(id, w0.getScrollY());
        sleptState.remove(id);
        WebView w = webviews.remove(id);
        if (w != null) {
            // a closed tab no longer waits to reload itself when you're back online
            android.net.ConnectivityManager.NetworkCallback cb = onlineWatch.remove(w);
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cb != null && cm != null) try { cm.unregisterNetworkCallback(cb); } catch (Exception ignored) {}
            detach(w);
            w.destroy();
        }
        stats.remove(id);
        pageHosts.remove(id);
    }

    final java.util.WeakHashMap<WebView, Boolean> viewDark = new java.util.WeakHashMap<>();

    boolean lightSite(String url) {
        JSONObject st = store.siteIfAny(Ui.host(url));
        return st != null && st.optBoolean("light");
    }

    /** Should pages in this tab see a dark theme? */
    boolean pageDarkFor(String url) { return Ui.dark && !lightSite(url); }

    void setLightSite(Store.Tab t, boolean light) {
        String host = Ui.host(t.url);
        if (host.isEmpty()) return;
        try { store.site(host).put("light", light); } catch (Exception ignored) {}
        store.save();
        retheme(t, null);
        panels.flash(light ? "Showing " + host + " in light" : "Showing " + host + " in dark");
    }

    /** Rebuilds a tab's page with the right light/dark theme, keeping its back and forward history. */
    void retheme(Store.Tab t, String thenLoad) {
        WebView old = webviews.get(t.id);
        android.os.Bundle state = new android.os.Bundle();
        if (old != null) { old.stopLoading(); old.saveState(state); }
        destroyWebView(t.id);
        WebView nw = createWebView(t);
        boolean restored = !state.isEmpty() && nw.restoreState(state) != null;
        if (thenLoad != null) nw.loadUrl(thenLoad);
        else if (!restored && !Store.HOME.equals(t.url)) nw.loadUrl(t.url);
        renderPanes();
        refreshChrome();
    }

    WebView createWebView(final Store.Tab t) {
        // Sites see Tern's dark theme (prefers-color-scheme: dark) unless you picked "Show this site in light":
        // some sites, e.g. samsung.com, have half-finished dark styles that leave text invisible.
        final boolean darkView = pageDarkFor(t.url);
        final WebView w = new Gestures.NavWebView(new android.view.ContextThemeWrapper(this, darkView
                ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar));
        viewDark.put(w, darkView);
        ((Gestures.NavWebView) w).multi = multiTouch(w);
        final Store.Space owner = store.spaceOf(t);
        final boolean priv = owner != null && owner.isPrivate;
        WebSettings s = w.getSettings();
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(true); // Google Safe Browsing, like Chrome
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setUserAgentString(userAgent(s.getUserAgentString(), desktopTabs.contains(t.id) || desktopOnly(t.url)));
        if (priv) s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        if (Build.VERSION.SDK_INT >= 33) s.setAlgorithmicDarkeningAllowed(store.darkPages && darkView);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, !store.block3pCookies);
        w.setBackgroundColor(Ui.BG);
        w.addJavascriptInterface(extRt.bridgeFor(w, t), ext.bridgeName);
        w.addJavascriptInterface(new BoostBridge(t.id), "BastionBoost");
        w.addJavascriptInterface(new StoreBridge(t.id), "BastionStore");
        w.addJavascriptInterface(new MediaBridge(t.id), "BastionMedia");
        w.addJavascriptInterface(feat.new DownloadBridge(), "BastionDl");
        w.addJavascriptInterface(autofill.new Bridge(t.id), "BastionAF");
        w.setWebViewClient(new Client(t));
        w.setWebChromeClient(new Chrome(t));
        w.setDownloadListener(new android.webkit.DownloadListener() {
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                download(url, ua, cd, mime);
            }
        });
        w.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { return panels.linkMenu(w); }
        });
        w.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            public void onScrollChange(View v, int x, int y, int ox, int oy) { panels.onPageScroll(w, y, y - oy); }
        });
        final android.view.ScaleGestureDetector pinch = new android.view.ScaleGestureDetector(this, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            float total;
            boolean couldZoomOut;
            public boolean onScaleBegin(android.view.ScaleGestureDetector d) { total = 1f; couldZoomOut = w.canZoomOut(); return true; }
            public boolean onScale(android.view.ScaleGestureDetector d) { total *= d.getScaleFactor(); return false; }
            public void onScaleEnd(android.view.ScaleGestureDetector d) {
                // pinching in on a page that's already fully zoomed out shows your tabs (like Lens)
                if (total < 0.7f && !couldZoomOut && getSharedPreferences("ui", 0).getBoolean("pinchTabs", true)) feat.tabOverview();
            }
        });
        w.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    Opener op = openers.get(t.id);
                    if (op != null) op.touched = true;
                    for (int i = 0; i < 2; i++) if (t.id.equals(paneTab[i])) focus(i);
                }
                panels.pullToRefresh(w, e);
                pageNav.onTouch(w, e);
                pinch.onTouchEvent(e);
                return false;
            }
        });
        webviews.put(t.id, w);
        return w;
    }

    /**
     * iOS style, optional: tell websites Tern is Safari (iPhone folded, Mac-style like iPad Safari when you ask
     * for the desktop site), so they serve the pages they'd give Safari. Tern still renders with Chromium.
     */
    static volatile boolean safariIdentity;
    static final String SAFARI_IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1";
    static final String SAFARI_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";

    boolean safariWanted() { return Ui.style == Ui.IOS && getSharedPreferences("ui", 0).getBoolean("safariUA", false); }

    /** Turns the Safari identity on or off for every open page. */
    void applySafariIdentity() {
        boolean on = safariWanted();
        if (on == safariIdentity) return;
        safariIdentity = on;
        for (java.util.Map.Entry<String, WebView> e : webviews.entrySet())
            e.getValue().getSettings().setUserAgentString(userAgent(WebSettings.getDefaultUserAgent(this), desktopTabs.contains(e.getKey())));
        WebView w = currentWebView();
        if (w != null && w.getUrl() != null && w.getUrl().startsWith("http")) w.reload();
    }

    static String userAgent(String base, boolean desktop) {
        if (safariIdentity) return desktop ? SAFARI_MAC : SAFARI_IPHONE;
        String chromeVer = "131.0.0.0";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Chrome/([\\d.]+)").matcher(base);
        if (m.find()) chromeVer = m.group(1);
        if (desktop) return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + chromeVer + " Safari/537.36";
        return base.replace("; wv)", ")").replaceAll("Version/\\d+\\.\\d+ ", "");
    }

    void setDesktop(Store.Tab t, boolean on) {
        if (on) desktopTabs.add(t.id); else desktopTabs.remove(t.id);
        WebView w = webviews.get(t.id);
        if (w != null) {
            w.getSettings().setUserAgentString(userAgent(WebSettings.getDefaultUserAgent(this), on));
            w.reload();
        }
    }

    void applySettingsToAll() {
        for (Map.Entry<String, WebView> e : webviews.entrySet()) {
            WebView w = e.getValue();
            if (Build.VERSION.SDK_INT >= 33) w.getSettings().setAlgorithmicDarkeningAllowed(store.darkPages && !Boolean.FALSE.equals(viewDark.get(w)));
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, !store.block3pCookies);
        }
    }

    int[] statsFor(String tabId) {
        synchronized (stats) {
            int[] s = stats.get(tabId);
            if (s == null) { s = new int[3]; stats.put(tabId, s); }
            return s;
        }
    }

    String boostCss(String host) {
        JSONObject b = store.boosts.optJSONObject(host);
        if (b == null) return null;
        StringBuilder css = new StringBuilder();
        if (b.optBoolean("comments"))
            css.append("#comments,.comments,#disqus_thread,.comment-section,.comments-area,section[id*='comment'],ytm-comment-section-renderer,ytd-comments,shreddit-comment-tree{display:none!important}");
        if (b.optBoolean("dark"))
            css.append("html{filter:invert(1) hue-rotate(180deg)!important;background:#fff!important}img,video,picture,canvas,iframe,svg image,[style*='background-image']{filter:invert(1) hue-rotate(180deg)!important}");
        if (b.optBoolean("wide")) css.append("body{max-width:none!important}");
        JSONArray z = b.optJSONArray("zap");
        if (z != null) for (int i = 0; i < z.length(); i++) css.append(z.optString(i)).append("{display:none!important}");
        String custom = b.optString("css", "");
        if (!custom.isEmpty()) css.append(custom);
        return css.length() == 0 ? null : css.toString();
    }

    static String styleJs(String id, String css) {
        return "(function(){var id=" + JSONObject.quote(id) + ";var s=document.getElementById(id);if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}s.textContent="
                + JSONObject.quote(css) + ";})();";
    }

    void injectPage(WebView w, Store.Tab t, String url, boolean start) {
        String host = Ui.host(url);
        boolean allowed = store.shieldAllow.contains(host);
        if (start) {
            String js = ext.scriptsFor(url, true, extRt.tabInt(t.id));
            if (js != null) w.evaluateJavascript(js, null);
            JSONObject b = store.boosts.optJSONObject(host);
            JSONObject site = store.siteIfAny(host);
            int zoom = site != null && site.optInt("zoom") > 0 ? site.optInt("zoom") : store.textScale;
            w.getSettings().setTextZoom(b != null && b.optBoolean("larger") ? zoom * 5 / 4 : zoom);
            w.getSettings().setBlockNetworkImage(site != null && site.has("images") ? !site.optBoolean("images") : store.dataSaver);
            w.evaluateJavascript(pageScripts(host), null);
            String cos = feat.cosmeticJs(host);
            if (cos != null) w.evaluateJavascript(cos, null);
            String us = feat.userScriptsFor(url, true);
            if (us != null) w.evaluateJavascript(us, null);
            return;
        }
        StringBuilder css = new StringBuilder();
        if (store.shieldLevel > 0 && !allowed) css.append(Shield.COSMETIC_CSS);
        JSONObject siteCfg = store.siteIfAny(host);
        if (siteCfg != null && siteCfg.optBoolean("copy")) {
            css.append("*{-webkit-user-select:text!important;user-select:text!important}");
            w.evaluateJavascript("(function(){['copy','cut','paste','selectstart','contextmenu','dragstart'].forEach(function(t){document.addEventListener(t,function(e){e.stopImmediatePropagation()},true)});"
                    + "document.oncopy=document.onselectstart=document.oncontextmenu=null;if(document.body){document.body.oncopy=document.body.onselectstart=document.body.oncontextmenu=null}})()", null);
        }
        boolean hideCookies = store.cookieBanners && !allowed && (siteCfg == null || siteCfg.optBoolean("cookies", true));
        if (hideCookies) css.append(Shield.COOKIE_CSS);
        if (css.length() > 0) w.evaluateJavascript(styleJs("__bastion_shield", css.toString()), null);
        if (hideCookies) w.evaluateJavascript(consentJs(), null);
        if (store.shieldLevel > 0 && !allowed) w.evaluateJavascript(asset("antiadblock.js"), null);
        String bc = boostCss(host);
        if (bc != null) w.evaluateJavascript(styleJs("__bastion_boost", bc), null);
        w.evaluateJavascript(pageScripts(host), null);
        String cos = feat.cosmeticJs(host);
        if (cos != null) w.evaluateJavascript(cos, null);
        String us = feat.userScriptsFor(url, false);
        if (us != null) w.evaluateJavascript(us, null);
        if (store.forceZoom) w.evaluateJavascript("(function(){var m=document.querySelector('meta[name=viewport]');if(m)m.setAttribute('content',m.getAttribute('content').replace(/,?\\s*(user-scalable|maximum-scale|minimum-scale)\\s*=\\s*[^,]*/gi,'')+',user-scalable=yes,maximum-scale=10');})()", null);
        if (desktopOnly(url)) {
            if (cwsJs == null) try { cwsJs = new String(Ext.readAll(getAssets().open("cws.js")), "UTF-8"); } catch (Exception ignored) {}
            if (cwsJs != null) w.evaluateJavascript(cwsJs, null);
        }
        String js = ext.scriptsFor(url, true, extRt.tabInt(t.id));
        if (js != null) w.evaluateJavascript(js, null);
        js = ext.scriptsFor(url, false, extRt.tabInt(t.id));
        if (js != null) w.evaluateJavascript(js, null);
    }

    private String cwsJs;

    /** Fingerprinting protection, Global Privacy Control and media hooks for a page. */
    String pageScripts(String host) {
        try {
            if (privacyJs == null) privacyJs = new String(Ext.readAll(getAssets().open("privacy.js")), "UTF-8");
            if (mediaJs == null) mediaJs = new String(Ext.readAll(getAssets().open("media.js")), "UTF-8");
        } catch (Exception e) { return ""; }
        boolean allowed = store.shieldAllow.contains(host) || store.shieldLevel == 0;
        int seed = (privacySeed ^ host.hashCode()) & 0x3fffffff;
        String safari = !safariIdentity ? "" :
                // match the Safari identity inside the page too: Apple's vendor and platform, no Chrome-only hints
                "(function(){try{var d=function(o,k,v){Object.defineProperty(o,k,{get:function(){return v},configurable:true})};"
                + "d(Navigator.prototype,'vendor','Apple Computer, Inc.');d(Navigator.prototype,'platform','iPhone');"
                + "d(Navigator.prototype,'userAgentData',undefined);try{delete window.chrome}catch(e){}}catch(e){}})();";
        return "(" + privacyJs + ")(" + (store.fingerprint && !allowed) + "," + store.gpc + "," + seed + ");(" + mediaJs + ")(" + store.bgPlay + ");" + safari;
    }

    static boolean desktopOnly(String url) {
        String h = Ui.host(url);
        return h.equals("chromewebstore.google.com") || h.equals("chrome.google.com");
    }

    /** Lets the Chrome Web Store's own button install into Bastion. The extension id always comes from the tab's URL. */
    final class StoreBridge {
        final String tabId;
        StoreBridge(String id) { tabId = id; }

        private String storeIdOfTab() {
            Store.Tab t = store.findTab(tabId);
            return t == null ? null : Ext.storeId(t.url);
        }

        @JavascriptInterface
        public boolean isInstalled() {
            String id = storeIdOfTab();
            return id != null && ext.find(id) != null;
        }

        @JavascriptInterface
        public void install() {
            ui.post(new Runnable() {
                public void run() {
                    String id = storeIdOfTab();
                    if (id == null) return;
                    Ext.Extension e = ext.find(id);
                    if (e != null) { extRt.stop(e); ext.remove(e); toast(e.name + " removed"); layoutChrome(); }
                    else panels.installFromStore(id);
                }
            });
        }
    }

    final class BoostBridge {
        final String tabId;
        BoostBridge(String id) { tabId = id; }

        @JavascriptInterface
        public void zap(final String selector) {
            ui.post(new Runnable() {
                public void run() { panels.onZapped(tabId, selector); }
            });
        }
    }

    final class Client extends WebViewClient {
        final Store.Tab tab;
        Client(Store.Tab t) { tab = t; }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            String url = req.getUrl().toString();
            String scheme = req.getUrl().getScheme();
            if (scheme == null) return false;
            if ((scheme.equals("http") || scheme.equals("https")) && req.isForMainFrame() && req.getUrl().getPath() != null && req.getUrl().getPath().endsWith(".user.js")) {
                feat.installUserScriptFromUrl(url);
                return true;
            }
            if (scheme.equals("http") || scheme.equals("https")) {
                if (scheme.equals("http") && store.httpsUpgrade && req.isForMainFrame() && upgradable(req.getUrl().getHost())) {
                    view.loadUrl("https" + url.substring(4));
                    return true;
                }
                // strip tracking tags (utm_…, fbclid…) from links you follow, like Lens
                if (req.isForMainFrame() && !req.isRedirect() && Lens.enabled(MainActivity.this)) {
                    String c = Lens.clean(url);
                    if (!c.equals(url)) { view.loadUrl(c); return true; }
                }
                // a pinned tab stays on its site: links to other sites open in a new tab next to it
                if (tab.pinned && req.isForMainFrame() && req.hasGesture() && !req.isRedirect() && view.getUrl() != null
                        && !Shield.sameSite(Ui.host(url), Ui.host(view.getUrl()))) {
                    if (!tryOpenInApp(tab, url)) openTab(url, false);
                    return true;
                }
                // a link to another site (Amazon, Facebook, Reddit…) whose app is installed opens in that app
                if (req.isForMainFrame() && (req.hasGesture() || req.isRedirect())
                        && !Shield.sameSite(Ui.host(url), Ui.host(view.getUrl() == null ? "" : view.getUrl()))
                        && tryOpenInApp(tab, url)) return true;
                return false;
            }
            if (scheme.equals("about") || scheme.equals("data") || scheme.equals("blob") || scheme.equals("file") || scheme.equals("javascript"))
                return false;
            try {
                Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                i.setComponent(null);
                i.setSelector(null);
                suppressLock = true;
                startActivity(i);
            } catch (Exception e) {
                try {
                    Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                    String fb = i.getStringExtra("browser_fallback_url");
                    if (fb != null && (fb.startsWith("https://") || fb.startsWith("http://"))) view.loadUrl(fb);
                    else toast("No app can open this link");
                } catch (Exception ignored) {
                    toast("No app can open this link");
                }
            }
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            Uri u = req.getUrl();
            String host = u.getHost();
            if (host == null) return null;
            if (host.equals(Features.RES_HOST)) return feat.serveRes(u);
            if (host.endsWith(Ext.HOST_SUFFIX)) {
                String ref = req.getRequestHeaders() == null ? null : req.getRequestHeaders().get("Referer");
                return ext.serve(u, "page", ref);
            }
            String page;
            synchronized (pageHosts) { page = pageHosts.get(tab.id); }
            Dnr.Verdict v = extRt.checkRequest(req, req.isForMainFrame() ? null : page, tab.id);
            if (v != null) {
                if (req.isForMainFrame()) {
                    String html = v.action.equals("block")
                            ? "<!doctype html><meta name=viewport content='width=device-width'><body style='font:16px sans-serif;padding:32px;color:#888;background:" + (Ui.dark ? "#000" : "#fff") + "'><h2>Blocked</h2><p>" + android.text.Html.escapeHtml(v.target) + " blocked this page.</p>"
                            : "<!doctype html><script>location.replace(" + JSONObject.quote(v.target) + ")</script>";
                    return Ext.response("text/html", html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                int[] st = statsFor(tab.id);
                synchronized (stats) { st[0]++; }
                store.statAds++;
                store.recordBlock(Shield.base(host), page);
                refreshChromeFromAnyThread();
                return v.action.equals("block") ? Shield.empty() : extRt.redirectResponse(v.target);
            }
            if (req.isForMainFrame()) return null;
            if (page != null && store.shieldAllow.contains(page)) return null;
            String kind = shield.classify(host, page, store.shieldLevel);
            if (kind == null) return null;
            int[] s = statsFor(tab.id);
            synchronized (stats) {
                if (kind.equals("tracker")) s[1]++; else s[0]++;
            }
            if (kind.equals("tracker")) store.statTrackers++; else store.statAds++;
            store.statBytes += 24_000;
            store.recordBlock(Shield.base(host), page);
            refreshChromeFromAnyThread();
            String accept = req.getRequestHeaders() == null ? null : req.getRequestHeaders().get("Accept");
            if (accept != null && accept.startsWith("text/html")) return Shield.blockedFrame();
            return Shield.empty();
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            // Behind the page is the browser's own canvas. Like Chrome it must be white: many sites (samsung.com)
            // leave their background unset and use dark text, which vanished on Tern's dark backdrop. Dark sites
            // paint their own background, so they still look dark. Until the first paint it stays dark (no flash).
            if (url != null && url.startsWith("http")) view.setBackgroundColor(Color.WHITE);
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            // keep a picture of the page you're leaving, for Safari's swipe back / forward
            String was = shownUrl.get(view);
            if (was != null && url != null && !was.equals(url) && Ui.style == Ui.IOS) snapshotPage(view, was);
            if (url != null) shownUrl.put(view, url);
            if (webviews.get(tab.id) == view) noteLoad(tab, url);
            if (oneShotHost != null && url != null && url.startsWith("http") && !Shield.sameSite(Ui.host(url), oneShotHost)) {
                store.shieldAllow.remove(oneShotHost);
                oneShotHost = null;
            }
            // moving onto (or off) a site you've set to show in light: rebuild the page with the other theme
            if (url != null && url.startsWith("http") && viewDark.containsKey(view) && viewDark.get(view) != pageDarkFor(url) && webviews.get(tab.id) == view) {
                final String target = url;
                view.stopLoading();
                ui.post(new Runnable() { public void run() { retheme(tab, target); } });
                return;
            }
            // Focus mode: distracting sites are paused
            if (more.blocked(url)) {
                view.stopLoading();
                view.loadDataWithBaseURL(null, more.focusPage(url), "text/html", "UTF-8", null);
                return;
            }
            if (view == currentWebView()) { more.tick(url, activityResumed); panels.setSmart(null); feat.applyFullscreen(); }
            dirtyTabs.remove(tab.id);
            // The Chrome Web Store only works for desktop browsers, so present as one there (and only there).
            JSONObject site = store.siteIfAny(Ui.host(url));
            boolean wantDesktop = desktopTabs.contains(tab.id) || desktopOnly(url) || (site != null && site.optBoolean("desktop"))
                    || (wide && getSharedPreferences("ui", 0).getBoolean("desktopWide", false) && (site == null || !site.has("desktop")));
            boolean isDesktop = view.getSettings().getUserAgentString().contains("X11");
            boolean wantJs = site == null || site.optBoolean("js", true);
            if ((wantDesktop != isDesktop || wantJs != view.getSettings().getJavaScriptEnabled()) && url.startsWith("http")) {
                view.getSettings().setUserAgentString(userAgent(WebSettings.getDefaultUserAgent(MainActivity.this), wantDesktop));
                view.getSettings().setJavaScriptEnabled(wantJs);
                view.stopLoading();
                view.loadUrl(url);
                return;
            }
            String host = Ui.host(url);
            synchronized (pageHosts) { pageHosts.put(tab.id, host); }
            synchronized (stats) { stats.put(tab.id, new int[3]); } // counts are per page load
            tab.url = url;
            if (view == currentWebView()) panels.setBarCollapsed(false);
            if (view == currentWebView()) autofill.hideBar();
            injectPage(view, tab, url, true);
            extRt.onTabUpdated(tab, "loading", url, null);
            refreshChrome();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            tab.url = url;
            if (view.getTitle() != null && !view.getTitle().startsWith("http") && !view.getTitle().equalsIgnoreCase("Web page not available")) tab.title = view.getTitle();
            if (url.startsWith("http")) feat.snapshotLater(tab.id);
            injectPage(view, tab, url, false);
            pageTools(view, true);
            if (url.startsWith("http")) view.evaluateJavascript(autofill.script(), null);
            Store.Space sp = store.spaceOf(tab);
            if (sp != null && !sp.isPrivate) store.addHistory(tab.title, url);
            extras.markRead(url);
            extRt.onTabUpdated(tab, "complete", null, null);
            refreshChrome();
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
            tab.url = url;
            // Redirects straight after opening (tracking links, sign-in hops) count as the page the app opened.
            Opener op = openers.get(tab.id);
            if (op != null && !op.touched && System.currentTimeMillis() - op.at < 8000) op.base = view.copyBackForwardList().getCurrentIndex();
            refreshChrome();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest req, android.webkit.WebResourceError err) {
            // no connection: show Tern's offline page (with a game, like Chrome's dinosaur)
            if (!req.isForMainFrame()) return;
            int code = err.getErrorCode();
            String desc = err.getDescription() == null ? "" : err.getDescription().toString();
            // aborted or blocked loads aren't failures you need to see
            if (code == ERROR_UNSUPPORTED_SCHEME || desc.contains("ERR_ABORTED") || desc.contains("ERR_BLOCKED") || desc.contains("ERR_CACHE_MISS")) return;
            boolean network = code == ERROR_HOST_LOOKUP || code == ERROR_CONNECT || code == ERROR_TIMEOUT;
            final android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            boolean online = nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            if (online || !network) {
                // the site itself can't be reached: a clear page with Try again and an archived copy
                String bad = req.getUrl().toString();
                String hostName = Ui.host(bad);
                String why = code == ERROR_HOST_LOOKUP ? "Tern can't find " + hostName + ". Check the address for typos."
                        : code == ERROR_TIMEOUT ? hostName + " took too long to answer."
                        : code == ERROR_CONNECT ? hostName + " isn't answering right now."
                        : code == ERROR_FAILED_SSL_HANDSHAKE ? hostName + " couldn't set up a secure connection."
                        : code == ERROR_REDIRECT_LOOP ? hostName + " keeps redirecting in a loop. Clearing its cookies (page menu › Fix this site) usually helps."
                        : hostName + " couldn't be loaded" + (desc.startsWith("net::") ? " (" + desc.substring(5) + ")." : ".");
                // the buttons wear your style's colour (Samsung blue, Material purple, Nothing red…), not always Safari's blue
                String ac = String.format("#%06x", accent() & 0xFFFFFF), onAc = String.format("#%06x", Ui.ON_ACCENT & 0xFFFFFF);
                String page = "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'><title>" + android.text.TextUtils.htmlEncode(hostName) + "</title><style>body{font-family:system-ui,sans-serif;margin:0;padding:15vh 28px;background:" + (Ui.dark ? "#000;color:#fff" : "#f2f2f7;color:#000")
                        + "}h1{font-size:24px;margin:0 0 10px}p{color:" + (Ui.dark ? "#a1a1a6" : "#6d6d72") + ";line-height:1.45;font-size:16px}a{display:block;text-align:center;text-decoration:none;font-weight:600;padding:14px;border-radius:14px;margin-top:12px;font-size:16px}"
                        + ".p{background:" + ac + ";color:" + onAc + "}.s{background:" + (Ui.dark ? "#1c1c1e" : "#fff") + ";color:" + ac + "}</style><h1>Can't open this page</h1><p>" + android.text.TextUtils.htmlEncode(why) + "</p>"
                        + "<a class=p href='" + android.text.TextUtils.htmlEncode(bad) + "'>Try again</a>"
                        + "<a class=s href='https://web.archive.org/web/2/" + android.text.TextUtils.htmlEncode(bad) + "'>See an archived copy</a>"
                        + "<a class=s href='" + android.text.TextUtils.htmlEncode(store.engineUrl() + Uri.encode(hostName)) + "'>Search for " + android.text.TextUtils.htmlEncode(hostName) + "</a>";
                view.loadDataWithBaseURL(bad, page, "text/html", "UTF-8", bad);
                return;
            }
            final String failed = req.getUrl().toString();
            view.loadDataWithBaseURL("https://" + Ui.host(failed) + "/", extras.offlinePage(failed), "text/html", "UTF-8", failed);
            // back online: load the page again by itself
            final WebView fv = view;
            // one watcher per page: each failed load used to add another, and they piled up until you were online
            android.net.ConnectivityManager.NetworkCallback had = onlineWatch.remove(fv);
            if (had != null && cm != null) try { cm.unregisterNetworkCallback(had); } catch (Exception ignored) {}
            if (cm != null) try {
                android.net.ConnectivityManager.NetworkCallback cb = new android.net.ConnectivityManager.NetworkCallback() {
                    public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities c) {
                        if (!c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return;
                        try { cm.unregisterNetworkCallback(this); } catch (Exception ignored) {}
                        final android.net.ConnectivityManager.NetworkCallback me = this;
                        ui.post(new Runnable() {
                            public void run() {
                                if (onlineWatch.get(fv) == me) onlineWatch.remove(fv); else return;   // replaced by a newer failure
                                // only if the tab is still open and still showing the offline page
                                if (fv.getParent() != null && webviews.containsValue(fv) && (fv.getUrl() == null || Ui.host(fv.getUrl()).equals(Ui.host(failed)))) { fv.loadUrl(failed); panels.flash("Back online"); }
                            }
                        });
                    }
                };
                onlineWatch.put(fv, cb);
                cm.registerDefaultNetworkCallback(cb);
            } catch (Exception ignored) {}
        }

        @Override
        public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail d) {
            // only the tab whose page this is gets rebuilt; an old view (Peek, a replaced page) is just let go
            final boolean mine = webviews.get(tab.id) == view;
            final boolean shown = mine && view == currentWebView();
            final boolean crashed = d != null && d.didCrash();
            if (mine) destroyWebView(tab.id);
            else { try { detach(view); view.destroy(); } catch (Exception ignored) {} }
            ui.post(new Runnable() {
                public void run() {
                    renderPanes();
                    // a tab in the background reloads quietly when you go back to it
                    if (shown) panels.flash(crashed ? "This page crashed and was reloaded" : "Reloaded this page to free up memory");
                }
            });
            return true;
        }
    }

    static boolean upgradable(String host) {
        if (host == null) return false;
        return !(host.equals("localhost") || host.matches("^\\d+(\\.\\d+){3}$") || host.endsWith(".local") || host.endsWith(".lan"));
    }

    private final java.util.concurrent.atomic.AtomicBoolean chromePosted = new java.util.concurrent.atomic.AtomicBoolean();

    /** Called for every blocked request; coalesced so a busy page doesn't flood the UI thread. */
    void refreshChromeFromAnyThread() {
        if (!chromePosted.compareAndSet(false, true)) return;
        ui.postDelayed(new Runnable() { public void run() { chromePosted.set(false); refreshChrome(); } }, 120);
    }

    final class Chrome extends WebChromeClient {
        final Store.Tab tab;
        Chrome(Store.Tab t) { tab = t; }

        @Override
        public void onProgressChanged(WebView view, int p) {
            if (currentWebView() == view) {
                panels.setLoading(p < 100);
                // glide rather than jump, and fade out once the page is in
                if (p >= 100) {
                    if (progress.getVisibility() == View.VISIBLE) {
                        animateProgress(10000, 160, new Runnable() {
                            public void run() { progress.animate().alpha(0f).setDuration(Ui.d(260)).withEndAction(new Runnable() { public void run() { progress.setVisibility(View.INVISIBLE); progress.setAlpha(1f); animateProgress(0, 0, null); } }).start(); }
                        });
                    }
                } else {
                    if (progress.getVisibility() != View.VISIBLE) { progress.animate().cancel(); progress.setAlpha(1f); animateProgress(500, 0, null); progress.setVisibility(View.VISIBLE); }
                    animateProgress(Math.max(progressLevel, p * 100), 240, null);
                }
            }
        }

        @Override
        public void onReceivedTitle(WebView view, String title) {
            // Chromium's own error page is titled "Web page not available": show the site instead
            if (title != null && (title.equalsIgnoreCase("Web page not available") || title.equalsIgnoreCase("Webpage not available"))) title = Ui.host(view.getUrl());
            tab.title = title;
            extRt.onTabUpdated(tab, null, null, title);
            refreshChrome();
        }

        @Override
        public void onReceivedIcon(WebView view, Bitmap icon) {
            favicons.put(Ui.host(view.getUrl()), icon);
            Store.Space isp = store.spaceOf(tab);
            if (isp != null && !isp.isPrivate) saveIcon(Ui.host(view.getUrl()), icon);
            refreshChrome();
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean dialog, boolean userGesture, Message msg) {
            JSONObject site = store.siteIfAny(Ui.host(view.getUrl()));
            if (!userGesture && store.shieldLevel > 0 && (site == null || !site.optBoolean("popups"))) {
                synchronized (stats) { statsFor(tab.id)[2]++; }
                refreshChrome();
                return false;
            }
            Store.Space s = store.spaceOf(tab);
            if (s == null) s = store.space();
            Store.Tab t = new Store.Tab();
            t.url = "about:blank";
            // a pop-up (a sign-in window, "open in new window") sits right after the tab that opened it,
            // and closing it brings you back there
            int at = s.tabs.indexOf(tab);
            if (at >= 0) s.tabs.add(at + 1, t); else s.tabs.add(t);
            openedBy.put(t.id, tab.id);
            extRt.onTabCreated(t);
            WebView nw = createWebView(t);
            WebView.WebViewTransport tr = (WebView.WebViewTransport) msg.obj;
            tr.setWebView(nw);
            msg.sendToTarget();
            selectTab(t);
            return true;
        }

        @Override
        public void onCloseWindow(WebView window) {
            // the page closed its own window (a finished sign-in pop-up): no "Tab closed · Undo", just back to its opener
            if (store.spaceOf(tab) == null) return;
            if (tab.pinned || dirtyTabs.contains(tab.id)) closeTab(tab); else closeTab(tab, true);
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback cb) {
            if (customView != null) { cb.onCustomViewHidden(); return; }
            customView = view;
            customCb = cb;
            view.setBackgroundColor(Color.BLACK);
            attachCustomView();
            WebView cw = currentWebView();
            if (cw != null && !wide) cw.evaluateJavascript("(function(){var v=document.fullscreenElement;v=v&&(v.tagName=='VIDEO'?v:v.querySelector('video'));if(!v)v=document.querySelector('video');return v&&v.videoWidth?v.videoWidth/v.videoHeight:0})()", new ValueCallback<String>() {
                public void onReceiveValue(String r) {
                    try { if (Double.parseDouble(r) > 1.2 && customView != null) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE); } catch (Exception ignored) {}
                }
            });
        }

        @Override
        public void onHideCustomView() { hideCustomView(); setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED); }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (fileCb != null) fileCb.onReceiveValue(null);
            fileCb = cb;
            try {
                suppressLock = true;
                startActivityForResult(p.createIntent(), REQ_FILE);
            } catch (ActivityNotFoundException e) {
                fileCb = null;
                return false;
            }
            return true;
        }

        @Override
        public void onPermissionRequest(final PermissionRequest r) {
            ui.post(new Runnable() {
                public void run() { askWebPermission(r); }
            });
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(final String origin, final GeolocationPermissions.Callback cb) {
            final JSONObject site = store.site(Ui.host(origin));
            String saved = site.optString("location", "");
            if (saved.equals("block")) { cb.invoke(origin, false, false); return; }
            if (saved.equals("allow") && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) { cb.invoke(origin, true, false); return; }
            new AlertDialog.Builder(MainActivity.this, Ui.dialogTheme())
                    .setTitle("Share your location?")
                    .setMessage(Ui.host(origin) + " wants to know your location.")
                    .setPositiveButton("Allow", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) {
                            try { site.put("location", "allow"); } catch (Exception ignored) {}
                            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) cb.invoke(origin, true, false);
                            else {
                                pendingGeo = cb;
                                pendingGeoOrigin = origin;
                                suppressLock = true;
                                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERM);
                            }
                        }
                    })
                    .setNegativeButton("Block", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) {
                            try { site.put("location", "block"); } catch (Exception ignored) {}
                            cb.invoke(origin, false, false);
                        }
                    })
                    // dismissed with Back or a tap outside: "not now" for this time (nothing saved), so the
                    // page isn't left waiting for an answer that never comes
                    .setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                        public void onCancel(android.content.DialogInterface d) { cb.invoke(origin, false, false); }
                    }).show();
        }
    }

    void askWebPermission(final PermissionRequest r) {
        final List<String> android = new ArrayList<>();
        final List<String> grant = new ArrayList<>();
        StringBuilder what = new StringBuilder();
        for (String res : r.getResources()) {
            if (res.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) { android.add(Manifest.permission.CAMERA); grant.add(res); what.append("camera "); }
            else if (res.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) { android.add(Manifest.permission.RECORD_AUDIO); grant.add(res); what.append("microphone "); }
            else if (res.equals(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) { if (drmOn()) grant.add(res); }
        }
        if (grant.isEmpty()) { r.deny(); return; }
        if (android.isEmpty()) { r.grant(grant.toArray(new String[0])); return; }
        final JSONObject site = store.site(Ui.host(r.getOrigin().toString()));
        final boolean wantsCam = android.contains(Manifest.permission.CAMERA), wantsMic = android.contains(Manifest.permission.RECORD_AUDIO);
        String camS = site.optString("camera", ""), micS = site.optString("mic", "");
        if ((wantsCam && camS.equals("block")) || (wantsMic && micS.equals("block"))) { r.deny(); return; }
        boolean allAllowed = (!wantsCam || camS.equals("allow")) && (!wantsMic || micS.equals("allow"));
        if (allAllowed) {
            boolean os = true;
            for (String p : android) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) os = false;
            if (os) { r.grant(grant.toArray(new String[0])); return; }
        }
        new AlertDialog.Builder(this, Ui.dialogTheme())
                .setTitle("Allow " + what.toString().trim().replace(" ", " and ") + "?")
                .setMessage(Ui.host(r.getOrigin().toString()) + " wants to use your " + what.toString().trim().replace(" ", " and ") + ".")
                .setPositiveButton("Allow", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        try { if (wantsCam) site.put("camera", "allow"); if (wantsMic) site.put("mic", "allow"); } catch (Exception ignored) {}
                        List<String> need = new ArrayList<>();
                        for (String p : android) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
                        if (need.isEmpty()) r.grant(grant.toArray(new String[0]));
                        else {
                            pendingPerm = r;
                            suppressLock = true;
                            requestPermissions(need.toArray(new String[0]), REQ_PERM);
                        }
                    }
                })
                .setNegativeButton("Block", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        try { if (wantsCam) site.put("camera", "block"); if (wantsMic) site.put("mic", "block"); } catch (Exception ignored) {}
                        r.deny();
                    }
                }).show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        boolean all = results.length > 0;
        for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) all = false;
        if (pendingPerm != null) {
            if (all) pendingPerm.grant(pendingPerm.getResources()); else pendingPerm.deny();
            pendingPerm = null;
        }
        if (pendingGeo != null) {
            boolean any = false;
            for (int r : results) if (r == PackageManager.PERMISSION_GRANTED) any = true;
            pendingGeo.invoke(pendingGeoOrigin, any, false);
            pendingGeo = null;
        }
    }

    void hideCustomView() {
        if (customView == null) return;
        detach(customView);
        customView = null;
        customCb = null;
        immersive(false);
        feat.applyFullscreen();
    }

    void immersive(boolean on) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            if (on) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else c.show(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(on ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0);
        }
    }

    void enterPip() {
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build());
        } catch (Exception e) {
            toast("Picture-in-picture isn't available here");
        }
    }

    // ---------------------------------------------------------------- downloads, offline, sharing

    void download(final String url, final String ua, final String cd, final String mime) {
        if (url.startsWith("blob:") || url.startsWith("data:")) { feat.blobDownload(url, cd, mime); return; }
        String name0 = URLUtil.guessFileName(url, cd, mime);
        // (28) apps from websites can harm your phone: say so first
        if (name0.toLowerCase(java.util.Locale.ROOT).endsWith(".apk") && !confirmedRisky.contains(url)) {
            new android.app.AlertDialog.Builder(this, Ui.dialogTheme()).setTitle("Download this app?")
                    .setMessage(name0 + " is an Android app from " + Ui.host(url) + ". Apps from websites can harm your phone or your data. Only download it if you trust where it comes from.")
                    .setPositiveButton("Download anyway", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) { confirmedRisky.add(url); download(url, ua, cd, mime); } })
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        // (29) already downloaded this? ask before making a second copy
        if (!confirmedRisky.contains("again:" + url)) for (Store.Item it : store.downloads) {
            if (url.equals(it.url) && downloadStillThere(it)) {   // only if you still have it: a failed or deleted one just downloads
                final Store.Item fit = it;
                new android.app.AlertDialog.Builder(this, Ui.dialogTheme()).setTitle("Download again?")
                        .setMessage("You downloaded " + it.title + " before.")
                        .setPositiveButton("Download again", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) { confirmedRisky.add("again:" + url); download(url, ua, cd, mime); } })
                        .setNeutralButton("Open it", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) { openDownload(fit); } })
                        .setNegativeButton("Cancel", null).show();
                return;
            }
        }
        try {
            String name = URLUtil.guessFileName(url, cd, mime);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            if (mime != null) r.setMimeType(mime);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) r.addRequestHeader("Cookie", cookie);
            if (ua != null) r.addRequestHeader("User-Agent", ua);
            r.setTitle(name);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            long id = dm.enqueue(r);
            store.downloads.add(0, new Store.Item(name, url, String.valueOf(id), System.currentTimeMillis()));
            island.onDownload(id, name);
            final long did = id;
            final String dn = name;
            panels.snackbar("Downloading " + name, "Cancel", new Runnable() {
                public void run() {
                    try { ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).remove(did); } catch (Exception ignored) {}
                    for (Store.Item it : new java.util.ArrayList<>(store.downloads)) if (String.valueOf(did).equals(it.extra)) store.downloads.remove(it);
                    panels.flash("Cancelled " + dn);
                }
            });
        } catch (Exception e) {
            toast("Couldn't start the download");
        }
    }

    boolean downloadStillThere(Store.Item it) {
        if ("local".equals(it.url)) return true;
        try { return ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).getUriForDownloadedFile(Long.parseLong(it.extra)) != null; }
        catch (Exception e) { return false; }
    }

    void openDownload(Store.Item it) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if ("local".equals(it.url)) {
                String[] parts = it.extra.split("\\|", 2);
                Intent li = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(parts[0]), parts.length > 1 ? parts[1] : "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                suppressLock = true;
                startActivity(li);
                return;
            }
            long id = Long.parseLong(it.extra);
            Uri u = dm.getUriForDownloadedFile(id);
            if (u == null) { toast("This download isn't finished or was removed"); return; }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, dm.getMimeTypeForDownloadedFile(id));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            suppressLock = true;
            startActivity(i);
        } catch (Exception e) {
            toast("No app can open this file");
        }
    }

    void share(String url, String title) {
        if (Lens.enabled(this)) url = Lens.clean(url);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, url);
        if (title != null) i.putExtra(Intent.EXTRA_SUBJECT, title);
        suppressLock = true;
        startActivity(Intent.createChooser(i, "Share link"));
    }

    void copy(String text) {
        if (text != null && text.startsWith("http") && Lens.enabled(this)) text = Lens.clean(text);
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("link", text));
        if (Build.VERSION.SDK_INT < 33 && panels != null) panels.flash(text != null && text.startsWith("http") ? "Link copied" : "Copied");
    }

    /** (43) Android is short of memory: let go of tabs you're not looking at (they reload when you return). */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
                && level != android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE && level != android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE) return;
        // the pictures kept for Safari's swipe back are only a nicety (it falls back to the page's name)
        pageShots.clear();
        for (String id : new ArrayList<>(webviews.keySet())) {
            if (id.equals(paneTab[0]) || id.equals(paneTab[1]) || Boolean.TRUE.equals(mediaPlaying.get(id)) || dirtyTabs.contains(id)) continue;
            Store.Tab pt = store.findTab(id);
            if (pt != null && pt.pinned && level < android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE) continue;   // pinned tabs stay loaded
            sleepWebView(id);
        }
    }

    void voiceSearch() {
        try {
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Search or say a website");
            suppressLock = true;
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            toast("Voice search isn't available on this phone");
        }
    }

    void print() {
        WebView w = currentWebView();
        Store.Tab t = currentTab();
        if (w == null || t == null || Store.HOME.equals(t.url)) { toast("Open a page first"); return; }
        android.print.PrintManager pm = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
        String name = Ui.prettyName(t.title, t.url);
        suppressLock = true;
        pm.print(name, w.createPrintDocumentAdapter(name), new android.print.PrintAttributes.Builder().build());
    }

    void translate() {
        Store.Tab t = currentTab();
        if (t == null || Store.HOME.equals(t.url)) { toast("Open a page first"); return; }
        String orig = untranslated(t.url);
        if (orig != null) { load(t, orig); return; }
        String lang = java.util.Locale.getDefault().getLanguage();
        load(t, "https://translate.google.com/translate?sl=auto&tl=" + lang + "&hl=" + lang + "&u=" + Uri.encode(t.url));
    }

    /** For a page shown through Google Translate, the original address; otherwise null. */
    static String untranslated(String url) {
        Uri u = Uri.parse(url);
        String h = u.getHost();
        if (h == null || !h.endsWith(".translate.goog")) return null;
        String enc = h.substring(0, h.length() - ".translate.goog".length());
        String host = enc.replace("--", "\u0000").replace('-', '.').replace("\u0000", "-");
        Uri.Builder b = new Uri.Builder().scheme("https").authority(host).encodedPath(u.getEncodedPath());
        for (String k : u.getQueryParameterNames()) if (!k.startsWith("_x_tr_")) for (String v : u.getQueryParameters(k)) b.appendQueryParameter(k, v);
        return b.build().toString();
    }

    void addToHomeScreen() {
        Store.Tab t = currentTab();
        if (t == null || Store.HOME.equals(t.url)) { toast("Open a page first"); return; }
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) { toast("Your home screen doesn't support shortcuts"); return; }
        String name = Ui.prettyName(t.title, t.url);
        if (name.length() > 24) name = Ui.host(t.url);
        Bitmap icon = favicons.get(Ui.host(t.url));
        android.graphics.Bitmap bm = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(bm);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(Ui.tileColor(Ui.host(t.url)));
        cv.drawRoundRect(0, 0, 192, 192, 48, 48, p);
        if (icon != null) {
            cv.drawBitmap(icon, null, new android.graphics.RectF(44, 44, 148, 148), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        } else {
            p.setColor(0xFF0F1115);
            p.setTextSize(96);
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            String letter = Ui.host(t.url).isEmpty() ? "?" : Ui.host(t.url).substring(0, 1).toUpperCase();
            cv.drawText(letter, 96, 130, p);
        }
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(t.url), this, MainActivity.class);
        android.content.pm.ShortcutInfo info = new android.content.pm.ShortcutInfo.Builder(this, "site-" + Integer.toHexString(t.url.hashCode()))
                .setShortLabel(name).setLongLabel(Ui.prettyName(t.title, t.url))
                .setIcon(android.graphics.drawable.Icon.createWithAdaptiveBitmap(padded(bm)))
                .setIntent(open).build();
        sm.requestPinShortcut(info, null);
    }

    private static Bitmap padded(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(288, 288, Bitmap.Config.ARGB_8888);
        new android.graphics.Canvas(out).drawBitmap(src, 48, 48, null);
        return out;
    }

    void saveOffline() {
        final Store.Tab t = currentTab();
        WebView w = currentWebView();
        if (t == null || w == null || Store.HOME.equals(t.url)) { toast("Open a page first"); return; }
        java.io.File dir = new java.io.File(getFilesDir(), "offline");
        dir.mkdirs();
        final String path = new java.io.File(dir, System.currentTimeMillis() + ".mht").getPath();
        w.saveWebArchive(path, false, new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v == null) { toast("Couldn't save this page"); return; }
                store.offline.add(0, new Store.Item(Ui.prettyName(t.title, t.url), "file://" + v, t.url, System.currentTimeMillis()));
                toast("Saved for offline");
            }
        });
    }

    // ---------------------------------------------------------------- locked spaces

    void requestUnlock(int idx) {
        Store.Space s = store.spaces.get(idx);
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km != null && km.isDeviceSecure()) {
            Intent i = km.createConfirmDeviceCredentialIntent("Unlock " + s.name, "Confirm it's you to open this Space");
            if (i != null) {
                pendingUnlock = idx;
                suppressLock = true;
                startActivityForResult(i, REQ_UNLOCK);
                return;
            }
        }
        toast("Set a screen lock on your phone to protect locked Spaces");
        unlocked.add(s.id);
        switchSpace(idx);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE) {
            if (fileCb != null) fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCb = null;
        } else if (req == REQ_UNLOCK) {
            if (res == RESULT_OK && pendingUnlock >= 0 && pendingUnlock < store.spaces.size()) {
                unlocked.add(store.spaces.get(pendingUnlock).id);
                final int idx = pendingUnlock;
                ui.post(new Runnable() { public void run() { switchSpace(idx); } });
            }
            pendingUnlock = -1;
        } else if (req == REQ_WALLPAPER && res == RESULT_OK && data != null && data.getData() != null) {
            feat.setWallpaper(data.getData());
        } else if (req == REQ_ACCOUNT && res == RESULT_OK) {
            account.onChosen(data);
        } else if (req == REQ_IMPORT && res == RESULT_OK && data != null && data.getData() != null) {
            panels.importBookmarks(data.getData());
        } else if (req == REQ_VOICE && res == RESULT_OK && data != null) {
            java.util.ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) { closeOverlays(); go(r.get(0)); }
        } else if (req == REQ_VAULT) {
            autofill.onUnlockResult(res == RESULT_OK);
        } else if (req == REQ_PWCSV && res == RESULT_OK && data != null && data.getData() != null) {
            autofill.importCsv(data.getData());
        } else if ((req == Sync.REQ_NEW || req == Sync.REQ_OPEN) && res == RESULT_OK) {
            sync.onPicked(req, data);
        } else if (req == Updater.REQ_UNKNOWN_SOURCES) {
            updater.onAllowResult();
        } else if (req == REQ_EXT_FILE && res == RESULT_OK && data != null && data.getData() != null) {
            panels.installExtensionFile(data.getData());
        }
    }

    // ---------------------------------------------------------------- intents

    void handleIntent(Intent i) {
        if (i == null) return;
        if (feat.handleShortcut(i.getAction())) return;
        String action = i.getAction();
        String url = null;
        if (Intent.ACTION_VIEW.equals(action) && i.getData() != null) url = i.getData().toString();
        else if (Intent.ACTION_WEB_SEARCH.equals(action)) {
            String q = i.getStringExtra(android.app.SearchManager.QUERY);
            if (q != null) url = toUrl(q);
        } else if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            CharSequence q = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            if (q != null) url = toUrl(q.toString());
        } else if (Intent.ACTION_SEND.equals(action)) {
            String text = i.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) {
                java.util.regex.Matcher m = android.util.Patterns.WEB_URL.matcher(text);
                url = m.find() && text.contains("http") ? m.group() : toUrl(text);
            }
        }
        if (url == null) return;
        if (store.space().locked && !unlocked.contains(store.space().id)) {
            store.currentSpace = firstOpenSpace();
            paneTab[1] = null;
        }
        closeOverlays();
        Store.Tab t = openTab(url, false);
        final String pkg = callerPackage(i);
        if (t != null && !i.getBooleanExtra("fromLinkView", false) && !i.getBooleanExtra("fromSnooze", false) && (pkg != null || (i.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0)) {
            final Opener o = new Opener();
            o.pkg = pkg;
            o.label = appLabel(pkg);
            openers.put(t.id, o);
            if (o.label != null) {
                final Store.Tab ft = t;
                panels.snackbar("Opened from " + o.label, "Back", new Runnable() {
                    public void run() { if (openers.get(ft.id) == o) returnToApp(ft, o); }
                });
            }
        }
    }

    // ---------------------------------------------------------------- overlays & toasts

    View blurTarget;

    /** Space to leave above the floating glass bar for chips and snackbars. */
    int barInset() { return wide ? (wideBarBottom() && !isTabletop() && !sideToolbar() ? Ui.dp(84) : Ui.dp(16)) : isTabletop() || sideToolbar() ? Ui.dp(16) : panels != null && panels.barCollapsed ? Ui.dp(60) : Ui.dp(92); }

    /** Frosts everything behind an open sheet (Android 12+). */
    void updateBlur() {
        // no frosted blur any more: sheets sit on a plain dimmed backdrop (One UI / HyperOS style)
        if (true) return;
        if (Build.VERSION.SDK_INT < 31 || blurTarget == null) return;
        boolean any = false;
        for (View v : overlays) if (!"noblur".equals(v.getTag()) && !(v instanceof LinearLayout)) any = true;
        blurTarget.setRenderEffect(any ? android.graphics.RenderEffect.createBlurEffect(Ui.dp(14), Ui.dp(14), android.graphics.Shader.TileMode.CLAMP) : null);
    }

    void pushOverlay(View v) {
        if (v.getParent() == overlay) {
            // it was still fading out: bring it straight back
            v.animate().cancel();
            v.setAlpha(1f); v.setTranslationX(0); v.setTranslationY(0); v.setClickable(true); v.setEnabled(true);
            overlay.bringChildToFront(v);
        } else {
            overlay.addView(v, new FrameLayout.LayoutParams(-1, -1));
            Ui.materialize(v, 0);   // Liquid Glass: panels resolve out of a blur instead of just fading
        }
        overlays.add(v);
        updateBlur();
    }

    boolean popOverlay() {
        if (overlays.isEmpty()) return false;
        View v = overlays.remove(overlays.size() - 1);
        animateOut(v);
        updateBlur();
        panels.onOverlayClosed(v);
        hideKeyboard();
        return true;
    }

    void removeOverlay(View v) {
        if (overlays.remove(v)) { animateOut(v); updateBlur(); panels.onOverlayClosed(v); }
        hideKeyboard();
    }

    // ---------------------------------------------------------------- iOS card stack behind sheets

    private final java.util.Set<View> sheets = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<View, Boolean>());
    private boolean stacked;

    /** A sheet opened: on phones the page behind shrinks back into a rounded card, like iOS. */
    void sheetOpened(View sheet) {
        sheets.add(sheet);
        updateStack();
    }

    private void updateStack() {
        boolean want = false;
        for (View o : overlays) if (sheets.contains(o)) want = true;
        if (want == stacked) return;
        final View t = blurTarget;
        if (t == null) return;
        boolean style = Ui.style == Ui.IOS || Ui.style == Ui.HYPER;
        if (want && (!Ui.rich() || wide || !style)) return;
        stacked = want;
        if (want) {
            t.setPivotX(t.getWidth() / 2f);
            t.setPivotY(t.getHeight() * 0.3f);
            t.setOutlineProvider(new android.view.ViewOutlineProvider() {
                public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dp(22)); }
            });
            t.setClipToOutline(true);
            t.animate().scaleX(0.93f).scaleY(0.93f).alpha(0.8f).setDuration(Ui.d(460)).setInterpolator(Ui.spring()).start();
        } else {
            t.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Ui.d(380)).setInterpolator(Ui.iosEase())
                    .withEndAction(new Runnable() { public void run() { if (!stacked) { t.setClipToOutline(false); t.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND); } } }).start();
        }
    }

    /** The page you switched to eases in instead of popping (skipped when the tab overview zooms into it). */
    boolean quietSwitch;

    private void switchFlourish() {
        if (quietSwitch) { quietSwitch = false; return; }
        if (!Ui.rich()) return;
        View pane = paneFrames[focusPane];
        pane.setAlpha(0.35f);
        pane.setScaleX(0.985f);
        pane.setScaleY(0.985f);
        pane.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Ui.d(300)).setInterpolator(Ui.iosEase()).start();
    }

    /** Remove without the exit animation (used when a screen is rebuilt in place). */
    void removeOverlayNow(View v) {
        View under = pushedUnder.remove(v);
        if (under != null) { under.animate().cancel(); under.setTranslationX(0); under.setAlpha(1f); }
        if (overlays.remove(v)) { overlay.removeView(v); updateBlur(); panels.onOverlayClosed(v); }
        updateStack();
    }

    private final java.util.Set<View> slidePages = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<View, Boolean>());

    /** Full-screen pages glide in from the side (iOS / One UI navigation). */
    private final Map<View, View> pushedUnder = new java.util.WeakHashMap<>();

    /** iOS push: the new page slides in from the right edge while the one beneath drifts left and dims. */
    void slideIn(View p) {
        slidePages.add(p);
        int w = Math.max(root.getWidth(), getResources().getDisplayMetrics().widthPixels);
        p.setTranslationX(w);
        p.setAlpha(1f);
        p.setElevation(Ui.dp(24));
        p.animate().translationX(0).setDuration(Ui.d(460)).setInterpolator(Ui.iosEase()).start();
        View under = null;
        for (int i = overlays.size() - 2; i >= 0; i--) if (overlays.get(i) != p) { under = overlays.get(i); break; }
        if (under == null || !slidePages.contains(under)) under = under == null ? blurTarget : null;
        if (under != null) {
            pushedUnder.put(p, under);
            under.animate().translationX(-w * 0.3f).alpha(0.75f).setDuration(Ui.d(460)).setInterpolator(Ui.iosEase()).start();
        }
    }

    private void animateOut(final View v) {
        v.setClickable(false);
        v.setEnabled(false);
        android.view.ViewPropertyAnimator an;
        if (slidePages.contains(v)) {
            // iOS pop: the page slides off to the right; the one beneath glides back
            an = v.animate().translationX(Math.max(root.getWidth(), 1)).setDuration(Ui.d(380)).setInterpolator(Ui.iosEase());
            View under = pushedUnder.remove(v);
            if (under != null) under.animate().translationX(0).alpha(1f).setDuration(Ui.d(380)).setInterpolator(Ui.iosEase()).start();
        } else {
            // sheets and menus drop away and fade, a touch faster than they arrived
            an = v.animate().alpha(0f).translationY(Ui.dp(40)).setDuration(Ui.d(240)).setInterpolator(Ui.iosOut());
        }
        an.withEndAction(new Runnable() { public void run() { if (!overlays.contains(v)) overlay.removeView(v); } }).start();
        updateStack();
    }

    void closeOverlays() {
        while (popOverlay()) { }
    }

    void hideKeyboard() {
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    void toast(String s) {
        // Tern's own little message bubble (same look as everywhere else in the app), not a system toast
        if (panels != null && !isFinishing() && root != null && root.isAttachedToWindow()) panels.flash(s);
        else Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // gesture for swiping the address bar to switch tabs
    GestureDetector swipeDetector(final Runnable tap) {
        return new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            public boolean onDown(MotionEvent e) { return true; }
            public boolean onSingleTapUp(MotionEvent e) { tap.run(); return true; }
            public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null) return false;
                float dx = b.getX() - a.getX();
                if (Math.abs(dx) > Ui.dp(40) && Math.abs(vx) > Math.abs(vy)) {
                    switchTabRelative(dx < 0 ? 1 : -1);
                    return true;
                }
                if (b.getY() - a.getY() < -Ui.dp(40) && Math.abs(vy) > Math.abs(vx)) {
                    panels.commandBar("");
                    return true;
                }
                return false;
            }
        });
    }
}
