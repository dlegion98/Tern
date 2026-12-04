package com.bastion.browser;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The Island: a live capsule at the top of the page (inspired by HyperOS 3's Super Island, One UI's Now Bar and
 * iOS Live Activities). It shows what's playing in any tab and downloads in progress. Tap to jump to the tab,
 * use the button to play / pause, swipe it up to dismiss.
 */
final class Island {
    final MainActivity a;
    private LinearLayout pill;
    private Wave wave;
    private TextView label;
    private ImageButton action;
    private String mediaTab;          // tab whose media the island is showing
    private boolean mediaDismissed;
    private long pausedAt;
    private long downloadId = -1;

    boolean downloading() { return downloadId >= 0; }
    private String downloadName;
    private Runnable poll;

    Island(MainActivity a) { this.a = a; }

    static boolean enabled(Context c) { return c.getSharedPreferences("ui", 0).getBoolean("island", true); }

    // ------------------------------------------------------------------ the capsule

    private void ensure() {
        if (pill != null && pill.getParent() != null) return;
        pill = Ui.row(a);
        pill.setPadding(Ui.dp(12), 0, Ui.dp(4), 0);
        pill.setBackground(Ui.round(0xF20B0B0D, 22));   // always dark, like a hardware island
        pill.setElevation(Ui.dp(12));
        wave = new Wave(a);
        pill.addView(wave, Ui.lp(Ui.dp(22), Ui.dp(18)));
        label = Ui.single(Ui.text(a, "", 13.5f, 0xFFF2F2F3, true));
        label.setPadding(Ui.dp(10), 0, Ui.dp(6), 0);
        label.setMaxWidth(Ui.dp(220));
        pill.addView(label, Ui.lp(-2, -2));
        action = Ui.iconButton(a, R.drawable.ic_pause, 0xFFF2F2F3, 0, 36, "Pause");
        action.setPadding(Ui.dp(9), Ui.dp(9), Ui.dp(9), Ui.dp(9));
        pill.addView(action);
        FrameLayout.LayoutParams lp = Ui.flp(-2, Ui.dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = Ui.dp(8);
        a.chipLayer.addView(pill, lp);
        pill.setScaleX(0.4f);
        pill.setScaleY(0.6f);
        pill.setAlpha(0f);
        pill.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Ui.d(480)).setInterpolator(Ui.bouncy()).start();
        pill.setOnTouchListener(new View.OnTouchListener() {
            float y0; boolean moved;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: y0 = e.getRawY(); moved = false; v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(Ui.d(90)).start(); return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = e.getRawY() - y0;
                        if (dy < -Ui.dp(8)) { moved = true; v.setTranslationY(Math.max(-Ui.dp(40), dy)); v.setAlpha(1f + dy / Ui.dp(80)); }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(Ui.d(220)).setInterpolator(Ui.spring()).start();
                        if (moved && e.getRawY() - y0 < -Ui.dp(24)) { dismiss(); return true; }
                        v.animate().translationY(0).alpha(1f).setDuration(Ui.d(200)).start();
                        if (!moved && e.getActionMasked() == MotionEvent.ACTION_UP) tapped();
                        return true;
                }
                return true;
            }
        });
    }

    private void morph() {
        // a gentle elastic resize whenever the content changes
        if (pill == null) return;
        android.transition.TransitionManager.beginDelayedTransition(a.chipLayer,
                new android.transition.ChangeBounds().setDuration(Ui.d(320)).setInterpolator(Ui.spring()));
    }

    private void hide() {
        final View p = pill;
        pill = null;
        if (p == null) return;
        if (wave != null) wave.stop();
        p.animate().scaleX(0.4f).scaleY(0.6f).alpha(0f).setDuration(Ui.d(200))
                .withEndAction(new Runnable() { public void run() { MainActivity.detach(p); } }).start();
    }

    private void dismiss() {
        if (downloadId >= 0) { downloadId = -1; stopPoll(); }
        else mediaDismissed = true;
        hide();
    }

    private long finishedId = -1;

    private void tapped() {
        if (downloadId < 0 && finishedId >= 0) {
            try {
                android.app.DownloadManager dm = (android.app.DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
                a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(dm.getUriForDownloadedFile(finishedId), dm.getMimeTypeForDownloadedFile(finishedId))
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (Exception ignored) {}
        }
        if (downloadId >= 0 || downloadName != null) { a.panels.libraryPage(0); return; }
        if (mediaTab != null) {
            Store.Tab t = a.store.findTab(mediaTab);
            if (t != null && t != a.currentTab()) a.selectTab(t);
        }
    }

    // ------------------------------------------------------------------ media

    /** Called whenever a tab starts or stops playing. */
    void onMedia(String tabId, boolean playing) {
        if (!enabled(a)) return;
        if (playing) { mediaTab = tabId; mediaDismissed = false; }
        if (downloadId >= 0) return; // download has the island for now
        render();
    }

    void render() {
        if (!enabled(a) || downloadId >= 0) return;
        final String tab = mediaTab;
        Store.Tab t = tab == null ? null : a.store.findTab(tab);
        if (t == null || mediaDismissed) { hide(); return; }
        final boolean playing = Boolean.TRUE.equals(a.mediaPlaying.get(tab));
        // Only when it helps: something is playing in another tab, or was paused moments ago (so you can resume).
        // The tab you're looking at already shows its own player.
        if (playing) pausedAt = 0; else if (pausedAt == 0) pausedAt = System.currentTimeMillis();
        boolean recent = !playing && System.currentTimeMillis() - pausedAt < 8000;
        if (t == a.currentTab() || (!playing && !recent)) {
            hide();
            return;
        }
        if (!playing) a.ui.postDelayed(new Runnable() { public void run() { render(); } }, 8200);
        String title = a.mediaTitles.get(tab);
        if (title == null || title.trim().isEmpty()) title = Ui.prettyName(t.title, t.url);
        boolean was = pill != null;
        if (was) morph();
        ensure();
        label.setText(title.replace(" - YouTube", ""));
        if (playing) wave.start(a.accent()); else wave.stop();
        action.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        action.setContentDescription(playing ? "Pause" : "Play");
        action.setVisibility(View.VISIBLE);
        Panels.click(action, new Runnable() {
            public void run() {
                WebView w = a.webviews.get(tab);
                if (w == null) return;
                w.onResume();
                w.evaluateJavascript("window.__bastionToggle&&__bastionToggle()", null);
            }
        });
    }

    // ------------------------------------------------------------------ downloads

    void onDownload(long id, String name) {
        if (!enabled(a)) return;
        downloadId = id;
        downloadName = name;
        boolean was = pill != null;
        if (was) morph();
        ensure();
        wave.progress(0f, a.accent());
        label.setText(name);
        action.setVisibility(View.GONE);
        stopPoll();
        a.panels.setSmart(a.panels.lastSmart());
        poll = new Runnable() {
            public void run() {
                if (downloadId < 0) return;
                float p = 0f; int status = 0;
                try {
                    android.app.DownloadManager dm = (android.app.DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
                    android.database.Cursor c = dm.query(new android.app.DownloadManager.Query().setFilterById(downloadId));
                    if (c != null && c.moveToFirst()) {
                        status = c.getInt(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS));
                        long done = c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                        long total = c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                        p = total > 0 ? Math.min(1f, done / (float) total) : -1f;
                    }
                    if (c != null) c.close();
                } catch (Exception ignored) {}
                if (pill == null) return;
                if (status == android.app.DownloadManager.STATUS_SUCCESSFUL || status == android.app.DownloadManager.STATUS_FAILED) {
                    boolean ok = status == android.app.DownloadManager.STATUS_SUCCESSFUL;
                    morph();
                    wave.progress(ok ? 1f : 0f, ok ? a.accent() : Ui.WARN);
                    label.setText(ok ? "Downloaded · " + downloadName : "Download failed");
                    // (44) a finished download can be opened straight away
                    if (ok) {
                        finishedId = downloadId;
                        final long did = downloadId;
                        final String nm = downloadName;
                        a.panels.snackbar("Downloaded " + nm, "Open", new Runnable() {
                            public void run() {
                                try {
                                    android.app.DownloadManager dm2 = (android.app.DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
                                    android.net.Uri u = dm2.getUriForDownloadedFile(did);
                                    String type = dm2.getMimeTypeForDownloadedFile(did);
                                    a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(u, type)
                                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                                } catch (Exception e) { a.panels.libraryPage(0); }
                            }
                        });
                    }
                    downloadId = -1;
                    a.panels.setSmart(a.panels.lastSmart());
                    a.ui.postDelayed(new Runnable() { public void run() { if (downloadId < 0) { downloadName = null; hide(); render(); } } }, 3500);
                    return;
                }
                wave.progress(p, a.accent());
                a.ui.postDelayed(this, 600);
            }
        };
        a.ui.postDelayed(poll, 400);
    }

    private void stopPoll() { if (poll != null) a.ui.removeCallbacks(poll); poll = null; }

    // ------------------------------------------------------------------ the little animated graphic on the left

    /** Equaliser bars while media plays; a progress ring while downloading. */
    static final class Wave extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator anim;
        private float t;
        private float progress = -2f; // -2 = bars mode
        private int color = 0xFFFFFFFF;

        Wave(Context c) { super(c); }

        void start(int col) {
            color = col;
            progress = -2f;
            if (anim != null && anim.isRunning()) return;
            anim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
            anim.setDuration(Ui.d(1100));
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new android.view.animation.LinearInterpolator());
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(ValueAnimator v) { t = (Float) v.getAnimatedValue(); invalidate(); }
            });
            anim.start();
        }

        void stop() { if (anim != null) anim.cancel(); t = 0; invalidate(); }

        void progress(float f, int col) { stop(); color = col; progress = f; invalidate(); }

        @Override
        protected void onDetachedFromWindow() { super.onDetachedFromWindow(); if (anim != null) anim.cancel(); }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setColor(color);
            if (progress > -2f) {
                float r = Math.min(w, h) / 2f - Ui.dp(2);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.dp(2.5f));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setAlpha(70);
                c.drawCircle(w / 2f, h / 2f, r, p);
                p.setAlpha(255);
                android.graphics.RectF o = new android.graphics.RectF(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r);
                if (progress < 0) c.drawArc(o, (System.currentTimeMillis() / 3) % 360, 90, false, p);
                else c.drawArc(o, -90, 360 * progress, false, p);
                if (progress < 0) postInvalidateDelayed(30);
                return;
            }
            p.setStyle(Paint.Style.FILL);
            int bars = 4;
            float bw = Ui.dp(3), gap = (w - bars * bw) / (bars - 1);
            for (int i = 0; i < bars; i++) {
                float amp = anim != null && anim.isRunning() ? (float) (0.35 + 0.65 * Math.abs(Math.sin(t + i * 1.3))) : 0.3f;
                float bh = Math.max(bw, h * amp);
                float x = i * (bw + gap);
                c.drawRoundRect(x, (h - bh) / 2f, x + bw, (h + bh) / 2f, bw / 2f, bw / 2f, p);
            }
        }
    }
}
