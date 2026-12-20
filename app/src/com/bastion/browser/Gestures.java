package com.bastion.browser;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

/**
 * Smart swipes:
 *  - swipe a page sideways past its edge to go back / forward (with an arrow that fills in when it will trigger)
 *  - swipe the bottom bar left / right to change tab, up for the tab overview, down to tuck the bar away
 *  - swipe a tab card sideways in the overview to close it
 */
final class Gestures {
    private Gestures() {}

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("gestures", 0); }
    static boolean pageNav(Context c) { return prefs(c).getBoolean("pageNav", true); }
    static boolean barSwipes(Context c) { return prefs(c).getBoolean("bar", true); }
    static boolean cardSwipe(Context c) { return prefs(c).getBoolean("cards", true); }
    static void set(Context c, String k, boolean on) { prefs(c).edit().putBoolean(k, on).apply(); }

    // ================================================================== WebView that reports when the page itself can't scroll sideways

    /** Two-finger gestures on a page (Orion): tap a link with two fingers, or pinch in to see your tabs. */
    interface MultiTouch {
        boolean pinchAllowed();
        void pinchIn();
        void twoFingerTap(float x, float y);
    }

    static class NavWebView extends WebView {
        /** Set while the current touch has pushed the page past its left/right edge (not an inner carousel). */
        volatile boolean overscrolledX;
        /** Whether this WebView build reports overscroll at all; if not, fall back to a longer swipe. */
        static volatile boolean reports;

        NavWebView(Context c) { super(c); }

        MultiTouch multi;
        private long twoDownAt;
        private float tx0, ty0, tx1, ty1, span0, minSpan;
        private boolean twoMoved, pinchDone, couldZoomOut;

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            if (multi != null) watchTwoFingers(e);
            return super.dispatchTouchEvent(e);
        }

        @SuppressWarnings("deprecation")
        private void watchTwoFingers(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    twoDownAt = 0;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() == 2) {
                        twoDownAt = System.currentTimeMillis();
                        tx0 = e.getX(0); ty0 = e.getY(0); tx1 = e.getX(1); ty1 = e.getY(1);
                        span0 = minSpan = (float) Math.hypot(tx1 - tx0, ty1 - ty0);
                        twoMoved = false;
                        pinchDone = false;
                        couldZoomOut = canZoomOut();
                    } else twoDownAt = 0;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (twoDownAt == 0 || e.getPointerCount() < 2) break;
                    int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (Math.abs(e.getX(0) - tx0) > slop || Math.abs(e.getY(0) - ty0) > slop || Math.abs(e.getX(1) - tx1) > slop || Math.abs(e.getY(1) - ty1) > slop) twoMoved = true;
                    float span = (float) Math.hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0));
                    minSpan = Math.min(minSpan, span);
                    // pinching in on a page that can't zoom out any further: show all tabs
                    if (!pinchDone && !couldZoomOut && span0 > Ui.dp(120) && span < span0 * 0.55f && multi.pinchAllowed()) {
                        pinchDone = true;
                        twoDownAt = 0;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        final MultiTouch m = multi;
                        post(new Runnable() { public void run() { m.pinchIn(); } });
                    }
                    break;
                case MotionEvent.ACTION_POINTER_UP:
                    if (twoDownAt != 0 && !twoMoved && System.currentTimeMillis() - twoDownAt < 300) {
                        final float mx = (tx0 + tx1) / 2, my = (ty0 + ty1) / 2;
                        final MultiTouch m = multi;
                        post(new Runnable() { public void run() { m.twoFingerTap(mx, my); } });
                    }
                    twoDownAt = 0;
                    break;
                case MotionEvent.ACTION_CANCEL:
                    twoDownAt = 0;
                    break;
            }
        }

        /** True when the page is more than about two screens long (worth showing reading progress). */
        boolean scrollsFar() { return computeVerticalScrollRange() > computeVerticalScrollExtent() * 2; }

        /** How far down the page you are, 0..1 (for the reading ring in the small address capsule). */
        float readFraction() {
            int range = computeVerticalScrollRange() - computeVerticalScrollExtent();
            return range <= 0 ? 0f : Math.max(0f, Math.min(1f, computeVerticalScrollOffset() / (float) range));
        }

        @Override
        protected void onOverScrolled(int scrollX, int scrollY, boolean clampedX, boolean clampedY) {
            if (clampedX) overscrolledX = true;
            if (clampedX || clampedY) reports = true;
            super.onOverScrolled(scrollX, scrollY, clampedX, clampedY);
        }
    }

    // ================================================================== page back / forward

    static final class PageNav {
        final MainActivity a;
        private float downX, downY, startX;
        private int dir;              // -1 back, +1 forward, 0 none
        private boolean armed, decided;
        private FrameLayout bubble;
        private ImageView arrow;

        PageNav(MainActivity a) { this.a = a; }

        private int dist() { return safari != null ? Math.max(Ui.dp(120), (int) (safari.page.getWidth() * 0.4f)) : Ui.dp(96); }

        /**
         * iOS style: Safari's swipe. The page itself follows your finger and slides away, the page you're going
         * back (or forward) to waits underneath, a little behind and dimmed, and comes forward as you swipe.
         */
        private static final class SafariSwipe {
            WebView page;
            View under, dim;
            float w;
        }
        private SafariSwipe safari;
        private float lastX;
        private long lastT;
        private float vel;

        /** Fed every touch on a page. Never consumes the event, so the page still scrolls and clicks normally. */
        void onTouch(WebView w, MotionEvent e) {
            if (!pageNav(a)) return;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    lastX = downX;
                    lastT = System.currentTimeMillis();
                    vel = 0;
                    dir = 0;
                    armed = false;
                    decided = false;
                    if (w instanceof NavWebView) ((NavWebView) w).overscrolledX = false;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    // a second finger mid-swipe means a pinch: the page springs back rather than staying half moved
                    if (safari != null) { releaseSafari(w, false); dir = 0; }
                    cancel();
                    decided = true; // pinch zoom
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (dir == 0) {
                        if (decided) return;
                        int slop = Ui.dp(22);
                        if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)) { decided = true; return; } // vertical scroll
                        if (Math.abs(dx) < slop || Math.abs(dx) < Math.abs(dy) * 2f) return;
                        int d = dx > 0 ? -1 : 1;
                        boolean edge = !w.canScrollHorizontally(d == -1 ? -1 : 1)
                                && (w instanceof NavWebView && (((NavWebView) w).overscrolledX || (!NavWebView.reports && Math.abs(dx) > Ui.dp(60))));
                        boolean can = d == -1 ? w.canGoBack() : w.canGoForward();
                        if (!edge || !can) { if (Math.abs(dx) > Ui.dp(60)) decided = true; return; }
                        dir = d;
                        startX = e.getRawX();
                        if (Ui.style == Ui.IOS && Ui.rich() && w.getParent() instanceof android.view.ViewGroup) startSafari(w);
                        else show(e.getRawY());
                    }
                    long now = System.currentTimeMillis();
                    // smoothed, so one jittery sample at the end doesn't decide whether a flick counts
                    if (now > lastT) vel = 0.6f * ((e.getRawX() - lastX) / (now - lastT)) + 0.4f * vel;
                    lastX = e.getRawX();
                    lastT = now;
                    if (safari != null) { dragSafari(e.getRawX() - startX); break; }
                    float p = Math.max(0f, Math.min(1.2f, (e.getRawX() - startX) * -dir / (float) dist()));
                    update(p);
                    break;
                }
                case MotionEvent.ACTION_UP:
                    if (safari != null) {
                        float moved = (e.getRawX() - startX) * -dir;
                        // a flick counts even if it's short, like iOS
                        releaseSafari(w, moved > safari.w * 0.4f || (vel * -dir > 0.8f && moved > Ui.dp(40)));
                        dir = 0;
                        break;
                    }
                    if (dir != 0 && armed) {
                        WebView cur = w;
                        if (dir < 0) a.goBackSmart(cur); else if (cur.canGoForward()) cur.goForward();
                        finish(true);
                    } else cancel();
                    dir = 0;
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (safari != null) releaseSafari(w, false);
                    cancel();
                    dir = 0;
                    break;
            }
        }

        private void startSafari(WebView w) {
            hideNow();
            android.view.ViewGroup parent = (android.view.ViewGroup) w.getParent();
            SafariSwipe s = new SafariSwipe();
            s.page = w;
            s.w = w.getWidth();
            // the page we're heading to: its picture if we have one, otherwise a plain page with its address
            String target = null;
            try {
                android.webkit.WebBackForwardList h = w.copyBackForwardList();
                // back skips redirect hops (as going back does), so show the page you'll really land on
                int steps = dir < 0 ? a.backSteps(w) : 1;
                android.webkit.WebHistoryItem it = h.getItemAtIndex(h.getCurrentIndex() + (steps == 0 ? dir : steps));
                if (it != null) target = it.getUrl();
            } catch (Exception ignored) {}
            android.graphics.Bitmap shot = target == null ? null : a.pageShots.get(target);
            FrameLayout under = new FrameLayout(a);
            under.setBackgroundColor(Ui.BG);
            if (shot != null) {
                ImageView iv = new ImageView(a);
                iv.setScaleType(ImageView.ScaleType.FIT_XY);
                iv.setImageBitmap(shot);
                under.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            } else if (target != null) {
                android.widget.TextView t = Ui.single(Ui.text(a, Ui.host(target), 15, Ui.MUTED, true));
                t.setGravity(Gravity.CENTER);
                under.addView(t, Ui.flp(-1, -2, Gravity.CENTER));
            }
            View dim = new View(a);
            dim.setBackgroundColor(0xFF000000);
            under.addView(dim, new FrameLayout.LayoutParams(-1, -1));
            parent.addView(under, parent.indexOfChild(w), new FrameLayout.LayoutParams(w.getWidth(), w.getHeight()));
            s.under = under;
            s.dim = dim;
            // the page gets a soft shadow on its leading edge as it lifts off
            w.setOutlineProvider(android.view.ViewOutlineProvider.BOUNDS);
            w.setElevation(Ui.dp(12));
            safari = s;
            dragSafari(0);
        }

        private void dragSafari(float dx) {
            SafariSwipe s = safari;
            float moved = Math.max(0, Math.min(s.w, dx * -dir));
            float f = moved / Math.max(1, s.w);
            s.page.setTranslationX(-dir * moved);
            // the page underneath starts a third of the way behind and catches up
            s.under.setTranslationX(dir * s.w * 0.3f * (1 - f));
            s.dim.setAlpha(0.22f * (1 - f));
            boolean now = moved > s.w * 0.4f;
            if (now != armed) { armed = now; if (now) s.page.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }
        }

        private void releaseSafari(final WebView w, final boolean go) {
            final SafariSwipe s = safari;
            safari = null;
            armed = false;
            if (s == null) return;
            final int d = dir;
            long ms = Ui.d(go ? 300 : 360);
            s.under.animate().translationX(go ? 0 : d * s.w * 0.3f).setDuration(ms).setInterpolator(Ui.iosEase()).start();
            s.dim.animate().alpha(go ? 0f : 0.22f).setDuration(ms).start();
            s.page.animate().translationX(go ? -d * s.w : 0).setDuration(ms).setInterpolator(go ? Ui.iosEase() : Ui.spring())
                    .withEndAction(new Runnable() {
                        public void run() {
                            if (go) {
                                // the picture covers the switch while the page loads, then fades
                                a.pageCoveredUntil = System.currentTimeMillis() + 800;
                                s.under.bringToFront();
                                if (d < 0) a.goBackSmart(w); else if (w.canGoForward()) w.goForward();
                                w.setTranslationX(0);
                                s.under.animate().alpha(0f).setStartDelay(Ui.d(220)).setDuration(Ui.d(220))
                                        .withEndAction(new Runnable() { public void run() { MainActivity.detach(s.under); } }).start();
                            } else MainActivity.detach(s.under);
                            w.setElevation(0);
                        }
                    }).start();
        }

        private void show(float rawY) {
            hideNow();
            bubble = new FrameLayout(a);
            bubble.setBackground(Ui.glass(26, 0.92f));
            bubble.setElevation(Ui.dp(10));
            arrow = Ui.icon(a, dir < 0 ? R.drawable.ic_back : R.drawable.ic_forward, Ui.TEXT, 22);
            bubble.addView(arrow, Ui.flp(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
            int[] loc = new int[2];
            a.chipLayer.getLocationOnScreen(loc);
            FrameLayout.LayoutParams lp = Ui.flp(Ui.dp(52), Ui.dp(52), Gravity.TOP | (dir < 0 ? Gravity.LEFT : Gravity.RIGHT));
            lp.topMargin = Math.max(Ui.dp(40), (int) rawY - loc[1] - Ui.dp(26));
            a.chipLayer.addView(bubble, lp);
            bubble.setTranslationX(dir < 0 ? -Ui.dp(60) : Ui.dp(60));
            bubble.setScaleX(0.6f);
            bubble.setScaleY(0.6f);
        }

        private void update(float p) {
            if (bubble == null) return;
            float t = Math.min(1f, p);
            int edge = Ui.dp(60);
            bubble.setTranslationX((dir < 0 ? -1 : 1) * (edge - (edge + Ui.dp(14)) * t));
            float sc = 0.6f + 0.4f * t;
            bubble.setScaleX(sc);
            bubble.setScaleY(sc);
            boolean now = p >= 1f;
            if (now != armed) {
                armed = now;
                bubble.setBackground(now ? Ui.round(a.accent(), 26) : Ui.glass(26, 0.92f));
                arrow.setColorFilter(now ? Ui.ON_ACCENT : Ui.TEXT, android.graphics.PorterDuff.Mode.SRC_IN);
                if (now) bubble.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }

        private void finish(boolean went) {
            final View b = bubble;
            bubble = null;
            armed = false;
            if (b == null) return;
            b.animate().alpha(0f).scaleX(went ? 1.25f : 0.5f).scaleY(went ? 1.25f : 0.5f).setDuration(Ui.d(200))
                    .setListener(new AnimatorListenerAdapter() { public void onAnimationEnd(Animator x) { MainActivity.detach(b); } }).start();
        }

        void cancel() { finish(false); }

        private void hideNow() { if (bubble != null) { MainActivity.detach(bubble); bubble = null; } }
    }

    // ================================================================== swipeable bottom bar

    interface BarSwipe {
        void horizontal(int dir);   // +1 next tab, -1 previous tab
        void up();
        void down();
    }

    /** The floating bar: taps still go to its buttons; a drag anywhere on it becomes a gesture. */
    static final class SwipeBar extends LinearLayout {
        private final BarSwipe cb;
        private float dx0, dy0;
        private boolean dragging;
        private final int slop;

        SwipeBar(Context c, BarSwipe cb) {
            super(c);
            this.cb = cb;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            slop = ViewConfiguration.get(c).getScaledTouchSlop() * 2;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            if (!barSwipes(getContext())) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dx0 = e.getRawX();
                    dy0 = e.getRawY();
                    dragging = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getRawX() - dx0) > slop || Math.abs(e.getRawY() - dy0) > slop) {
                        dragging = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!barSwipes(getContext())) return super.onTouchEvent(e);
            float dx = e.getRawX() - dx0, dy = e.getRawY() - dy0;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dx0 = e.getRawX();
                    dy0 = e.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) dragging = true;
                    if (dragging) {
                        // the bar follows the finger a little, like a rubber band
                        if (Math.abs(dx) >= Math.abs(dy)) { setTranslationX(dx * 0.25f); setTranslationY(0); }
                        else { setTranslationY(Math.max(-Ui.dp(14), Math.min(Ui.dp(14), dy * 0.25f))); setTranslationX(0); }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        springBack();
                        int th = Ui.dp(48);
                        if (Math.abs(dx) >= Math.abs(dy) && Math.abs(dx) > th) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); cb.horizontal(dx < 0 ? 1 : -1); }
                        else if (Math.abs(dy) > Math.abs(dx) && dy < -Ui.dp(28)) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); cb.up(); }
                        else if (Math.abs(dy) > Math.abs(dx) && dy > Ui.dp(28)) cb.down();
                    }
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    springBack();
                    dragging = false;
                    return true;
            }
            return true;
        }

        private void springBack() {
            animate().translationX(0).translationY(0).setDuration(Ui.d(260)).setInterpolator(Ui.liquidEase()).start();
        }
    }

    // ================================================================== swipe a card away

    static void swipeAway(final View card, final Runnable onDismiss) { swipeAway(card, onDismiss, false); }

    /** True when an upward drag can't scroll the list any further, so it's free to mean "flick away". */
    private static boolean listAtEnd(View v) {
        android.view.ViewParent p = v.getParent();
        while (p instanceof View) {
            if (p instanceof android.widget.ScrollView) return !((View) p).canScrollVertically(1);
            p = p.getParent();
        }
        return true;
    }

    /** [allowUp]: also flick a card up to close it (Lens style), when the list isn't scrolling. */
    static void swipeAway(final View card, final Runnable onDismiss, final boolean allowUp) {
        final int slop = ViewConfiguration.get(card.getContext()).getScaledTouchSlop();
        card.setOnTouchListener(new View.OnTouchListener() {
            float x0, y0;
            long t0;
            boolean drag, decided, vert, armed;
            android.graphics.drawable.GradientDrawable tint;

            public boolean onTouch(View v, MotionEvent e) {
                if (!cardSwipe(v.getContext())) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x0 = e.getRawX(); y0 = e.getRawY(); drag = false; decided = false; vert = false; t0 = e.getEventTime();
                        return false;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                        if (!decided) {
                            if (allowUp && dy < -slop * 2 && Math.abs(dy) > Math.abs(dx) * 1.5f && listAtEnd(v)) {
                                decided = true; drag = true; vert = true;
                                ViewGroup p = (ViewGroup) v.getParent();
                                while (p != null) { p.requestDisallowInterceptTouchEvent(true); p = p.getParent() instanceof ViewGroup ? (ViewGroup) p.getParent() : null; }
                                v.setPressed(false);
                                v.cancelLongPress();
                            } else if (Math.abs(dy) > slop * 2 && Math.abs(dy) > Math.abs(dx)) { decided = true; return false; }
                            if (Math.abs(dx) > slop * 2 && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                                decided = true; drag = true;
                                ViewGroup p = (ViewGroup) v.getParent();
                                while (p != null) { p.requestDisallowInterceptTouchEvent(true); p = p.getParent() instanceof ViewGroup ? (ViewGroup) p.getParent() : null; }
                                v.setPressed(false);
                                v.cancelLongPress();
                            }
                        }
                        if (drag && vert) {
                            v.setTranslationY(Math.min(0, dy));
                            v.setAlpha(Math.max(0.15f, 1f + Math.min(0, dy) / (v.getHeight() * 1.2f)));
                            return true;
                        }
                        if (drag) {
                            // drag a tab sideways to close it: it tints red and shrinks as it goes, with a tick
                            // when you've pulled far enough that letting go will close it
                            float th = Math.max(v.getWidth() * 0.35f, Ui.dp(64));
                            float f = Math.min(1f, Math.abs(dx) / th);
                            v.setTranslationX(dx);
                            v.setAlpha(Math.max(0.3f, 1f - 0.5f * f));
                            v.setScaleX(1f - 0.08f * f);
                            v.setScaleY(1f - 0.08f * f);
                            v.setRotation(dx / Math.max(1, v.getWidth()) * 4f);
                            if (tint == null) { tint = new android.graphics.drawable.GradientDrawable(); tint.setCornerRadius(Ui.dp(12)); }
                            tint.setColor(Ui.alpha(0xFFFF453A, 0.55f * f));
                            v.setForeground(tint);
                            boolean past = f >= 1f;
                            if (past != armed) { armed = past; if (past) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }
                            return true;
                        }
                        return false;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!drag) return false;
                        float dx = e.getRawX() - x0;
                        drag = false;
                        if (vert) {
                            vert = false;
                            float dy = e.getRawY() - y0;
                            boolean flick = dy < -Ui.dp(60) && e.getEventTime() - t0 < 260;
                            if (e.getActionMasked() == MotionEvent.ACTION_UP && (dy < -v.getHeight() * 0.3f || flick)) {
                                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                                v.animate().translationY(-v.getHeight() * 1.3f).alpha(0f).setDuration(Ui.d(180))
                                        .setListener(new AnimatorListenerAdapter() { public void onAnimationEnd(Animator x) { onDismiss.run(); } }).start();
                            } else v.animate().translationY(0).alpha(1f).setDuration(Ui.d(220)).setInterpolator(Ui.liquidEase()).setListener(null).start();
                            return true;
                        }
                        armed = false;
                        // a quick flick closes it too, without dragging all the way (One UI / iOS)
                        boolean sideFlick = Math.abs(dx) > Ui.dp(44) && e.getEventTime() - t0 < 250;
                        if (e.getActionMasked() == MotionEvent.ACTION_UP && (Math.abs(dx) >= Math.max(v.getWidth() * 0.35f, Ui.dp(64)) || sideFlick)) {
                            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                            v.animate().translationX(Math.signum(dx) * v.getWidth() * 1.4f).alpha(0f).setDuration(Ui.d(180))
                                    .setListener(new AnimatorListenerAdapter() { public void onAnimationEnd(Animator x) { onDismiss.run(); } }).start();
                        } else {
                            v.setForeground(null);
                            v.animate().translationX(0).alpha(1f).rotation(0).scaleX(1f).scaleY(1f).setDuration(Ui.d(300)).setInterpolator(Ui.spring()).setListener(null).start();
                        }
                        return true;
                }
                return false;
            }
        });
    }
}
