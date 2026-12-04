package com.bastion.browser;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;

/**
 * Flex mode touchpad: with the phone half folded, the bottom half becomes a trackpad for the page on the top half
 * (like Samsung's Flex mode panel). Drag to move the pointer, tap to click, two fingers to scroll, double-tap and
 * hold to drag-select is left to the page itself.
 */
final class FlexPad extends View {
    private final MainActivity a;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private View cursor;
    private float cx = -1, cy = -1;          // pointer position inside the WebView
    private float lastX, lastY, downX, downY;
    private long downTime;
    private boolean moved, twoFinger;
    private float vy;                         // for scroll momentum
    private long lastMoveTime;
    private ValueAnimator fling;
    private final Runnable hideCursor = new Runnable() { public void run() { if (cursor != null) cursor.animate().alpha(0.35f).setDuration(Ui.d(400)).start(); } };

    FlexPad(MainActivity a) {
        super(a);
        this.a = a;
        setContentDescription("Touchpad: drag to move the pointer, tap to click, two fingers to scroll");
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (cursor != null) MainActivity.detach(cursor);
        cursor = null;
        if (fling != null) fling.cancel();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = Ui.dp(22);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.CARD);
        c.drawRoundRect(0, 0, w, h, r, r, paint);
        // subtle dot grid, so it reads as a surface you can drag on
        paint.setColor(Ui.CHIP);
        float step = Ui.dp(22);
        for (float y = step; y < h - step / 2; y += step)
            for (float x = step; x < w - step / 2; x += step) c.drawCircle(x, y, Ui.dp(1.2f), paint);
        paint.setColor(Ui.MUTED);
        paint.setTextSize(Ui.dp(12.5f));
        paint.setTextAlign(Paint.Align.CENTER);
        c.drawText("Drag to point · Tap to click · Two fingers to scroll", w / 2f, h - Ui.dp(14), paint);
    }

    private WebView web() { return a.currentWebView(); }

    private void ensureCursor(WebView w) {
        if (cursor == null || cursor.getParent() == null) {
            cursor = new View(a);
            cursor.setBackground(Ui.roundStroke(Ui.alpha(a.accent(), 0.85f), 10, 0xFFFFFFFF, 2));
            cursor.setElevation(Ui.dp(8));
            a.chipLayer.addView(cursor, new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20), Gravity.TOP | Gravity.LEFT));
        }
        if (cx < 0) { cx = w.getWidth() / 2f; cy = w.getHeight() / 2f; }
        place(w);
    }

    private void place(WebView w) {
        int[] wl = new int[2], cl = new int[2];
        w.getLocationOnScreen(wl);
        a.chipLayer.getLocationOnScreen(cl);
        cursor.setTranslationX(wl[0] - cl[0] + cx - Ui.dp(10));
        cursor.setTranslationY(wl[1] - cl[1] + cy - Ui.dp(10));
        cursor.setAlpha(1f);
        a.ui.removeCallbacks(hideCursor);
        a.ui.postDelayed(hideCursor, 2500);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        WebView w = web();
        if (w == null) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (fling != null) fling.cancel();
                lastX = downX = e.getX();
                lastY = downY = e.getY();
                downTime = SystemClock.uptimeMillis();
                moved = false;
                twoFinger = false;
                vy = 0;
                ensureCursor(w);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                twoFinger = true;
                lastY = avgY(e);
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (twoFinger) {
                    float y = avgY(e), dy = lastY - y;
                    w.scrollBy(0, (int) (dy * 2.2f));
                    long now = SystemClock.uptimeMillis();
                    if (now > lastMoveTime) vy = dy * 2.2f / Math.max(1, now - lastMoveTime) * 16f;
                    lastMoveTime = now;
                    lastY = y;
                    moved = true;
                    return true;
                }
                float dx = e.getX() - lastX, dy = e.getY() - lastY;
                if (Math.abs(e.getX() - downX) > Ui.dp(6) || Math.abs(e.getY() - downY) > Ui.dp(6)) moved = true;
                float speed = 1.4f + Math.min(1.6f, (float) Math.hypot(dx, dy) / Ui.dp(14)); // faster flicks go further
                cx = Math.max(0, Math.min(w.getWidth() - 1, cx + dx * speed));
                cy = Math.max(0, Math.min(w.getHeight() - 1, cy + dy * speed));
                lastX = e.getX();
                lastY = e.getY();
                ensureCursor(w);
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                return true;
            case MotionEvent.ACTION_UP:
                if (twoFinger) { momentum(w); return true; }
                if (!moved && SystemClock.uptimeMillis() - downTime < 300) click(w);
                return true;
        }
        return true;
    }

    private static float avgY(MotionEvent e) {
        float s = 0;
        for (int i = 0; i < e.getPointerCount(); i++) s += e.getY(i);
        return s / e.getPointerCount();
    }

    private void momentum(final WebView w) {
        if (Math.abs(vy) < 2) return;
        fling = ValueAnimator.ofFloat(vy, 0f);
        fling.setDuration(Math.min(1200, (long) (Math.abs(vy) * 28)));
        fling.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        fling.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator v) { w.scrollBy(0, Math.round((Float) v.getAnimatedValue())); }
        });
        fling.start();
    }

    /** Taps the page where the pointer is, as if you'd touched it there. */
    private void click(WebView w) {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        long t = SystemClock.uptimeMillis();
        MotionEvent d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, cx, cy, 0);
        d.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        MotionEvent u = MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, cx, cy, 0);
        u.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        w.dispatchTouchEvent(d);
        w.dispatchTouchEvent(u);
        d.recycle();
        u.recycle();
        if (cursor != null) {
            cursor.animate().scaleX(0.7f).scaleY(0.7f).setDuration(Ui.d(70)).withEndAction(new Runnable() {
                public void run() { if (cursor != null) cursor.animate().scaleX(1f).scaleY(1f).setDuration(Ui.d(160)).setInterpolator(Ui.spring()).start(); }
            }).start();
        }
    }
}
