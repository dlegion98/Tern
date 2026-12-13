package com.bastion.browser;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * What makes each style feel like it was built by that company, modelled on their own browsers:
 *   iOS      → Safari (iOS 26): floating glass bar, grabber sheets, springs, a thin blue loading line
 *   One UI   → Samsung Internet (One UI 8): back · forward · tabs · menu toolbar, floating sheets, the big
 *              "view area" title at the top of the start page, a loading bar on a soft track
 *   Material → Chrome (Material 3 Expressive): home · address · tabs · ⋮, the wavy loading indicator with a
 *              stop dot, edge-to-edge bottom sheets with a drag handle, ripples, a big centred wordmark
 *   HyperOS  → Xiaomi's browser: bouncy floating sheets, a glowing loading line, an extra-springy feel
 *   Fluent   → Microsoft Edge: back · address · new tab · tabs · menu, squarer acrylic sheets, a loading
 *              line with a travelling comet, quick connected animations
 *   Nothing  → Nothing OS: dot-matrix everything, a dotted loading line with a red head, a big dot clock
 *   Glass OS → the orb, auras, scooped sheets, lens switches (see Ui)
 */
final class Styles {
    private Styles() {}

    // ------------------------------------------------------------------ default toolbars, per browser

    /** [folded, unfolded] toolbar buttons for each style (used until you customise the toolbar yourself). */
    static String[] defaultBar(int style) {
        switch (style) {
            case Ui.ONEUI: return new String[]{"back,forward,address,tabs,menu", "back,forward,reload,home,address,bookmarks,tabs,menu"};
            case Ui.MATERIAL: return new String[]{"home,address,tabs,menu", "back,forward,reload,address,bookmark,tabs,menu"};
            case Ui.HYPER: return new String[]{"back,address,home,tabs", "back,forward,home,address,newtab,tabs,menu"};
            case Ui.FLUENT: return new String[]{"back,address,newtab,tabs,menu", "back,forward,reload,address,assistant,newtab,tabs,menu"};
            case Ui.NOTHING: return new String[]{"address,tabs", "back,forward,address,newtab,tabs"};
            case Ui.LIQUID: return new String[]{"back,address,assistant,tabs", "sidebar,back,forward,address,assistant,newtab,tabs"};
            default: return new String[]{Panels.BAR_FOLDED, Panels.BAR_UNFOLDED};
        }
    }

    /** Which browser each style is modelled on (shown in the style picker). */
    static String browser(int style) {
        switch (style) {
            case Ui.ONEUI: return "Like Samsung Internet";
            case Ui.MATERIAL: return "Like Chrome";
            case Ui.HYPER: return "Like Xiaomi's browser";
            case Ui.FLUENT: return "Like Microsoft Edge";
            case Ui.NOTHING: return "Like Nothing OS";
            case Ui.LIQUID: return "Fluid AI glass";
            default: return "Like Safari";
        }
    }

    // ------------------------------------------------------------------ loading indicators

    /** How tall the loading indicator needs to be (the wavy and dotted ones need room). */
    static int progressHeight() {
        switch (Ui.style) {
            case Ui.MATERIAL: return Ui.dp(8);
            case Ui.NOTHING: return Ui.dp(5);
            case Ui.HYPER: return Ui.dp(5);
            case Ui.ONEUI: case Ui.FLUENT: case Ui.LIQUID: return Ui.dp(3);
            default: return Ui.dp(2);
        }
    }

    /**
     * The loading indicator, drawn up to its level (0..10000). Each style's own: Safari's thin line, Samsung's bar
     * on a track, Chrome's wavy line, Xiaomi's glowing line, Edge's travelling comet, Nothing's dots, Glass OS's
     * iridescent shimmer.
     */
    static final class Progress extends Drawable implements Runnable {
        final int style, accent;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        boolean running;

        Progress(int accent) { this.style = Ui.style; this.accent = accent; p.setStrokeCap(Paint.Cap.ROUND); }

        private boolean animated() { return Ui.motion != 2 && (style == Ui.MATERIAL || style == Ui.FLUENT || style == Ui.LIQUID || style == Ui.HYPER); }

        @Override protected boolean onLevelChange(int level) {
            invalidateSelf();
            if (animated() && level > 0 && level < 10000 && !running) { running = true; scheduleSelf(this, SystemClock.uptimeMillis() + 16); }
            return true;
        }

        @Override public void run() {
            if (getLevel() <= 0 || getLevel() >= 10000 || !isVisible()) { running = false; return; }
            invalidateSelf();
            scheduleSelf(this, SystemClock.uptimeMillis() + 16);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), f = getLevel() / 10000f, end = b.left + w * f;
            float t = (SystemClock.uptimeMillis() % 100000) / 1000f;
            float cy = b.top + b.height() / 2f;
            p.setShader(null);
            p.setMaskFilter(null);
            p.setStyle(Paint.Style.STROKE);
            switch (style) {
                case Ui.MATERIAL: {
                    // M3 Expressive: a wavy active line, a gap, the flat track, and the stop dot at the end
                    float amp = Ui.dp(2.2f), wl = Ui.dp(26), sw = Ui.dp(3.2f);
                    p.setStrokeWidth(sw);
                    p.setColor(Ui.alpha(accent, 0.24f));
                    float gap = Ui.dp(5);
                    if (end + gap < b.right - Ui.dp(6)) c.drawLine(end + gap, cy, b.right - Ui.dp(6), cy, p);
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(accent);
                    c.drawCircle(b.right - Ui.dp(2), cy, Ui.dp(2), p);
                    p.setStyle(Paint.Style.STROKE);
                    path.reset();
                    float phase = t * wl * 1.3f;
                    for (float x = b.left + sw / 2; x <= end; x += Ui.dp(1.5f)) {
                        float y = cy + amp * (float) Math.sin((x + phase) / wl * Math.PI * 2);
                        if (x == b.left + sw / 2) path.moveTo(x, y); else path.lineTo(x, y);
                    }
                    p.setColor(accent);
                    c.drawPath(path, p);
                    break;
                }
                case Ui.ONEUI: {
                    p.setStrokeWidth(b.height());
                    p.setColor(Ui.alpha(accent, 0.18f));
                    c.drawLine(b.left + b.height() / 2f, cy, b.right - b.height() / 2f, cy, p);
                    p.setColor(accent);
                    if (f > 0) c.drawLine(b.left + b.height() / 2f, cy, Math.max(b.left + b.height() / 2f, end - b.height() / 2f), cy, p);
                    break;
                }
                case Ui.HYPER: {
                    float sw = Ui.dp(2.5f);
                    p.setStrokeWidth(sw);
                    p.setShader(new android.graphics.LinearGradient(b.left, 0, Math.max(b.left + 1, end), 0, Ui.alpha(accent, 0.35f), accent, android.graphics.Shader.TileMode.CLAMP));
                    c.drawLine(b.left, cy, end, cy, p);
                    // the glowing head breathes
                    p.setShader(null);
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(Ui.alpha(accent, 0.35f + 0.25f * (float) Math.sin(t * 6)));
                    c.drawCircle(end, cy, Ui.dp(2.4f), p);
                    break;
                }
                case Ui.FLUENT: {
                    float sw = b.height();
                    p.setStrokeWidth(sw);
                    p.setStrokeCap(Paint.Cap.BUTT);
                    p.setColor(accent);
                    c.drawLine(b.left, cy, end, cy, p);
                    // a lighter comet travelling along the filled part
                    float cw = Ui.dp(60), cx = b.left + ((t * Ui.dp(260)) % Math.max(1, end - b.left + cw)) - cw;
                    p.setShader(new android.graphics.LinearGradient(cx, 0, cx + cw, 0, new int[]{0x00FFFFFF, 0x88FFFFFF, 0x00FFFFFF}, null, android.graphics.Shader.TileMode.CLAMP));
                    c.save();
                    c.clipRect(b.left, b.top, end, b.bottom);
                    c.drawLine(cx, cy, cx + cw, cy, p);
                    c.restore();
                    p.setStrokeCap(Paint.Cap.ROUND);
                    break;
                }
                case Ui.NOTHING: {
                    // dot-matrix: dots fill in left to right; the newest one is red
                    p.setStyle(Paint.Style.FILL);
                    float step = Ui.dp(7), r = Ui.dp(1.6f);
                    int lastLit = -1, i = 0;
                    for (float x = b.left + step / 2; x < b.right; x += step, i++) if (x <= end) lastLit = i;
                    i = 0;
                    for (float x = b.left + step / 2; x < b.right; x += step, i++) {
                        boolean lit = x <= end;
                        p.setColor(i == lastLit ? 0xFFD71921 : lit ? Ui.TEXT : Ui.alpha(Ui.TEXT, 0.14f));
                        c.drawCircle(x, cy, r, p);
                    }
                    break;
                }
                case Ui.LIQUID: {
                    p.setStrokeWidth(b.height());
                    android.graphics.LinearGradient g = new android.graphics.LinearGradient(0, 0, Ui.dp(240), 0, Ui.IRIS, null, android.graphics.Shader.TileMode.MIRROR);
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    m.setTranslate(t * Ui.dp(120), 0);
                    g.setLocalMatrix(m);
                    p.setShader(g);
                    c.drawLine(b.left + b.height() / 2f, cy, Math.max(b.left + b.height() / 2f, end), cy, p);
                    break;
                }
                default: {
                    // Safari: a thin blue line
                    p.setStrokeWidth(b.height());
                    p.setStrokeCap(Paint.Cap.BUTT);
                    p.setColor(accent);
                    c.drawLine(b.left, cy, end, cy, p);
                    p.setStrokeCap(Paint.Cap.ROUND);
                }
            }
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ------------------------------------------------------------------ sheets

    /** The little thing at the top of a sheet: Safari's grabber, Chrome's drag handle, Nothing's dots, the orb… */
    static View sheetHandle(Context c, LinearLayout.LayoutParams[] lpOut) {
        LinearLayout.LayoutParams lp;
        View v;
        switch (Ui.style) {
            case Ui.LIQUID:
                v = new Ui.Orb(c);
                lp = Ui.lp(Ui.dp(22), Ui.dp(22));
                lp.bottomMargin = Ui.dp(8);
                break;
            case Ui.MATERIAL:
                v = new View(c);
                v.setBackground(Ui.round(Ui.OUTLINE, 2));
                lp = Ui.lp(Ui.dp(32), Ui.dp(4));
                lp.topMargin = Ui.dp(10);
                lp.bottomMargin = Ui.dp(18);
                break;
            case Ui.NOTHING: {
                LinearLayout dots = Ui.row(c);
                for (int i = 0; i < 3; i++) {
                    View d = new View(c);
                    d.setBackground(Ui.round(i == 1 ? 0xFFD71921 : Ui.MUTED, 3));
                    dots.addView(d, Ui.margins(Ui.lp(Ui.dp(5), Ui.dp(5)), 3, 0, 3, 0));
                }
                v = dots;
                lp = Ui.lp(-2, Ui.dp(5));
                lp.bottomMargin = Ui.dp(16);
                break;
            }
            case Ui.ONEUI: case Ui.FLUENT:
                // Samsung and Microsoft sheets have no grabber: just a little breathing room
                v = new View(c);
                lp = Ui.lp(1, Ui.dp(6));
                break;
            case Ui.HYPER:
                v = new View(c);
                v.setBackground(Ui.round(Ui.LINE2, 3));
                lp = Ui.lp(Ui.dp(28), Ui.dp(5));
                lp.bottomMargin = Ui.dp(14);
                break;
            default:
                v = new View(c);
                v.setBackground(Ui.round(Ui.LINE2, 2));
                lp = Ui.lp(Ui.dp(36), Ui.dp(5));
                lp.bottomMargin = Ui.dp(14);
        }
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lpOut[0] = lp;
        return v;
    }

    /** The sheet's surface. */
    static Drawable sheetBackground(boolean wide) {
        switch (Ui.style) {
            case Ui.LIQUID: return new Ui.GlassShape(Ui.alpha(Ui.CARD, Ui.dark ? 0.94f : 0.92f), Ui.dp(34), Ui.dp(20), false);
            case Ui.MATERIAL: {
                // M3 bottom sheet: tonal surface, 28dp top corners, square bottom (all round when it floats, unfolded)
                GradientDrawable g = new GradientDrawable();
                g.setColor(Ui.SURFACE);
                float r = Ui.dp(28), b = wide ? r : 0;
                g.setCornerRadii(new float[]{r, r, r, r, b, b, b, b});
                return g;
            }
            case Ui.ONEUI: return Ui.round(Ui.CARD, 26);
            case Ui.FLUENT: return Ui.roundStroke(Ui.alpha(Ui.CARD, Ui.dark ? 0.97f : 0.96f), 8, Ui.LINE2, 0.8f);   // Edge: acrylic-like card, fine border
            case Ui.NOTHING: {
                GradientDrawable g = Ui.round(Ui.BG, 22);
                g.setStroke(Math.max(1, Ui.dp(1)), Ui.LINE2);
                return g;
            }
            case Ui.HYPER: return Ui.glass(32, Ui.dark ? 0.94f : 0.92f);
            default: return Ui.glass(34, Ui.dark ? 0.90f : 0.86f);
        }
    }

    /** Where a sheet sits on a phone: Samsung and Xiaomi float theirs, Chrome and Edge attach to the bottom edge. */
    static void sheetMargins(FrameLayout.LayoutParams lp) {
        switch (Ui.style) {
            case Ui.MATERIAL: lp.setMargins(0, Ui.dp(56), 0, 0); break;
            case Ui.FLUENT: lp.setMargins(Ui.dp(4), Ui.dp(56), Ui.dp(4), Ui.dp(4)); break;
            case Ui.ONEUI: lp.setMargins(Ui.dp(12), Ui.dp(56), Ui.dp(12), Ui.dp(14)); break;
            case Ui.HYPER: lp.setMargins(Ui.dp(10), Ui.dp(56), Ui.dp(10), Ui.dp(10)); break;
            default: lp.setMargins(Ui.dp(8), Ui.dp(56), Ui.dp(8), Ui.dp(8));
        }
    }

    /** How a sheet arrives: each company's own entrance. */
    static void enter(View sv, boolean wide, int screenH) {
        if (wide) {
            switch (Ui.style) {
                case Ui.NOTHING: sv.setAlpha(0f); sv.animate().alpha(1f).setDuration(Ui.d(140)).start(); return;
                case Ui.FLUENT: sv.setAlpha(0f); sv.setTranslationY(Ui.dp(24)); sv.animate().alpha(1f).translationY(0).setDuration(Ui.d(220)).setInterpolator(Ui.iosEase()).start(); return;
                default:
                    sv.setScaleX(0.92f); sv.setScaleY(0.92f); sv.setAlpha(0f);
                    sv.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Ui.d(Ui.style == Ui.HYPER ? 560 : 460)).setInterpolator(Ui.style == Ui.HYPER ? Ui.bouncy() : Ui.spring()).start();
                    return;
            }
        }
        switch (Ui.style) {
            case Ui.NOTHING:   // crisp: no travel, just there
                sv.setAlpha(0f);
                sv.animate().alpha(1f).setDuration(Ui.d(140)).start();
                break;
            case Ui.ONEUI:     // One UI pop-up: rises a little and fades in, smooth sine easing
                sv.setAlpha(0f); sv.setTranslationY(Ui.dp(60)); sv.setScaleX(0.97f); sv.setScaleY(0.97f);
                sv.animate().alpha(1f).translationY(0).scaleX(1f).scaleY(1f).setDuration(Ui.d(380)).setInterpolator(Ui.iosEase()).start();
                break;
            case Ui.FLUENT:    // Edge: quick, decelerating slide
                sv.setTranslationY(screenH * 0.35f);
                sv.animate().translationY(0).setDuration(Ui.d(260)).setInterpolator(Ui.iosEase()).start();
                break;
            case Ui.MATERIAL:  // M3: emphasised decelerate from the edge
                sv.setTranslationY(screenH * 0.6f);
                sv.animate().translationY(0).setDuration(Ui.d(500)).setInterpolator(Ui.iosEase()).start();
                break;
            case Ui.HYPER:     // HyperOS: a bouncy arrival
                sv.setTranslationY(screenH * 0.6f);
                sv.animate().translationY(0).setDuration(Ui.d(640)).setInterpolator(Ui.bouncy()).start();
                break;
            default:           // Safari (and Glass OS): a soft spring from the bottom
                sv.setTranslationY(screenH * 0.6f);
                sv.animate().translationY(0).setDuration(Ui.d(520)).setInterpolator(Ui.spring()).start();
        }
    }

    // ------------------------------------------------------------------ text that arrives

    /**
     * Headline entrances: Glass OS resolves letter by letter out of blur; Nothing types it out with a red block
     * cursor; Material's headline slides up word by word; the rest let the list motion do the talking.
     */
    static void headline(final TextView t) {
        if (!Ui.rich()) return;
        if (Ui.style == Ui.LIQUID) { Ui.typeIn(t); return; }
        final CharSequence full = t.getText();
        final int n = full.length();
        if (n == 0) return;
        if (Ui.style == Ui.NOTHING) {
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofInt(0, n);
            va.setDuration(Ui.d(Math.min(800, 40L * n)));
            va.setInterpolator(new android.view.animation.LinearInterpolator());
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    int k = (Integer) a.getAnimatedValue();
                    android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(full.subSequence(0, k));
                    if (k < n) {
                        sb.append("█");
                        sb.setSpan(new android.text.style.ForegroundColorSpan(0xFFD71921), sb.length() - 1, sb.length(), 0);
                        // keep the line from jumping: the rest is there, just invisible
                        int s0 = sb.length();
                        sb.append(full.subSequence(k, n));
                        sb.setSpan(new android.text.style.ForegroundColorSpan(0x00000000), s0, sb.length(), 0);
                    }
                    t.setText(sb);
                }
            });
            va.addListener(new android.animation.AnimatorListenerAdapter() { public void onAnimationEnd(android.animation.Animator a) { t.setText(full); } });
            va.start();
        } else if (Ui.style == Ui.MATERIAL) {
            t.setAlpha(0f);
            t.setTranslationY(Ui.dp(18));
            t.animate().alpha(1f).translationY(0).setDuration(Ui.d(600)).setInterpolator(Ui.iosEase()).start();
        } else if (Ui.style == Ui.HYPER) {
            t.setScaleX(0.9f); t.setScaleY(0.9f); t.setAlpha(0f);
            t.setPivotX(0);
            t.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Ui.d(620)).setInterpolator(Ui.bouncy()).start();
        }
    }

    // ------------------------------------------------------------------ the tabs button

    /** The tabs button's frame: Safari's rounded square, Chrome's square outline, Samsung's filled tile, Nothing's circle… */
    static Drawable tabsFrame() {
        switch (Ui.style) {
            case Ui.MATERIAL: return Ui.roundStroke(0x00000000, 4, Ui.TEXT2, 2f);
            case Ui.ONEUI: return Ui.roundStroke(Ui.alpha(Ui.TEXT, 0.08f), 8, Ui.TEXT2, 1.6f);
            case Ui.FLUENT: return Ui.roundStroke(0x00000000, 3, Ui.TEXT2, 1.5f);
            case Ui.NOTHING: return Ui.roundStroke(0x00000000, 11, Ui.TEXT2, 1.4f);
            case Ui.HYPER: return Ui.roundStroke(0x00000000, 8, Ui.TEXT2, 2f);
            case Ui.LIQUID: return new Ui.GlassShape(Ui.alpha(Ui.TEXT, 0.06f), Ui.dp(8), 0, true);
            default: return Ui.roundStroke(0x00000000, 7, Ui.TEXT2, 1.8f);
        }
    }

    /** The address field: Safari's grey capsule, Chrome's tonal field, Samsung's soft tile, Nothing's outline, Glass OS's glass. */
    static Drawable pill(boolean priv) {
        int base = priv ? (Ui.dark ? 0xFF2E2441 : 0xFFE6DEF7) : (Ui.dark ? 0xFF2C2C2E : 0xFFE9E9EB);
        switch (Ui.style) {
            case Ui.MATERIAL: return Ui.round(priv ? base : Ui.SURFACE2, 24);
            case Ui.ONEUI: return Ui.round(priv ? base : Ui.alpha(Ui.TEXT, Ui.dark ? 0.10f : 0.06f), 22);
            case Ui.NOTHING: return Ui.roundStroke(priv ? base : 0x00000000, 22, Ui.LINE2, 1.2f);
            case Ui.FLUENT: return Ui.roundStroke(priv ? base : Ui.CARD, 8, Ui.LINE2, 0.8f);
            case Ui.LIQUID: return new Ui.GlassShape(priv ? base : Ui.alpha(Ui.CARD2, 0.95f), Ui.dp(22), 0, false);
            default: return Ui.round(base, 22);
        }
    }
}
