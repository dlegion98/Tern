package com.bastion.browser;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.CompoundButton;

/**
 * Bastion's own on/off switch. The system switch's tinting draws as a broken half-moon on some newer Samsung builds,
 * so this draws a clean pill track and thumb itself while keeping all of Switch's behaviour (state, listener, talkback).
 */
final class Toggle extends CompoundButton {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float pos;           // 0 = off, 1 = on
    private ValueAnimator anim;
    private int onColor;

    Toggle(Context c, int onColor) {
        super(c);
        this.onColor = onColor;
        setBackground(null);
        setText(null);
        setButtonDrawable(null);
        setMinWidth(0);
        setMinHeight(0);
        setPadding(0, 0, 0, 0);
        pos = isChecked() ? 1f : 0f;
    }

    @Override
    public void setChecked(boolean checked) {
        boolean was = isChecked();
        super.setChecked(checked);
        if (paint == null) return; // called from the super constructor
        float target = checked ? 1f : 0f;
        if (was == checked || !isAttachedToWindow() || getWidth() == 0) { pos = target; invalidate(); return; }
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(pos, target);
        anim.setDuration(Ui.d(Ui.style == Ui.LIQUID ? 520 : 340));
        anim.setInterpolator(Ui.style == Ui.LIQUID ? new Ui.Spring(0.62f, 11f) : Ui.spring());   // the knob overshoots and settles
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator a) { pos = (Float) a.getAnimatedValue(); invalidate(); }
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(Ui.dp(60), Ui.dp(44));
    }

    @Override
    public CharSequence getAccessibilityClassName() { return android.widget.Switch.class.getName(); }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF, aa = (a >>> 24);
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF, ba = (b >>> 24);
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    @Override
    protected void onDraw(Canvas c) {
        setAlpha(isEnabled() ? 1f : 0.4f);
        switch (Ui.style) {
            case Ui.MATERIAL: drawMaterial(c); return;
            case Ui.FLUENT: drawFluent(c); return;
            case Ui.ONEUI: drawPill(c, 46, 26, 10f, Ui.dark ? 0xFF5B5B5B : 0xFFC2C2C2, true); return;
            case Ui.HYPER: drawPill(c, 48, 28, 11f, Ui.dark ? 0xFF3A3A3A : 0xFFE0E0E0, false); return;
            case Ui.NOTHING: drawPill(c, 48, 28, 10f, Ui.dark ? 0xFF2A2A2A : 0xFFDADADA, true); return;
            case Ui.LIQUID: drawLiquid(c); return;
            default: drawPill(c, 51, 31, 13.5f, Ui.dark ? 0xFF39393D : 0xFFE9E9EA, false);
        }
    }

    /** iOS-style pill (and One UI / HyperOS / Nothing variants): coloured track, white knob. */
    private void drawPill(Canvas c, float twDp, float thDp, float radDp, int offTrack, boolean knobRing) {
        float tw = Ui.dp(twDp), th = Ui.dp(thDp);
        float left = (getWidth() - tw) / 2f, top = (getHeight() - th) / 2f;
        r.set(left, top, left + tw, top + th);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(mix(offTrack, Ui.switchOn(), pos));
        c.drawRoundRect(r, th / 2f, th / 2f, paint);
        float rad = Ui.dp(radDp);
        float inset = (th - 2 * rad) / 2f;
        float cx = left + inset + rad + (tw - 2 * rad - 2 * inset) * pos;
        float cy = top + th / 2f;
        paint.setColor(0x26000000);
        c.drawCircle(cx, cy + Ui.dp(1.2f), rad + Ui.dp(0.4f), paint);
        paint.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cy, rad, paint);
        if (knobRing && pos < 0.5f) {   // One UI / Nothing: a thin ring around the knob while off
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(1.5f));
            paint.setColor(offTrack);
            c.drawCircle(cx, cy, rad, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    /** Material 3: outlined track with a small thumb when off; filled track with a big thumb when on. */
    private void drawMaterial(Canvas c) {
        float tw = Ui.dp(52), th = Ui.dp(32);
        float left = (getWidth() - tw) / 2f, top = (getHeight() - th) / 2f;
        r.set(left, top, left + tw, top + th);
        int on = Ui.switchOn();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(mix(Ui.SURFACE2, on, pos));
        c.drawRoundRect(r, th / 2f, th / 2f, paint);
        if (pos < 1f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(2));
            paint.setColor(mix(Ui.OUTLINE, on, pos));
            r.inset(Ui.dp(1), Ui.dp(1));
            c.drawRoundRect(r, th / 2f, th / 2f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        float rad = Ui.dp(8 + 4 * pos);
        float cx = left + Ui.dp(16) + Ui.dp(20) * pos, cy = top + th / 2f;
        int onThumb = Ui.dark ? Ui.blend(on, 0xFF000000, 0.75f) : 0xFFFFFFFF;
        paint.setColor(mix(Ui.OUTLINE, onThumb, pos));
        c.drawCircle(cx, cy, rad, paint);
        if (pos > 0.6f) {   // the little tick
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Ui.alpha(on, (pos - 0.6f) / 0.4f));
            float s = Ui.dp(4);
            c.drawLine(cx - s, cy, cx - s * 0.25f, cy + s * 0.75f, paint);
            c.drawLine(cx - s * 0.25f, cy + s * 0.75f, cx + s, cy - s * 0.7f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    /** Windows 11: a compact 40x20 track, outlined when off, with a small dot that grows a little when on. */
    private void drawFluent(Canvas c) {
        float tw = Ui.dp(40), th = Ui.dp(20);
        float left = (getWidth() - tw) / 2f, top = (getHeight() - th) / 2f;
        r.set(left, top, left + tw, top + th);
        int on = Ui.switchOn();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.alpha(on, pos));
        c.drawRoundRect(r, th / 2f, th / 2f, paint);
        if (pos < 1f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(1));
            paint.setColor(Ui.alpha(Ui.MUTED, 1f - pos));
            r.inset(Ui.dp(0.5f), Ui.dp(0.5f));
            c.drawRoundRect(r, th / 2f, th / 2f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        float rad = Ui.dp(6 + 1 * pos);
        float cx = left + Ui.dp(10) + Ui.dp(20) * pos, cy = top + th / 2f;
        paint.setColor(mix(Ui.TEXT2, Ui.dark ? 0xFF000000 : 0xFFFFFFFF, pos));
        c.drawCircle(cx, cy, rad, paint);
    }

    /**
     * Liquid Glass switch: while it crosses the track the knob swells into a clear lens (about 1.55x) that
     * magnifies the track under it, then shrinks back to a solid knob and bounces into place.
     */
    private void drawLiquid(Canvas c) {
        float tw = Ui.dp(52), th = Ui.dp(30);
        float left = (getWidth() - tw) / 2f, top = (getHeight() - th) / 2f;
        r.set(left, top, left + tw, top + th);
        int on = Ui.switchOn();
        int off = Ui.dark ? 0x33FFFFFF : 0x26000000;
        float p = Math.max(0f, Math.min(1f, pos));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(mix(off, on, p));
        c.drawRoundRect(r, th / 2f, th / 2f, paint);
        // a soft top highlight on the track
        paint.setColor(0x22FFFFFF);
        android.graphics.RectF hi = new android.graphics.RectF(left + Ui.dp(4), top + Ui.dp(2), left + tw - Ui.dp(4), top + th * 0.45f);
        c.drawRoundRect(hi, th / 4f, th / 4f, paint);

        float lens = (float) Math.sin(Math.PI * p);                       // 0 at rest, 1 mid-way
        float rad = Ui.dp(12.5f) * (1f + 0.55f * lens);
        float rest = Ui.dp(12.5f);
        float inset = (th - 2 * rest) / 2f;
        float cx = left + inset + rest + (tw - 2 * rest - 2 * inset) * pos;   // pos may overshoot: the bounce
        float cy = top + th / 2f;
        // shadow
        paint.setColor(Ui.alpha(0xFF000000, 0.18f * (1f - lens)));
        c.drawCircle(cx, cy + Ui.dp(1.5f), rad, paint);
        // body: solid white at rest, clear glass while moving (the track shows through, brighter, like a lens)
        paint.setColor(Ui.alpha(mix(off, on, p), lens));
        c.drawCircle(cx, cy, rad, paint);
        paint.setColor(Ui.alpha(0xFFFFFFFF, 1f - 0.82f * lens));
        c.drawCircle(cx, cy, rad, paint);
        // rim light, brighter on top
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(1.2f));
        paint.setColor(Ui.alpha(0xFFFFFFFF, 0.55f + 0.4f * lens));
        c.drawArc(new android.graphics.RectF(cx - rad, cy - rad, cx + rad, cy + rad), 200, 140, false, paint);
        paint.setColor(Ui.alpha(0xFFFFFFFF, 0.18f + 0.2f * lens));
        c.drawCircle(cx, cy, rad - Ui.dp(0.6f), paint);
        paint.setStyle(Paint.Style.FILL);
    }
}
