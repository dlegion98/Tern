package com.bastion.browser;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.view.MotionEvent;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bastion 1.6 features: tab overview, keyboard shortcuts, dev tools, user scripts, element hiding, downloads, QR, web apps… */
final class Features {
    static final String RES_HOST = "bastion-res.invalid";
    final MainActivity a;
    final Map<String, Bitmap> thumbs = new HashMap<>();
    private volatile Map<String, String> siteHide;   // domain -> css
    private volatile Map<String, String> siteShow;   // domain -> css of exceptions
    private String erudaJs, ytJs;

    Features(MainActivity a) { this.a = a; }

    private AlertDialog.Builder dialog() { return new AlertDialog.Builder(a, Ui.dialogTheme()); }

    // ================================================================== tab overview (Chrome / Safari style grid)

    /** Grabs a small picture of a tab for the overview. */
    void captureThumb(String tabId) {
        WebView w = a.webviews.get(tabId);
        if (w == null || w.getWidth() == 0 || w.getHeight() == 0 || w.getParent() == null) return;
        try {
            float scale = 0.35f;
            Bitmap b = Bitmap.createBitmap(Math.max(1, (int) (w.getWidth() * scale)), Math.max(1, (int) (w.getHeight() * scale)), Bitmap.Config.RGB_565);
            Canvas c = new Canvas(b);
            c.scale(scale, scale);
            c.translate(-w.getScrollX(), -w.getScrollY());
            w.draw(c);
            // a page that hasn't painted yet draws as solid black: keep the last good preview instead
            if (blank(b) && (thumbs.containsKey(tabId) || thumbFile(tabId).exists())) return;
            // Don't recycle the old preview: a closing tab overview may still be drawing it while it fades out.
            // It's freed automatically once nothing shows it.
            thumbs.put(tabId, b);
            saveThumb(tabId, b);
        } catch (Throwable ignored) {}
    }

    /**
     * A sharper preview of the page on screen, straight from the screen (PixelCopy): taken a moment after a page
     * finishes loading, so every tab has a real preview in the overview, not just the ones you've switched away from.
     */
    void snapshotLater(final String tabId) {
        final String token = ("thumb:" + tabId).intern();   // same object each time, so a newer load replaces the pending one
        a.ui.removeCallbacksAndMessages(token);
        a.ui.postAtTime(new Runnable() {
            public void run() {
                Store.Tab cur = a.currentTab();
                WebView w = a.webviews.get(tabId);
                if (cur == null || !cur.id.equals(tabId) || w == null || !w.isShown() || !a.overlays.isEmpty() || !a.activityResumed) return;
                if (w.getWidth() == 0 || w.getHeight() == 0) return;
                int[] loc = new int[2];
                w.getLocationInWindow(loc);
                final Bitmap b = Bitmap.createBitmap(Math.max(1, (int) (w.getWidth() * 0.35f)), Math.max(1, (int) (w.getHeight() * 0.35f)), Bitmap.Config.ARGB_8888);
                try {
                    android.view.PixelCopy.request(a.getWindow(), new android.graphics.Rect(loc[0], loc[1], loc[0] + w.getWidth(), loc[1] + w.getHeight()), b,
                            new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                                public void onPixelCopyFinished(int result) {
                                    if (result != android.view.PixelCopy.SUCCESS || blank(b)) { captureThumb(tabId); return; }
                                    thumbs.put(tabId, b);
                                    saveThumb(tabId, b);
                                }
                            }, a.ui);
                } catch (Throwable e) { captureThumb(tabId); }
            }
        }, token, android.os.SystemClock.uptimeMillis() + 1400);
    }

    /** Nearly all one dark colour: the page hadn't drawn yet. */
    static boolean blank(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), dark = 0, n = 0;
        for (int y = h / 10; y < h; y += Math.max(1, h / 12))
            for (int x = w / 10; x < w; x += Math.max(1, w / 8)) {
                int p = b.getPixel(x, y);
                n++;
                if ((p >> 16 & 0xFF) < 8 && (p >> 8 & 0xFF) < 8 && (p & 0xFF) < 8) dark++;
            }
        return n > 0 && dark >= n * 0.97;
    }

    // previews are kept on disk, so they survive the app closing (never for private Spaces)

    File thumbFile(String tabId) { return new File(new File(a.getCacheDir(), "thumbs"), tabId + ".jpg"); }

    private void saveThumb(final String tabId, final Bitmap b) {
        Store.Tab t = a.store.findTab(tabId);
        Store.Space sp = t == null ? null : a.store.spaceOf(t);
        if (sp == null || sp.isPrivate) return;
        new Thread(new Runnable() {
            public void run() {
                try {
                    File f = thumbFile(tabId);
                    f.getParentFile().mkdirs();
                    java.io.FileOutputStream o = new java.io.FileOutputStream(f);
                    b.compress(Bitmap.CompressFormat.JPEG, 72, o);
                    o.close();
                } catch (Throwable ignored) {}
            }
        }, "thumb").start();
    }

    /** The preview for a tab: from memory, or from disk after a restart. */
    Bitmap thumb(String tabId) {
        Bitmap b = thumbs.get(tabId);
        if (b != null && !b.isRecycled()) return b;
        File f = thumbFile(tabId);
        if (!f.exists()) return null;
        try { b = android.graphics.BitmapFactory.decodeFile(f.getPath()); } catch (Throwable e) { b = null; }
        if (b != null) thumbs.put(tabId, b);
        return b;
    }

    void forgetThumb(String tabId) {
        thumbs.remove(tabId);
        thumbFile(tabId).delete();
    }

    /** Previews of tabs that no longer exist are cleared away now and then. */
    void tidyThumbs() {
        final java.util.Set<String> live = new java.util.HashSet<>();
        for (Store.Space sp : a.store.spaces) for (Store.Tab t : sp.tabs) live.add(t.id);
        new Thread(new Runnable() {
            public void run() {
                File[] fs = new File(a.getCacheDir(), "thumbs").listFiles();
                if (fs == null) return;
                for (File f : fs) if (!live.contains(f.getName().replace(".jpg", ""))) f.delete();
            }
        }, "thumb-tidy").start();
    }

    /**
     * Safari's tab overview: a "Search Tabs" field, a grid of rounded page previews with the title underneath,
     * and a bottom bar with  +  ·  "N Tabs ⌄" (switch Space, close all)  ·  Done.
     */
    /** Set when the overview is rebuilt in place (a tab was closed), so it doesn't replay its entrance. */
    private boolean overviewQuiet, rebuilding;

    private ScrollView ovScroll;
    private EditText ovFind;
    /** Carried across a rebuild, so closing a tab doesn't clear your search or jump the grid back. */
    private String keepQuery;
    private int keepScroll = -1;

    private void rebuildOverview(View p) {
        overviewQuiet = true;
        rebuilding = true;
        keepQuery = ovFind == null ? null : ovFind.getText().toString();
        keepScroll = ovScroll == null ? -1 : ovScroll.getScrollY();
        a.removeOverlayNow(p);
        tabOverview();
    }

    /** The tabs the overview shows, in its order (pinned first), filtered by the search. */
    private List<Store.Tab> overviewTabs(Store.Space s, String q) {
        List<Store.Tab> list = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) for (Store.Tab t : s.tabs) {
            if (t.pinned != (pass == 0)) continue;
            if (q.isEmpty() || (Ui.prettyName(t.title, t.url) + " " + t.url).toLowerCase(java.util.Locale.ROOT).contains(q)) list.add(t);
        }
        return list;
    }

    /** Tapping a tab zooms into it: the grid grows around the card you picked and fades, revealing the page. */
    private void zoomInto(final View p, View card, final Store.Tab t) {
        if (!Ui.rich()) { a.removeOverlay(p); a.selectTab(t); return; }
        int[] cl = new int[2], pl = new int[2];
        card.getLocationOnScreen(cl);
        p.getLocationOnScreen(pl);
        float cx = cl[0] - pl[0] + card.getWidth() / 2f, cy = cl[1] - pl[1] + card.getHeight() / 2f;
        float k = Math.max(p.getWidth() / (float) Math.max(1, card.getWidth()), p.getHeight() / (float) Math.max(1, card.getHeight()));
        p.setPivotX(cx);
        p.setPivotY(cy);
        p.setClickable(false);
        a.quietSwitch = true;
        a.selectTab(t);
        a.quietSwitch = false;
        card.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        p.animate().scaleX(k).scaleY(k).alpha(0f).setDuration(Ui.d(360)).setInterpolator(Ui.iosEase())
                .withEndAction(new Runnable() { public void run() { a.removeOverlayNow(p); p.setScaleX(1f); p.setScaleY(1f); } }).start();
    }

    void tabOverview() {
        Store.Tab cur = a.currentTab();
        if (cur != null) captureThumb(cur.id);
        final LinearLayout p = Ui.col(a);
        p.setTag("overview");
        p.setBackgroundColor(Panels.safariBgColor());
        p.setClickable(true);
        final Store.Space s = a.store.space();

        final EditText find = new EditText(a);
        find.setHint("Search tabs");
        find.setSingleLine(true);
        find.setTextSize(16);
        find.setTextColor(Ui.TEXT);
        find.setHintTextColor(Ui.MUTED);
        find.setBackground(Ui.round(Ui.dark ? 0xFF2C2C2E : 0xFFE3E3E8, 11));
        find.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        find.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        final String carried = keepQuery;
        keepQuery = null;
        if (carried != null && !carried.isEmpty()) find.setText(carried);
        ovFind = find;
        // folded, one-handed: the search sits just above the bottom bar, in reach of your thumb (Safari on iPhone)
        final boolean findLow = !a.wide;
        LinearLayout head = Ui.col(a);
        head.setPadding(Ui.dp(16), findLow ? Ui.dp(4) : Ui.dp(12), Ui.dp(16), findLow ? Ui.dp(2) : Ui.dp(6));
        head.addView(find, Ui.lp(-1, Ui.dp(40)));
        if (s.isPrivate) {
            TextView pv = Ui.text(a, "Private · these tabs aren't saved in your history", 13, Ui.dark ? 0xFFCDB8FF : 0xFF5B3FA8, true);
            pv.setGravity(Gravity.CENTER);
            pv.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(10));
            pv.setBackgroundColor(Ui.dark ? 0xFF2E2441 : 0xFFEDE6FA);
            p.addView(pv, Ui.lp(-1, -2));
        }
        // the search shows once there are enough tabs to look through (or you were already searching)
        boolean showFind = s.tabs.size() > 4 || find.getText().length() > 0;
        if (showFind && !findLow) p.addView(head);

        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        ovScroll = sv;
        final LinearLayout grid = Ui.col(a);
        grid.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(24));
        sv.addView(grid);
        p.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        if (showFind && findLow) p.addView(head);
        final ScrollView psv = sv;
        sv.setOnTouchListener(new View.OnTouchListener() {   // pull down at the top to close, like iOS
            float y0 = -1;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: y0 = psv.getScrollY() == 0 ? e.getRawY() : -1; break;
                    case MotionEvent.ACTION_MOVE:
                        if (y0 < 0) break;
                        if (psv.getScrollY() > 0) { y0 = -1; p.setTranslationY(0); break; }
                        float dy = e.getRawY() - y0;
                        if (dy > 0) { p.setTranslationY(dy * 0.45f); p.setAlpha(1f - Math.min(0.4f, dy / 1500f)); }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (y0 >= 0 && e.getRawY() - y0 > Ui.dp(160)) { a.removeOverlay(p); }
                        else p.animate().translationY(0).alpha(1f).setDuration(Ui.d(300)).setInterpolator(Ui.spring()).start();
                        y0 = -1;
                        break;
                }
                return false;
            }
        });
        final Runnable[] fill = new Runnable[1];
        fill[0] = new Runnable() {
            public void run() {
                fillOverview(grid, p, find.getText().toString().trim().toLowerCase(java.util.Locale.ROOT));
            }
        };
        fill[0].run();
        if (!overviewQuiet) Ui.stagger(grid, 6, 45, 60);   // rows of tabs settle in one after another
        overviewQuiet = false;
        final ScrollView fsv = sv;
        final Store.Tab curT = cur;
        final int keptScroll = keepScroll;
        keepScroll = -1;
        sv.post(new Runnable() {
            public void run() {
                // rebuilt after closing a tab: stay exactly where you were
                if (keptScroll >= 0) { fsv.scrollTo(0, keptScroll); return; }
                // start where you are, like Safari: the current tab in view (counted in the grid's own order, pinned first)
                int idx = curT == null ? -1 : overviewTabs(s, find.getText().toString().trim().toLowerCase(java.util.Locale.ROOT)).indexOf(curT);
                int cols = Math.max(2, Math.min(5, a.getResources().getConfiguration().screenWidthDp / 190));
                if (idx < 0 || grid.getChildCount() == 0) return;
                View r = grid.getChildAt(Math.min(grid.getChildCount() - 1, idx / cols));
                fsv.scrollTo(0, Math.max(0, r.getTop() - fsv.getHeight() / 3));
            }
        });
        find.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence x, int st, int c, int af) {}
            public void onTextChanged(CharSequence x, int st, int b, int c) {}
            public void afterTextChanged(android.text.Editable e) { fill[0].run(); }
        });
        // the keyboard's Go key opens the first tab that matches
        final View fp = p;
        find.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                if (e != null && e.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;   // keyboard Enter: once
                String q = find.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                List<Store.Tab> hits = overviewTabs(s, q);
                if (q.isEmpty() || hits.isEmpty()) return true;
                a.hideKeyboard();
                a.removeOverlay(fp);
                a.selectTab(hits.get(0));
                return true;
            }
        });

        // bottom bar
        LinearLayout bottom = Ui.row(a);
        bottom.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(10), Ui.dp(10));
        ImageButton plus = Ui.iconButton(a, R.drawable.ic_plus, a.accent(), 0, 48, "New tab");
        Panels.click(plus, new Runnable() { public void run() { a.removeOverlay(p); a.newTab(); } });
        Panels.longClick(plus, new Runnable() { public void run() { a.removeOverlay(p); a.panels.newTabMenu(); } });
        bottom.addView(plus);
        LinearLayout mid = Ui.row(a);
        mid.setGravity(Gravity.CENTER);
        TextView count = Ui.text(a, (s.isPrivate ? "Private · " : "") + s.tabs.size() + (s.tabs.size() == 1 ? " Tab" : " Tabs") + (a.store.spaces.size() > 1 ? " · " + s.name : ""), 16, Ui.TEXT, true);
        mid.addView(count);
        ImageView chev = Ui.icon(a, R.drawable.ic_forward, Ui.MUTED, 13);
        chev.setRotation(90);
        FrameLayout cf = new FrameLayout(a);
        cf.addView(chev, Ui.flp(Ui.dp(13), Ui.dp(13), Gravity.CENTER));
        mid.addView(cf, Ui.lp(Ui.dp(22), Ui.dp(22)));
        mid.setBackground(Ui.ripple(Ui.round(0x00000000, 12)));
        mid.setContentDescription("Spaces and tab options");
        Panels.click(mid, new Runnable() { public void run() { overviewMenu(p, s); } });
        bottom.addView(mid, new LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
        TextView done = Ui.text(a, "Done", 16, a.accent(), true);
        done.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(8), Ui.dp(12));
        Panels.click(done, new Runnable() { public void run() { a.removeOverlay(p); } });
        bottom.addView(done);
        p.addView(bottom);
        a.pushOverlay(p);
        if (rebuilding) { rebuilding = false; return; }   // rebuilt in place after closing a tab: no entrance
        p.setAlpha(0f);
        p.setScaleX(Ui.rich() ? 1.1f : 1.03f);
        p.setScaleY(Ui.rich() ? 1.1f : 1.03f);
        p.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Ui.d(420)).setInterpolator(Ui.spring()).start();
    }

    private void fillOverview(LinearLayout grid, final View p, String q) {
        grid.removeAllViews();
        final Store.Space s = a.store.space();
        Store.Tab cur = a.currentTab();
        int cols = Math.max(2, Math.min(5, a.getResources().getConfiguration().screenWidthDp / 190));
        float ratio = Math.max(1.1f, Math.min(1.9f, (float) a.root.getHeight() / Math.max(1, a.root.getWidth())));
        int cardW = (a.getResources().getDisplayMetrics().widthPixels - Ui.dp(32) - Ui.dp(14) * (cols - 1)) / cols;
        int thumbH = (int) (cardW * Math.min(ratio, 1.45f));
        List<Store.Tab> list = overviewTabs(s, q);   // pinned tabs first
        if (list.isEmpty()) {
            TextView none = Ui.text(a, "No tabs match", 15, Ui.MUTED, false);
            none.setGravity(Gravity.CENTER);
            none.setPadding(0, Ui.dp(40), 0, 0);
            grid.addView(none, Ui.lp(-1, -2));
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < list.size(); i++) {
            final Store.Tab t = list.get(i);
            if (i % cols == 0) { row = Ui.row(a); row.setGravity(Gravity.TOP); grid.addView(row, Ui.margins(Ui.lp(-1, -2), 0, i == 0 ? 0 : 18, 0, 0)); }
            boolean active = t == cur;
            boolean home = Store.HOME.equals(t.url);
            LinearLayout card = Ui.col(a);
            FrameLayout shot = new FrameLayout(a);
            shot.setBackground(active && Ui.style == Ui.LIQUID ? new Ui.GlassShape(Ui.dark ? 0xFF2C2C2E : 0xFFFFFFFF, Ui.dp(16 * Ui.cornerScale), 0, true)
                    : active ? Ui.roundStroke(Ui.dark ? 0xFF2C2C2E : 0xFFFFFFFF, 16 * Ui.cornerScale, a.accent(), 3f) : Ui.round(Ui.dark ? 0xFF2C2C2E : 0xFFFFFFFF, 16 * Ui.cornerScale));
            shot.setClipToOutline(true);
            shot.setElevation(Ui.dp(active ? 6 : 2));
            int inset = active ? Ui.dp(3) : 0;
            shot.setPadding(inset, inset, inset, inset);
            Bitmap fav = a.favicons.get(Ui.host(t.url));
            Bitmap th = thumb(t.id);
            if (th != null && !th.isRecycled()) {
                ImageView iv = new ImageView(a);
                iv.setImageBitmap(th);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setClipToOutline(true);
                iv.setBackground(Ui.round(0xFF000000, 13 * Ui.cornerScale));
                shot.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            } else if (home) {
                shot.addView(Ui.icon(a, R.drawable.ic_plus, Ui.MUTED, 30), Ui.flp(Ui.dp(30), Ui.dp(30), Gravity.CENTER));
            } else if (fav != null) {
                ImageView iv = new ImageView(a);
                iv.setImageBitmap(fav);
                shot.addView(iv, Ui.flp(Ui.dp(40), Ui.dp(40), Gravity.CENTER));
            } else shot.addView(Ui.letterTile(a, Ui.host(t.url), 44, 14), Ui.flp(Ui.dp(44), Ui.dp(44), Gravity.CENTER));
            if (t.pinned) {
                TextView pb = Ui.text(a, "📌", 12, 0xFFFFFFFF, false);
                pb.setGravity(Gravity.CENTER);
                pb.setBackground(Ui.round(0x99000000, 12));
                FrameLayout.LayoutParams pl = Ui.flp(Ui.dp(24), Ui.dp(24), Gravity.BOTTOM | Gravity.START);
                pl.setMargins(Ui.dp(7), 0, 0, Ui.dp(7));
                shot.addView(pb, pl);
            }
            if (a.mediaPlaying.containsKey(t.id)) {
                // playing (or muted) media
                TextView mb = Ui.text(a, a.mutedTabs.contains(t.id) ? "🔇" : "🔊", 12, 0xFFFFFFFF, false);
                mb.setGravity(Gravity.CENTER);
                mb.setBackground(Ui.round(0x99000000, 12));
                FrameLayout.LayoutParams ml = Ui.flp(Ui.dp(24), Ui.dp(24), Gravity.TOP | Gravity.START);
                ml.setMargins(Ui.dp(7), Ui.dp(7), 0, 0);
                shot.addView(mb, ml);
            }
            // close badge, top right
            TextView x = Ui.text(a, "×", 15, 0xFFFFFFFF, true);
            x.setGravity(Gravity.CENTER);
            x.setIncludeFontPadding(false);
            x.setBackground(Ui.round(0x99000000, 12));
            x.setContentDescription("Close " + (home ? "new tab" : Ui.prettyName(t.title, t.url)));
            final View fcard = card;
            // the badge stays small, but the spot you can tap is a comfortable 40dp (it was just the 24dp circle)
            FrameLayout xHit = new FrameLayout(a);
            xHit.setContentDescription(x.getContentDescription());
            x.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            xHit.setForeground(new android.graphics.drawable.ColorDrawable(0));   // no square ripple around the round badge
            Panels.click(xHit, new Runnable() {
                public void run() {
                    // the card shrinks away, then the grid closes the gap
                    fcard.animate().scaleX(0.82f).scaleY(0.82f).alpha(0f).setDuration(Ui.d(200)).setInterpolator(Ui.iosOut())
                            .withEndAction(new Runnable() { public void run() { a.closeTab(t); rebuildOverview(p); } }).start();
                }
            });
            xHit.addView(x, Ui.flp(Ui.dp(24), Ui.dp(24), Gravity.TOP | Gravity.END));
            xHit.setPadding(0, Ui.dp(7), Ui.dp(7), 0);
            xHit.setClipToPadding(false);
            shot.addView(xHit, Ui.flp(Ui.dp(40), Ui.dp(40), Gravity.TOP | Gravity.END));
            card.addView(shot, Ui.lp(-1, thumbH));
            // title under the preview
            LinearLayout cap = Ui.row(a);
            cap.setGravity(Gravity.CENTER);
            cap.setPadding(Ui.dp(4), Ui.dp(8), Ui.dp(4), 0);
            if (fav != null && !home) { ImageView iv = new ImageView(a); iv.setImageBitmap(fav); cap.addView(iv, Ui.lp(Ui.dp(14), Ui.dp(14))); }
            TextView tt = Ui.single(Ui.text(a, home ? "New tab" : Ui.prettyName(t.title, t.url), 12.5f, Ui.TEXT, false));
            tt.setPadding(Ui.dp(6), 0, 0, 0);
            cap.addView(tt, Ui.lp(-2, -2));
            card.addView(cap, Ui.lp(-1, -2));
            final View zc = card;
            Panels.click(card, new Runnable() { public void run() { zoomInto(p, zc, t); } });
            Gestures.swipeAway(card, new Runnable() { public void run() { a.closeTab(t); rebuildOverview(p); } }, true);
            Panels.longClick(card, new Runnable() { public void run() { a.removeOverlay(p); a.panels.tabMenu(t); } });
            row.addView(card, Ui.margins(new LinearLayout.LayoutParams(0, -2, 1f), i % cols == 0 ? 0 : 7, 0, i % cols == cols - 1 ? 0 : 7, 0));
        }
        if (row != null) for (int k = list.size() % cols; k != 0 && k < cols; k++) row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
    }

    /** The "N Tabs ⌄" menu: switch Space, new Space, close all. */
    private void overviewMenu(final View p, final Store.Space s) {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        for (int i = 0; i < a.store.spaces.size(); i++) {
            final int idx = i;
            Store.Space x = a.store.spaces.get(i);
            boolean locked = x.locked && !a.unlocked.contains(x.id);
            labels.add((i == a.store.currentSpace ? "✓  " : "      ") + (locked ? "🔒 " : "") + x.name + "  (" + x.tabs.size() + ")");
            acts.add(new Runnable() { public void run() { a.removeOverlayNow(p); a.switchSpace(idx); if (a.store.currentSpace == idx) tabOverview(); } });
        }
        if (!a.store.archive.isEmpty()) {
            labels.add("Recently closed…");
            acts.add(new Runnable() {
                public void run() {
                    final List<Store.Item> items = new ArrayList<>(a.store.archive.subList(0, Math.min(10, a.store.archive.size())));
                    String[] names = new String[items.size()];
                    for (int i = 0; i < names.length; i++) names[i] = Ui.prettyName(items.get(i).title, items.get(i).url);
                    dialog().setTitle("Recently closed").setItems(names, new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { a.store.archive.remove(items.get(w)); a.removeOverlayNow(p); a.openTab(items.get(w).url, false); }
                    }).show();
                }
            });
        }
        labels.add("Tabs on your other devices…");
        acts.add(new Runnable() { public void run() { a.removeOverlayNow(p); a.panels.otherDevices(); } });
        labels.add("New Space…");
        acts.add(new Runnable() { public void run() { a.removeOverlay(p); a.panels.newSpacePublic(); } });
        labels.add("Close all tabs");
        acts.add(new Runnable() {
            public void run() {
                if (s.tabs.size() <= 1) { closeAll(); a.removeOverlay(p); return; }
                dialog().setTitle("Close all " + s.tabs.size() + " tabs in " + s.name + "?").setMessage("Pinned tabs stay. Closed tabs go to the Archive.")
                        .setPositiveButton("Close all", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { closeAll(); a.removeOverlay(p); } })
                        .setNegativeButton("Cancel", null).show();
            }
        });
        dialog().setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { acts.get(w).run(); }
        }).show();
    }

    void closeAll() {
        Store.Space s = a.store.space();
        final List<String> back = new ArrayList<>();
        for (Store.Tab t : s.tabs) if (!t.pinned && !Store.HOME.equals(t.url)) back.add(t.url);
        if (!back.isEmpty()) a.ui.postDelayed(new Runnable() {
            public void run() {
                a.panels.snackbar("Closed " + back.size() + (back.size() == 1 ? " tab" : " tabs"), "Undo", new Runnable() {
                    public void run() { for (String u : back) a.openTab(u, true); a.refreshChrome(); }
                });
            }
        }, 300);
        for (Store.Tab t : new ArrayList<>(s.tabs)) {
            if (t.pinned) continue;
            if (!s.isPrivate && !Store.HOME.equals(t.url))
                a.store.archive.add(0, new Store.Item(Ui.prettyName(t.title, t.url), t.url, s.name, System.currentTimeMillis()));
            s.tabs.remove(t);
            a.destroyWebView(t.id);
            forgetThumb(t.id);
        }
        Store.Tab n = a.store.newTab(s, Store.HOME);
        a.paneTab[0] = n.id;
        a.paneTab[1] = null;
        a.layoutChrome();
    }

    void closeOthers(Store.Tab keep) {
        Store.Space s = a.store.spaceOf(keep);
        if (s == null) return;
        for (Store.Tab t : new ArrayList<>(s.tabs)) {
            if (t == keep || t.pinned) continue;
            if (!s.isPrivate && !Store.HOME.equals(t.url))
                a.store.archive.add(0, new Store.Item(Ui.prettyName(t.title, t.url), t.url, s.name, System.currentTimeMillis()));
            s.tabs.remove(t);
            a.destroyWebView(t.id);
            forgetThumb(t.id);
        }
        s.currentTab = keep.id;
        a.paneTab[0] = keep.id;
        a.paneTab[1] = null;
        a.layoutChrome();
    }

    // ================================================================== keyboard shortcuts (tablets, keyboards, DeX)

    boolean onKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        int k = e.getKeyCode();
        WebView w = a.currentWebView();
        Store.Tab t = a.currentTab();
        if (e.isCtrlPressed()) {
            switch (k) {
                case KeyEvent.KEYCODE_T:
                    if (e.isShiftPressed()) a.reopenClosedTab(); else a.newTab();
                    return true;
                case KeyEvent.KEYCODE_W: if (t != null) a.closeTab(t); return true;
                case KeyEvent.KEYCODE_A: if (e.isShiftPressed()) { a.assistant.open(null, null); return true; } break;
                case KeyEvent.KEYCODE_M: if (t != null && a.mediaPlaying.containsKey(t.id)) a.setMuted(t, !a.mutedTabs.contains(t.id)); return true;
                case KeyEvent.KEYCODE_GRAVE: a.previousTab(); return true;
                case KeyEvent.KEYCODE_L:
                case KeyEvent.KEYCODE_K: a.panels.commandBar(a.panels.editableUrl()); return true;
                case KeyEvent.KEYCODE_R: if (w != null) w.reload(); return true;
                case KeyEvent.KEYCODE_F: a.panels.findBar(); return true;
                case KeyEvent.KEYCODE_D: a.panels.toggleBookmark(); return true;
                case KeyEvent.KEYCODE_P: a.print(); return true;
                case KeyEvent.KEYCODE_S: if (e.isShiftPressed()) a.toggleSidebar(); else a.saveOffline(); return true;
                case KeyEvent.KEYCODE_B: a.toggleSidebar(); return true;
                case KeyEvent.KEYCODE_H: a.panels.libraryPage(3); return true;
                case KeyEvent.KEYCODE_J: a.panels.libraryPage(0); return true;
                case KeyEvent.KEYCODE_COMMA: a.panels.settingsPage(); return true;
                case KeyEvent.KEYCODE_BACKSLASH: if (a.wide) a.toggleSplit(); return true;
                case KeyEvent.KEYCODE_TAB: a.switchTabRelative(e.isShiftPressed() ? -1 : 1); return true;
                case KeyEvent.KEYCODE_PAGE_UP: a.switchTabRelative(-1); return true;
                case KeyEvent.KEYCODE_PAGE_DOWN: a.switchTabRelative(1); return true;
                // Safari's ⌘[ and ⌘]: back and forward
                case KeyEvent.KEYCODE_LEFT_BRACKET: a.toolbarBack(); return true;
                case KeyEvent.KEYCODE_RIGHT_BRACKET: if (w != null && w.canGoForward()) w.goForward(); return true;
                case KeyEvent.KEYCODE_N: if (e.isShiftPressed()) a.extras.openPrivateTab(Store.HOME); else a.newTab(); return true;
                case KeyEvent.KEYCODE_EQUALS:
                case KeyEvent.KEYCODE_PLUS: if (w != null) w.zoomIn(); return true;
                case KeyEvent.KEYCODE_MINUS: if (w != null) w.zoomOut(); return true;
            }
            if (k >= KeyEvent.KEYCODE_1 && k <= KeyEvent.KEYCODE_9) {
                List<Store.Tab> tabs = a.store.space().tabs;
                int idx = k == KeyEvent.KEYCODE_9 ? tabs.size() - 1 : k - KeyEvent.KEYCODE_1;
                if (idx >= 0 && idx < tabs.size()) a.selectTab(tabs.get(idx));
                return true;
            }
        }
        if (e.isAltPressed() && w != null) {
            // the same Back as the toolbar: skips redirect hops, and returns to the app that sent the link
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && (w.canGoBack() || a.returnOpener() != null || a.openerTab() != null)) { a.toolbarBack(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && w.canGoForward()) { w.goForward(); return true; }
        }
        if (k == KeyEvent.KEYCODE_F5 && w != null) { w.reload(); return true; }
        return false;
    }

    // ================================================================== developer tools

    void devTools() {
        WebView w = a.currentWebView();
        if (w == null) { a.toast("Open a page first"); return; }
        if (erudaJs == null) {
            try { erudaJs = new String(Ext.readAll(a.getAssets().open("eruda.js")), "UTF-8"); } catch (Exception e) { return; }
        }
        w.evaluateJavascript("(function(){if(!window.eruda){" + erudaJs + "\n;eruda.init({defaults:{displaySize:55,theme:'" + (Ui.dark ? "Dark" : "Light") + "'}});}eruda.show();})()", null);
        a.toast("Developer tools: tap the gear button on the page");
    }

    void viewSource() {
        final WebView w = a.currentWebView();
        final Store.Tab t = a.currentTab();
        if (w == null || t == null) return;
        w.evaluateJavascript("(function(){var d=document.doctype;return (d?'<!DOCTYPE '+d.name+'>\\n':'')+document.documentElement.outerHTML;})()", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                try {
                    String src = new JSONArray("[" + v + "]").getString(0);
                    showSource(Ui.host(t.url), src);
                } catch (Exception e) {
                    a.toast("Couldn't read this page's source");
                }
            }
        });
    }

    private void showSource(String host, String src) {
        final LinearLayout p = Ui.col(a);
        p.setBackgroundColor(Ui.BG);
        p.setClickable(true);
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(8), Ui.dp(6));
        ImageButton back = Ui.iconButton(a, R.drawable.ic_back, Ui.TEXT, 0, 48, "Back");
        Panels.click(back, new Runnable() { public void run() { a.removeOverlay(p); } });
        head.addView(back);
        TextView title = Ui.single(Ui.text(a, "Source · " + host, 17, Ui.TEXT, true));
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        final String fsrc = src;
        ImageButton copy = Ui.iconButton(a, R.drawable.ic_copy, Ui.TEXT2, 0, 44, "Copy source");
        Panels.click(copy, new Runnable() { public void run() { a.copy(fsrc); a.toast("Copied " + fsrc.length() + " characters"); } });
        head.addView(copy);
        p.addView(head);
        WebView v = new WebView(a);
        v.getSettings().setJavaScriptEnabled(false);
        v.setBackgroundColor(Ui.BG);
        String hl = highlight(src.length() > 1_500_000 ? src.substring(0, 1_500_000) : src);
        String css = Ui.dark ? "body{background:#000;color:#d4d4d8}.t{color:#7cc7ff}.a{color:#9cdcfe}.s{color:#ce9178}.c{color:#6a9955}"
                : "body{background:#fff;color:#1f1f23}.t{color:#0550ae}.a{color:#7d4e00}.s{color:#0a3069}.c{color:#57606a}";
        v.loadDataWithBaseURL(null, "<meta name=viewport content='width=device-width'><style>" + css
                + "body{margin:0;padding:12px;font:12px/1.5 monospace;white-space:pre-wrap;word-break:break-all}</style><body>" + hl, "text/html", "utf-8", null);
        p.addView(v, new LinearLayout.LayoutParams(-1, 0, 1f));
        p.setTag(new Object[]{"src", v});
        a.pushOverlay(p);
    }

    static String highlight(String src) {
        StringBuilder out = new StringBuilder(src.length() + src.length() / 3);
        Matcher m = Pattern.compile("(<!--[\\s\\S]*?-->)|(</?[a-zA-Z][\\w:-]*)|(\\s[\\w:-]+)(?==)|(\"[^\"]*\"|'[^']*')").matcher(src);
        int last = 0;
        while (m.find()) {
            out.append(esc(src.substring(last, m.start())));
            String cls = m.group(1) != null ? "c" : m.group(2) != null ? "t" : m.group(3) != null ? "a" : "s";
            out.append("<span class=").append(cls).append('>').append(esc(m.group())).append("</span>");
            last = m.end();
        }
        out.append(esc(src.substring(last)));
        return out.toString();
    }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    // ================================================================== user scripts (Greasemonkey / Tampermonkey style)

    static JSONObject parseUserScript(String src) {
        JSONObject o = new JSONObject();
        try {
            Matcher block = Pattern.compile("//\\s*==UserScript==([\\s\\S]*?)//\\s*==/UserScript==").matcher(src);
            if (!block.find()) return null;
            JSONArray match = new JSONArray(), include = new JSONArray(), exclude = new JSONArray(), grant = new JSONArray();
            Matcher line = Pattern.compile("//\\s*@(\\S+)\\s*(.*)").matcher(block.group(1));
            while (line.find()) {
                String k = line.group(1), v = line.group(2).trim();
                switch (k) {
                    case "name": if (!o.has("name")) o.put("name", v); break;
                    case "description": if (!o.has("description")) o.put("description", v); break;
                    case "version": o.put("version", v); break;
                    case "match": match.put(v); break;
                    case "include": include.put(v); break;
                    case "exclude": case "exclude-match": exclude.put(v); break;
                    case "run-at": o.put("runAt", v); break;
                    case "grant": grant.put(v); break;
                }
            }
            if (!o.has("name")) o.put("name", "User script");
            o.put("match", match).put("include", include).put("exclude", exclude).put("grant", grant)
                    .put("source", src).put("enabled", true).put("id", Integer.toHexString(o.optString("name").hashCode()));
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean usMatches(JSONObject s, String url) {
        JSONArray ex = s.optJSONArray("exclude");
        if (ex != null) for (int i = 0; i < ex.length(); i++) if (usPattern(ex.optString(i), url)) return false;
        JSONArray m = s.optJSONArray("match");
        if (m != null) for (int i = 0; i < m.length(); i++) if (Ext.matches(m.optString(i), url)) return true;
        JSONArray inc = s.optJSONArray("include");
        if (inc != null) for (int i = 0; i < inc.length(); i++) if (usPattern(inc.optString(i), url)) return true;
        return false;
    }

    private static boolean usPattern(String p, String url) {
        if (p.equals("*")) return true;
        if (p.length() > 2 && p.startsWith("/") && p.endsWith("/")) {
            try { return Pattern.compile(p.substring(1, p.length() - 1)).matcher(url).find(); } catch (Exception e) { return false; }
        }
        if (p.contains("://") && !p.contains("*.") && Ext.matches(p, url)) return true;
        return Ext.glob(p.replace("*.", "*"), url) || Ext.glob(p, url);
    }

    /** JavaScript for user scripts that apply to this page at this phase. */
    String userScriptsFor(String url, boolean start) {
        JSONArray all = a.store.userScripts;
        if (all.length() == 0 || url == null || !url.startsWith("http")) return null;
        StringBuilder b = null;
        for (int i = 0; i < all.length(); i++) {
            JSONObject s = all.optJSONObject(i);
            if (s == null || !s.optBoolean("enabled", true)) continue;
            boolean isStart = "document-start".equals(s.optString("runAt"));
            if (isStart != start || !usMatches(s, url)) continue;
            if (b == null) b = new StringBuilder();
            String id = JSONObject.quote(s.optString("id"));
            String info;
            try {
                info = new JSONObject().put("script", new JSONObject().put("name", s.optString("name")).put("version", s.optString("version")).put("namespace", "bastion"))
                        .put("scriptHandler", "Tern").put("version", "1.6").toString();
            } catch (Exception e) { info = "{}"; }
            b.append("(function(){var D=window.__bastionUS||(window.__bastionUS={});if(D[").append(id).append("])return;D[").append(id).append("]=1;")
                    .append("var P='__gm_'+").append(id).append("+'_';")
                    .append("function gv(k,d){try{var v=localStorage.getItem(P+k);return v===null?d:JSON.parse(v);}catch(e){return d;}}")
                    .append("function sv(k,v){try{localStorage.setItem(P+k,JSON.stringify(v));}catch(e){}}")
                    .append("function dv(k){try{localStorage.removeItem(P+k);}catch(e){}}")
                    .append("function lv(){var o=[];try{for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);if(k.indexOf(P)===0)o.push(k.slice(P.length));}}catch(e){}return o;}")
                    .append("function as(css){var st=document.createElement('style');st.textContent=css;(document.head||document.documentElement).appendChild(st);return st;}")
                    .append("function xhr(d){var x=new XMLHttpRequest();x.open(d.method||'GET',d.url,true);if(d.headers)for(var h in d.headers)try{x.setRequestHeader(h,d.headers[h]);}catch(e){}")
                    .append("if(d.responseType)x.responseType=d.responseType;x.onload=function(){var r={status:x.status,statusText:x.statusText,responseText:x.responseType&&x.responseType!=='text'?'':x.responseText,response:x.response,responseHeaders:x.getAllResponseHeaders(),finalUrl:x.responseURL};d.onload&&d.onload(r);};")
                    .append("x.onerror=function(){d.onerror&&d.onerror({status:0});};x.send(d.data||null);return{abort:function(){x.abort();}};}")
                    .append("var GM_info=").append(info).append(";")
                    .append("var GM={info:GM_info,getValue:function(k,d){return Promise.resolve(gv(k,d));},setValue:function(k,v){sv(k,v);return Promise.resolve();},deleteValue:function(k){dv(k);return Promise.resolve();},listValues:function(){return Promise.resolve(lv());},")
                    .append("addStyle:function(c){return Promise.resolve(as(c));},openInTab:function(u){window.open(u,'_blank');return Promise.resolve();},setClipboard:function(t){return navigator.clipboard.writeText(t);},xmlHttpRequest:xhr,notification:function(t){alert(typeof t==='string'?t:t.text);}};")
                    .append("(function(unsafeWindow,GM,GM_info,GM_getValue,GM_setValue,GM_deleteValue,GM_listValues,GM_addStyle,GM_xmlhttpRequest,GM_openInTab,GM_setClipboard,GM_log,GM_registerMenuCommand){try{\n")
                    .append(s.optString("source"))
                    .append("\n}catch(e){console.error('[Tern user script] '+GM_info.script.name,e);}})(window,GM,GM_info,gv,sv,dv,lv,as,xhr,function(u){window.open(u,'_blank');},function(t){navigator.clipboard&&navigator.clipboard.writeText(t);},console.log.bind(console),function(){});})();\n");
        }
        return b == null ? null : b.toString();
    }

    void installUserScriptFromUrl(final String url) {
        a.toast("Fetching user script…");
        new Thread(new Runnable() {
            public void run() {
                String src = null;
                try { src = Shield.fetch(url); } catch (Exception ignored) {}
                final String s = src;
                a.ui.post(new Runnable() { public void run() { confirmUserScript(s); } });
            }
        }).start();
    }

    void confirmUserScript(String src) {
        final JSONObject s = src == null ? null : parseUserScript(src);
        if (s == null) { a.toast("That isn't a user script"); return; }
        StringBuilder sites = new StringBuilder();
        JSONArray[] lists = {s.optJSONArray("match"), s.optJSONArray("include")};
        for (JSONArray l : lists) if (l != null) for (int i = 0; i < l.length() && sites.length() < 300; i++) sites.append("\n• ").append(l.optString(i));
        dialog().setTitle("Install “" + s.optString("name") + "”?")
                .setMessage((s.optString("description").isEmpty() ? "" : s.optString("description") + "\n\n") + "Runs on:" + (sites.length() == 0 ? " no sites" : sites.toString())
                        + "\n\nOnly install scripts you trust — they can read and change these pages.")
                .setPositiveButton("Install", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        JSONArray keep = new JSONArray();
                        for (int i = 0; i < a.store.userScripts.length(); i++) {
                            JSONObject o = a.store.userScripts.optJSONObject(i);
                            if (o != null && !o.optString("id").equals(s.optString("id"))) keep.put(o);
                        }
                        keep.put(s);
                        a.store.userScripts = keep;
                        a.toast(s.optString("name") + " installed");
                        WebView cw = a.currentWebView();
                        if (cw != null) cw.reload();
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    void addUserScriptDialog() {
        final EditText e = new EditText(a);
        e.setHint("Paste a script URL (…user.js) or the script itself");
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        e.setMinLines(3);
        e.setGravity(Gravity.TOP);
        e.setTypeface(android.graphics.Typeface.MONOSPACE);
        e.setTextSize(13);
        FrameLayout f = new FrameLayout(a);
        f.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0);
        f.addView(e);
        dialog().setTitle("Add user script").setView(f)
                .setPositiveButton("Add", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String v = e.getText().toString().trim();
                        if (v.startsWith("http")) installUserScriptFromUrl(v); else confirmUserScript(v);
                    }
                })
                .setNeutralButton("Find scripts", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { a.closeOverlays(); a.openTab("https://greasyfork.org/", false); }
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ================================================================== element hiding (EasyList) + YouTube ad skipping

    private static volatile byte[] cosmeticBytes;

    WebResourceResponse serveRes(Uri u) {
        String p = u.getPath();
        if ("/cosmetic.css".equals(p)) {
            try {
                // kept in memory after the first page: no asset read per page
                if (cosmeticBytes == null) cosmeticBytes = Ext.readAll(a.getAssets().open("cosmetic.css"));
                WebResourceResponse r = new WebResourceResponse("text/css", "utf-8", new java.io.ByteArrayInputStream(cosmeticBytes));
                Map<String, String> h = new HashMap<>();
                h.put("Cache-Control", "max-age=86400");
                h.put("Access-Control-Allow-Origin", "*");
                r.setResponseHeaders(h);
                return r;
            } catch (Exception ignored) {}
        }
        return Ext.notFound();
    }

    private void loadSiteRules() {
        if (siteHide != null) return;
        siteHide = new HashMap<>();
        siteShow = new HashMap<>();
        new Thread(new Runnable() {
            public void run() {
                Map<String, String> hide = new HashMap<>(), show = new HashMap<>();
                try {
                    JSONObject o = new JSONObject(new String(Ext.readAll(a.getAssets().open("cosmetic.json")), "UTF-8"));
                    fill(o.optJSONObject("s"), hide, "{display:none!important}");
                    fill(o.optJSONObject("x"), show, "{display:revert!important}");
                } catch (Exception ignored) {}
                siteHide = hide;
                siteShow = show;
            }
        }).start();
    }

    private static void fill(JSONObject src, Map<String, String> into, String rule) {
        if (src == null) return;
        java.util.Iterator<String> it = src.keys();
        while (it.hasNext()) {
            String d = it.next();
            JSONArray sels = src.optJSONArray(d);
            if (sels == null) continue;
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < sels.length(); i++) b.append(sels.optString(i)).append(rule);
            into.put(d, b.toString());
        }
    }

    /** Element-hiding JavaScript for a page: shared EasyList stylesheet plus this site's own rules. */
    String cosmeticJs(String host) {
        if (!a.store.cosmetic || a.store.shieldLevel == 0 || a.store.shieldAllow.contains(host)) return null;
        loadSiteRules();
        StringBuilder site = new StringBuilder();
        String h = host;
        int guard = 0;
        while (h != null && guard++ < 6) {
            String x = siteHide.get(h);
            if (x != null) site.append(x);
            String y = siteShow.get(h);
            if (y != null) site.append(y);
            int dot = h.indexOf('.');
            h = dot < 0 || h.indexOf('.', dot + 1) < 0 ? null : h.substring(dot + 1);
        }
        StringBuilder js = new StringBuilder("(function(){if(!document.getElementById('__bx_cos')){var l=document.createElement('link');l.id='__bx_cos';l.rel='stylesheet';l.href='https://")
                .append(RES_HOST).append("/cosmetic.css';(document.head||document.documentElement).appendChild(l);}");
        if (site.length() > 0) js.append("var s=document.getElementById('__bx_cos2')||document.createElement('style');s.id='__bx_cos2';s.textContent=")
                .append(JSONObject.quote(site.toString())).append(";(document.head||document.documentElement).appendChild(s);");
        js.append("})();");
        if (a.store.ytSkip && (host.endsWith("youtube.com"))) js.append(youtubeJs());
        return js.toString();
    }

    String youtubeJs() {
        if (ytJs == null) {
            try { ytJs = new String(Ext.readAll(a.getAssets().open("youtube.js")), "UTF-8"); } catch (Exception e) { ytJs = ""; }
        }
        return ytJs;
    }

    // ================================================================== downloads: blob:/data: files, progress

    final class DownloadBridge {
        @JavascriptInterface
        public void save(final String dataUrl, final String name) {
            a.ui.post(new Runnable() { public void run() { saveDataUrl(dataUrl, name); } });
        }

        @JavascriptInterface
        public void fail(final String why) {
            a.ui.post(new Runnable() { public void run() { a.toast("Download failed: " + why); } });
        }
    }

    /** Downloads made by page scripts (blob: links) are read in the page and saved here. */
    void blobDownload(String url, String cd, String mime) {
        WebView w = a.currentWebView();
        String name = android.webkit.URLUtil.guessFileName(url, cd, mime);
        if (name.endsWith(".bin") && mime != null) {
            String ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            if (ext != null) name = name.substring(0, name.length() - 4) + "." + ext;
        }
        if (url.startsWith("data:")) { saveDataUrl(url, name); return; }
        if (w == null) return;
        a.toast("Saving " + name);
        w.evaluateJavascript("(function(){fetch(" + JSONObject.quote(url) + ").then(function(r){return r.blob();}).then(function(b){var f=new FileReader();"
                + "f.onload=function(){BastionDl.save(f.result," + JSONObject.quote(name) + ");};f.onerror=function(){BastionDl.fail('read error');};f.readAsDataURL(b);})"
                + ".catch(function(e){BastionDl.fail(String(e));});})()", null);
    }

    void saveDataUrl(String dataUrl, String name) {
        try {
            int comma = dataUrl.indexOf(',');
            String meta = dataUrl.substring(5, comma);
            String mime = meta.split(";")[0];
            if (mime.isEmpty()) mime = "application/octet-stream";
            byte[] bytes = meta.contains(";base64") ? Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
                    : Uri.decode(dataUrl.substring(comma + 1)).getBytes("UTF-8");
            Uri out = saveToDownloads(name, mime, bytes);
            a.store.downloads.add(0, new Store.Item(name, "local", out.toString() + "|" + mime, System.currentTimeMillis()));
            a.toast("Saved " + name + " to Downloads");
        } catch (Exception e) {
            a.toast("Couldn't save the file");
        }
    }

    Uri saveToDownloads(String name, String mime, byte[] bytes) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, mime);
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri u = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            OutputStream o = a.getContentResolver().openOutputStream(u);
            o.write(bytes);
            o.close();
            return u;
        }
        File dir = a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        File f = new File(dir, name);
        FileOutputStream o = new FileOutputStream(f);
        o.write(bytes);
        o.close();
        return Uri.fromFile(f);
    }

    /** "45% · 3.2 MB of 7.0 MB", "Failed", "Paused" or the size, for the Library. */
    String downloadStatus(Store.Item it) {
        if ("local".equals(it.url)) return "Saved by page";
        try {
            android.app.DownloadManager dm = (android.app.DownloadManager) a.getSystemService(android.content.Context.DOWNLOAD_SERVICE);
            android.database.Cursor c = dm.query(new android.app.DownloadManager.Query().setFilterById(Long.parseLong(it.extra)));
            if (c == null || !c.moveToFirst()) { if (c != null) c.close(); return "Removed"; }
            int st = c.getInt(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS));
            long done = c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            long total = c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            c.close();
            switch (st) {
                case android.app.DownloadManager.STATUS_SUCCESSFUL: return size(total) + " · " + Ui.host(it.url);
                case android.app.DownloadManager.STATUS_FAILED: return "Failed · tap to retry";
                case android.app.DownloadManager.STATUS_PAUSED: return "Paused · waiting for network";
                case android.app.DownloadManager.STATUS_PENDING: return "Starting…";
                default: return total > 0 ? (done * 100 / total) + "% · " + size(done) + " of " + size(total) : size(done) + " downloaded";
            }
        } catch (Exception e) {
            return Ui.host(it.url);
        }
    }

    static String size(long b) {
        if (b < 1024) return b + " B";
        if (b < 1048576) return String.format(Locale.UK, "%.0f KB", b / 1024f);
        if (b < 1073741824) return String.format(Locale.UK, "%.1f MB", b / 1048576f);
        return String.format(Locale.UK, "%.2f GB", b / 1073741824f);
    }

    // ================================================================== screenshots and QR codes

    void screenshot() {
        WebView w = a.currentWebView();
        Store.Tab t = a.currentTab();
        if (w == null || t == null || w.getWidth() == 0) { a.toast("Open a page first"); return; }
        try {
            Bitmap b = Bitmap.createBitmap(w.getWidth(), w.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.translate(-w.getScrollX(), -w.getScrollY());
            w.draw(c);
            Uri u = savePicture(b, "Tern " + Ui.host(t.url));
            showImage(b, "Screenshot saved to Pictures", u);
        } catch (Throwable e) {
            a.toast("Couldn't take a screenshot");
        }
    }

    Uri savePicture(Bitmap b, String name) throws Exception {
        String file = name.replaceAll("[^\\w .-]", "_") + " " + System.currentTimeMillis() + ".png";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, file);
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Tern");
            Uri u = a.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            OutputStream o = a.getContentResolver().openOutputStream(u);
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            o.close();
            return u;
        }
        File f = new File(a.getExternalFilesDir(Environment.DIRECTORY_PICTURES), file);
        FileOutputStream o = new FileOutputStream(f);
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        o.close();
        return Uri.fromFile(f);
    }

    void qrCode() {
        Store.Tab t = a.currentTab();
        if (t == null || Store.HOME.equals(t.url)) { a.toast("Open a page first"); return; }
        try {
            io.nayuki.qrcodegen.QrCode qr = io.nayuki.qrcodegen.QrCode.encodeText(t.url, io.nayuki.qrcodegen.QrCode.Ecc.MEDIUM);
            int border = 3, scale = 14, n = qr.size + border * 2;
            Bitmap b = Bitmap.createBitmap(n * scale, n * scale, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            Canvas c = new Canvas(b);
            Paint p = new Paint();
            p.setColor(0xFF000000);
            for (int y = 0; y < qr.size; y++) for (int x = 0; x < qr.size; x++)
                if (qr.getModule(x, y)) c.drawRect((x + border) * scale, (y + border) * scale, (x + border + 1) * scale, (y + border + 1) * scale, p);
            showImage(b, Ui.host(t.url), null);
        } catch (Exception e) {
            a.toast("This address is too long for a QR code");
        }
    }

    private void showImage(final Bitmap b, String caption, final Uri saved) {
        LinearLayout c = Ui.col(a);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView iv = new ImageView(a);
        iv.setImageBitmap(b);
        iv.setAdjustViewBounds(true);
        iv.setClipToOutline(true);
        iv.setBackground(Ui.round(0xFFFFFFFF, 18));
        int max = Math.min(a.root.getWidth() - Ui.dp(80), Ui.dp(420));
        c.addView(iv, Ui.lp(max, -2));
        TextView cap = Ui.text(a, caption, 13, Ui.MUTED, false);
        cap.setPadding(0, Ui.dp(12), 0, Ui.dp(4));
        c.addView(cap);
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(12), 0, 0);
        TextView share = Ui.pillButton(a, "Share", a.accent(), Ui.ON_ACCENT);
        Panels.click(share, new Runnable() {
            public void run() {
                try {
                    Uri u = saved != null ? saved : savePicture(b, "Tern QR");
                    Intent i = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    a.suppressLock = true;
                    a.startActivity(Intent.createChooser(i, "Share"));
                } catch (Exception e) { a.toast("Couldn't share"); }
            }
        });
        btns.addView(share, Ui.lp(Ui.dp(160), Ui.dp(46)));
        if (saved == null) {
            TextView save = Ui.pillButton(a, "Save", Ui.BG, Ui.TEXT);
            Panels.click(save, new Runnable() {
                public void run() { try { savePicture(b, "Tern QR"); a.toast("Saved to Pictures"); } catch (Exception e) { a.toast("Couldn't save"); } }
            });
            btns.addView(save, Ui.margins(Ui.lp(Ui.dp(120), Ui.dp(46)), 10, 0, 0, 0));
        }
        c.addView(btns);
        a.panels.sheet(c);
    }

    // ================================================================== web apps & launcher shortcuts

    /** Installs the current site as its own app on the home screen (opens without browser UI). */
    void installWebApp() {
        final Store.Tab t = a.currentTab();
        final WebView w = a.currentWebView();
        if (t == null || w == null || Store.HOME.equals(t.url)) { a.toast("Open a site first"); return; }
        w.evaluateJavascript("(function(){var m=document.querySelector('meta[name=theme-color]');var n=document.querySelector('meta[name=application-name]')||document.querySelector('meta[property=\"og:site_name\"]');"
                + "return JSON.stringify({color:m?m.content:'',name:n?n.content:'',title:document.title});})()", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                String name = Ui.host(t.url), color = "";
                try {
                    JSONObject o = new JSONObject(new JSONArray("[" + v + "]").getString(0));
                    if (!o.optString("name").isEmpty()) name = o.optString("name");
                    color = o.optString("color");
                } catch (Exception ignored) {}
                ShortcutManager sm = a.getSystemService(ShortcutManager.class);
                if (sm == null || !sm.isRequestPinShortcutSupported()) { a.toast("Your home screen doesn't support this"); return; }
                Intent open = new Intent(a, WebAppActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.parse(t.url))
                        .putExtra("name", name).putExtra("color", color);
                Bitmap icon = siteIcon(t.url);
                ShortcutInfo info = new ShortcutInfo.Builder(a, "app-" + Ui.host(t.url))
                        .setShortLabel(name.length() > 20 ? Ui.host(t.url) : name).setLongLabel(name)
                        .setIcon(Icon.createWithAdaptiveBitmap(icon)).setIntent(open).build();
                sm.requestPinShortcut(info, null);
                a.toast("Adding " + name + " to your home screen");
            }
        });
    }

    Bitmap siteIcon(String url) {
        Bitmap bm = Bitmap.createBitmap(288, 288, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Ui.tileColor(Ui.host(url)));
        cv.drawRect(0, 0, 288, 288, p);
        Bitmap fav = a.favicons.get(Ui.host(url));
        if (fav != null) cv.drawBitmap(fav, null, new android.graphics.RectF(92, 92, 196, 196), new Paint(Paint.FILTER_BITMAP_FLAG));
        else {
            p.setColor(0xFF0F1115);
            p.setTextSize(110);
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.CENTER);
            String h = Ui.host(url);
            cv.drawText(h.isEmpty() ? "?" : h.substring(0, 1).toUpperCase(), 144, 184, p);
        }
        return bm;
    }

    /** Long-press the app icon: New tab, Search by voice, Private Space, Bookmarks. */
    void launcherShortcuts() {
        try {
            ShortcutManager sm = a.getSystemService(ShortcutManager.class);
            if (sm == null) return;
            List<ShortcutInfo> l = new ArrayList<>();
            String[][] defs = {{"newtab", "New tab", "plus"}, {"voice", "Voice search", "mic"}, {"private", "Private Space", "lock"}, {"bookmarks", "Bookmarks", "star"}};
            int[] icons = {R.drawable.ic_plus, R.drawable.ic_mic, R.drawable.ic_lock, R.drawable.ic_star};
            for (int i = 0; i < defs.length; i++) {
                Intent it = new Intent(a, MainActivity.class).setAction("com.bastion.browser." + defs[i][0]).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                l.add(new ShortcutInfo.Builder(a, defs[i][0]).setShortLabel(defs[i][1]).setIcon(Icon.createWithResource(a, icons[i])).setIntent(it).setRank(i).build());
            }
            sm.setDynamicShortcuts(l);
        } catch (Exception ignored) {}
    }

    /** Handles launcher shortcut actions; returns true when it did. */
    boolean handleShortcut(String action) {
        if (action == null || !action.startsWith("com.bastion.browser.")) return false;
        String k = action.substring("com.bastion.browser.".length());
        a.closeOverlays();
        switch (k) {
            case "newtab": a.newTab(); return true;
            case "voice": a.voiceSearch(); return true;
            case "bookmarks": a.panels.libraryPage(4); return true;
            case "private":
                for (int i = 0; i < a.store.spaces.size(); i++) if (a.store.spaces.get(i).isPrivate) { a.switchSpace(i); return true; }
                return true;
        }
        return false;
    }

    // ================================================================== clipboard, most visited, wallpaper, full screen

    /** A link copied in the last few minutes, for the Command Bar (like Chrome's "Link you copied"). */
    /** Recently copied plain text that isn't a link (to offer a search for it). */
    String copiedText() {
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipDescription d = cm.getPrimaryClipDescription();
            if (d == null || System.currentTimeMillis() - d.getTimestamp() > 5 * 60000) return null;
            if (!d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) return null;
            ClipData c = cm.getPrimaryClip();
            if (c == null || c.getItemCount() == 0 || c.getItemAt(0).getText() == null) return null;
            String text = c.getItemAt(0).getText().toString().trim();
            if (text.isEmpty() || text.length() > 120 || text.contains("\n") || copiedLink() != null) return null;
            return text;
        } catch (Exception e) { return null; }
    }

    String copiedLink() {
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipDescription d = cm.getPrimaryClipDescription();
            if (d == null || System.currentTimeMillis() - d.getTimestamp() > 5 * 60000) return null;
            if (!d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) && !d.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)) return null;
            ClipData c = cm.getPrimaryClip();
            if (c == null || c.getItemCount() == 0 || c.getItemAt(0).getText() == null) return null;
            String text = c.getItemAt(0).getText().toString().trim();
            if (text.length() > 2000 || text.contains(" ")) return null;
            Matcher m = android.util.Patterns.WEB_URL.matcher(text);
            return m.matches() && (text.startsWith("http") || text.contains(".")) ? (text.startsWith("http") ? text : "https://" + text) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Sites visited most often that aren't already favourites. */
    List<String[]> mostVisited(int n) {
        Map<String, Integer> count = new HashMap<>();
        Map<String, String[]> sample = new HashMap<>();
        for (Store.Item it : a.store.history) {
            String h = Ui.host(it.url);
            if (h.isEmpty()) continue;
            Integer c = count.get(h);
            count.put(h, c == null ? 1 : c + 1);
            if (!sample.containsKey(h)) sample.put(h, new String[]{h, "https://" + Uri.parse(it.url).getHost() + "/"});
        }
        for (Store.Fav f : a.store.space().favs) count.remove(Ui.host(f.url));
        for (String hid : a.getSharedPreferences("ui", 0).getStringSet("hiddenMost", new java.util.HashSet<String>())) count.remove(hid);
        List<Map.Entry<String, Integer>> l = new ArrayList<>(count.entrySet());
        java.util.Collections.sort(l, new java.util.Comparator<Map.Entry<String, Integer>>() {
            public int compare(Map.Entry<String, Integer> x, Map.Entry<String, Integer> y) { return y.getValue() - x.getValue(); }
        });
        List<String[]> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : l) { if (out.size() >= n || e.getValue() < 3) break; out.add(sample.get(e.getKey())); }
        return out;
    }

    private Bitmap wallpaper;

    File wallpaperFile() { return new File(a.getFilesDir(), "wallpaper.jpg"); }

    void pickWallpaper() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        a.suppressLock = true;
        a.startActivityForResult(i, MainActivity.REQ_WALLPAPER);
    }

    void setWallpaper(Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(a.getContentResolver().openInputStream(uri), null, o);
            int target = Math.max(a.getResources().getDisplayMetrics().widthPixels, a.getResources().getDisplayMetrics().heightPixels);
            o.inSampleSize = 1;
            while (Math.max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= target) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            Bitmap b = BitmapFactory.decodeStream(a.getContentResolver().openInputStream(uri), null, o);
            FileOutputStream out = new FileOutputStream(wallpaperFile());
            b.compress(Bitmap.CompressFormat.JPEG, 88, out);
            out.close();
            wallpaper = b;
            a.store.wallpaper = true;
            a.renderPanes();
            a.toast("Home background updated");
        } catch (Exception e) {
            a.toast("Couldn't use that picture");
        }
    }

    void clearWallpaper() {
        wallpaperFile().delete();
        wallpaper = null;
        a.store.wallpaper = false;
        a.renderPanes();
    }

    /** Home background: the chosen photo (with a soft scrim) or the Space-colour glow. */
    Drawable homeBackground() {
        if (a.store.wallpaper) {
            if (wallpaper == null && wallpaperFile().exists()) wallpaper = BitmapFactory.decodeFile(wallpaperFile().getPath());
            if (wallpaper != null) return new PhotoDrawable(wallpaper);
        }
        return Ui.aurora(a.accent());
    }

    static final class PhotoDrawable extends Drawable {
        final Bitmap b;
        final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        PhotoDrawable(Bitmap b) { this.b = b; }

        @Override
        public void draw(Canvas c) {
            Rect r = getBounds();
            int h = Math.max(1, r.height());
            float scale = Math.max((float) r.width() / b.getWidth(), (float) h / b.getHeight());
            float w = b.getWidth() * scale, bh = b.getHeight() * scale;
            float left = r.left + (r.width() - w) / 2f, top = r.top + (h - bh) / 2f;
            c.drawColor(Ui.BG);
            c.drawBitmap(b, null, new android.graphics.RectF(left, top, left + w, top + bh), p);
            c.drawColor(Ui.dark ? 0x73000000 : 0x59FFFFFF);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }

    /** Full screen remembered for this site (Settings for each site). */
    boolean siteFullscreen() {
        Store.Tab t = a.currentTab();
        org.json.JSONObject s = t == null ? null : a.store.siteIfAny(Ui.host(t.url));
        return s != null && s.optBoolean("fullscreen");
    }

    void applyFullscreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = a.getWindow().getInsetsController();
            if (c == null) return;
            if (a.store.fullscreen || siteFullscreen()) {
                c.hide(WindowInsets.Type.statusBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else if (a.customView == null) c.show(WindowInsets.Type.statusBars());
        } else {
            View d = a.getWindow().getDecorView();
            int f = View.SYSTEM_UI_FLAG_FULLSCREEN;
            d.setSystemUiVisibility(a.store.fullscreen || siteFullscreen() ? d.getSystemUiVisibility() | f : d.getSystemUiVisibility() & ~f);
        }
    }

    // ================================================================== clear on exit

    void clearOnStart() {
        if (!a.store.clearOnExit) return;
        a.store.history.clear();
        a.store.archive.clear();
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        android.webkit.WebStorage.getInstance().deleteAllData();
        try { WebView w = new WebView(a); w.clearCache(true); w.destroy(); } catch (Exception ignored) {}
    }
}
