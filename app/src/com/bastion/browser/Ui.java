package com.bastion.browser;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small view-building helpers so the UI can be written in code without AndroidX. */
final class Ui {
    static float density = 3f;

    // Theme colours. Dark is true AMOLED black; light is a clean white.
    static boolean dark = true;
    static int BG, SURFACE, SURFACE2, LINE, LINE2, TEXT, TEXT2, MUTED, DIM, FG, ON_ACCENT, THUMB_OFF, WARN;
    /** Material 3 tonal roles, all tinted by the seed colour (wallpaper colour with Material You). */
    static int CARD, CARD2, CHIP, SEL, DIVIDER, OUTLINE, PRIMARY_CONT, ON_PRIMARY_CONT;
    /** True when colours come from the wallpaper (Material You, Android 12+). */
    static boolean dynamic;
    static final int[] SPACE_COLORS = {0xFF7CF2B0, 0xFF8AB4F8, 0xFFFDBA74, 0xFFC4B5FD, 0xFFF28B82, 0xFFFDD663};
    /** Deeper versions of the Space colours that stay readable on white. */
    static final int[] SPACE_COLORS_LIGHT = {0xFF0A8A52, 0xFF1A62D6, 0xFFC2560C, 0xFF6A4BD6, 0xFFC4352B, 0xFF946C00};

    // ------------------------------------------------------------------ overall UI styles

    /** The look of the whole app: colours, corners, type, switches and section headers. */
    static final String[] STYLES = {"iOS", "One UI", "Material You", "HyperOS", "Fluent", "Nothing", "Glass OS"};
    static final String[] STYLE_NOTES = {"Apple's grouped lists and green switches", "Samsung's big rounded cards and blue switches",
            "Google's tonal colours from your wallpaper", "Xiaomi's clean white and blue", "Windows 11: compact, square, calm", "Monochrome with red, and dot-matrix headings",
            "Fluid glass: a glowing orb, warm auras, scooped sheets, lens switches and stretchy presses"};
    static final int IOS = 0, ONEUI = 1, MATERIAL = 2, HYPER = 3, FLUENT = 4, NOTHING = 5, LIQUID = 6;
    static final int[] STYLE_ACCENT_DARK = {0xFF0A84FF, 0xFF3E91FF, 0xFFD0BCFF, 0xFF3482FF, 0xFF60CDFF, 0xFFE8202E, 0xFF3291FF};
    static final int[] STYLE_ACCENT_LIGHT = {0xFF007AFF, 0xFF0381FE, 0xFF6750A4, 0xFF0D84FF, 0xFF005FB8, 0xFFD71921, 0xFF0A74F0};
    static final float[] STYLE_CORNERS = {1f, 1.15f, 1.1f, 1.05f, 0.38f, 1f, 1.25f};
    /** Preview swatches: background, card, text (dark) then the same for light. */
    static final int[][] STYLE_SWATCH = {
            {0xFF000000, 0xFF1C1C1E, 0xFFFFFFFF, 0xFFF2F2F7, 0xFFFFFFFF, 0xFF000000},
            {0xFF000000, 0xFF181818, 0xFFFAFAFA, 0xFFF4F4F4, 0xFFFDFDFD, 0xFF000000},
            {0xFF141218, 0xFF211F26, 0xFFE6E0E9, 0xFFFEF7FF, 0xFFF3EDF7, 0xFF1D1B20},
            {0xFF000000, 0xFF1C1C1C, 0xFFFFFFFF, 0xFFF7F7F7, 0xFFFFFFFF, 0xFF000000},
            {0xFF202020, 0xFF2D2D2D, 0xFFFFFFFF, 0xFFF3F3F3, 0xFFFBFBFB, 0xFF1B1B1B},
            {0xFF000000, 0xFF121212, 0xFFFFFFFF, 0xFFF4F4F4, 0xFFFFFFFF, 0xFF000000},
            {0xFF070A12, 0xFF1A2030, 0xFFFFFFFF, 0xFFE9EEF5, 0xFFFFFFFF, 0xFF0B0F19}};
    static int style = IOS;
    /** The current accent (seed) colour, kept for switches and headers. */
    static int seed = 0xFF0A84FF;

    static int styleAccent() { return dark ? STYLE_ACCENT_DARK[style] : STYLE_ACCENT_LIGHT[style]; }

    static {
        apply(true);
    }

    static void apply(boolean isDark) {
        dark = isDark;
        // iOS system colours (systemBackground, secondarySystemGroupedBackground, label, secondaryLabel, separator…)
        if (isDark) {
            BG = 0xFF000000;
            SURFACE = 0xFF1C1C1E;
            SURFACE2 = 0xFF2C2C2E;
            LINE = 0xFF38383A;
            LINE2 = 0xFF48484A;
            TEXT = 0xFFFFFFFF;
            TEXT2 = 0xFFD1D1D6;
            MUTED = 0xFF8E8E93;
            DIM = 0xFF48484A;
            FG = 0xFFFFFFFF;
            ON_ACCENT = 0xFF000000;
            THUMB_OFF = 0xFFFFFFFF;
            WARN = 0xFFFFD60A;
        } else {
            BG = 0xFFF2F2F7;
            SURFACE = 0xFFFFFFFF;
            SURFACE2 = 0xFFE5E5EA;
            LINE = 0xFFE5E5EA;
            LINE2 = 0xFFC7C7CC;
            TEXT = 0xFF000000;
            TEXT2 = 0xFF3C3C43;
            MUTED = 0xFF6D6D72;
            DIM = 0xFFC7C7CC;
            FG = 0xFF000000;
            ON_ACCENT = 0xFFFFFFFF;
            THUMB_OFF = 0xFFFFFFFF;
            WARN = 0xFFB25000;
        }
        // each style's own neutrals
        switch (style) {
            case ONEUI:
                if (isDark) { BG = 0xFF000000; SURFACE = 0xFF181818; SURFACE2 = 0xFF252525; LINE = 0xFF2E2E2E; LINE2 = 0xFF3D3D3D; TEXT = 0xFFFAFAFA; TEXT2 = 0xFFD6D6D6; MUTED = 0xFF9A9A9A; DIM = 0xFF4A4A4A; }
                else { BG = 0xFFF4F4F4; SURFACE = 0xFFFDFDFD; SURFACE2 = 0xFFEAEAEA; LINE = 0xFFE6E6E6; LINE2 = 0xFFCFCFCF; TEXT = 0xFF000000; TEXT2 = 0xFF333333; MUTED = 0xFF7A7A7A; DIM = 0xFFCCCCCC; }
                break;
            case HYPER:
                if (isDark) { BG = 0xFF000000; SURFACE = 0xFF1C1C1C; SURFACE2 = 0xFF2A2A2A; LINE = 0xFF2F2F2F; LINE2 = 0xFF3F3F3F; TEXT2 = 0xFFCCCCCC; MUTED = 0xFF8C8C8C; }
                else { BG = 0xFFF7F7F7; SURFACE = 0xFFFFFFFF; SURFACE2 = 0xFFEFEFEF; LINE = 0xFFEBEBEB; LINE2 = 0xFFD5D5D5; TEXT2 = 0xFF333333; MUTED = 0xFF8C8C8C; }
                break;
            case FLUENT:
                if (isDark) { BG = 0xFF202020; SURFACE = 0xFF2D2D2D; SURFACE2 = 0xFF383838; LINE = 0xFF3A3A3A; LINE2 = 0xFF4A4A4A; TEXT2 = 0xFFD0D0D0; MUTED = 0xFF9D9D9D; DIM = 0xFF505050; }
                else { BG = 0xFFF3F3F3; SURFACE = 0xFFFBFBFB; SURFACE2 = 0xFFEDEDED; LINE = 0xFFE5E5E5; LINE2 = 0xFFCCCCCC; TEXT = 0xFF1B1B1B; TEXT2 = 0xFF3B3B3B; MUTED = 0xFF6E6E6E; }
                break;
            case NOTHING:
                if (isDark) { BG = 0xFF000000; SURFACE = 0xFF121212; SURFACE2 = 0xFF1E1E1E; LINE = 0xFF262626; LINE2 = 0xFF363636; TEXT2 = 0xFFCFCFCF; MUTED = 0xFF8A8A8A; }
                else { BG = 0xFFF4F4F4; SURFACE = 0xFFFFFFFF; SURFACE2 = 0xFFEBEBEB; LINE = 0xFFE3E3E3; LINE2 = 0xFFCACACA; TEXT2 = 0xFF2E2E2E; MUTED = 0xFF7C7C7C; }
                break;
            case LIQUID:
                // a deep, slightly blue night (or a cool frosted day) so the glass has something to catch light against
                if (isDark) { BG = 0xFF070A12; SURFACE = 0xFF171C29; SURFACE2 = 0xFF222939; LINE = 0x24FFFFFF; LINE2 = 0x3DFFFFFF; TEXT = 0xFFFFFFFF; TEXT2 = 0xFFD7DCE6; MUTED = 0xFF8C95A8; DIM = 0xFF3A4254; }
                else { BG = 0xFFE9EEF5; SURFACE = 0xFFFFFFFF; SURFACE2 = 0xFFF1F4F9; LINE = 0x1A0B1530; LINE2 = 0x330B1530; TEXT = 0xFF0B0F19; TEXT2 = 0xFF2A3142; MUTED = 0xFF6B7385; DIM = 0xFFC9D0DC; }
                break;
            default: break;   // iOS and Material (Material is tinted in applyTonal)
        }
        applyTonal(isDark ? 0xFF8AB4F8 : 0xFF1A62D6);
    }

    /** Builds the tonal surfaces from a seed colour, the way Material You does. */
    static void applyTonal(int seed) {
        Ui.seed = seed;
        if (style != IOS) { applyStyleTonal(seed); return; }
        // iOS keeps its greys neutral; only selection and highlighted chips take the accent colour
        if (dark) {
            CARD = 0xFF1C1C1E;
            CARD2 = 0xFF2C2C2E;
            CHIP = 0xFF2C2C2E;
            SEL = blend(0xFF2C2C2E, seed, 0.30f);
            DIVIDER = 0xFF38383A;
            OUTLINE = 0xFF545458;
            PRIMARY_CONT = blend(seed, 0xFF000000, 0.62f);
            ON_PRIMARY_CONT = blend(seed, 0xFFFFFFFF, 0.70f);
        } else {
            BG = 0xFFF2F2F7;
            CARD = 0xFFFFFFFF;
            CARD2 = 0xFFF2F2F7;
            CHIP = 0xFFE9E9EB;
            SEL = blend(0xFFFFFFFF, seed, 0.18f);
            DIVIDER = 0xFFD8D8DC;
            OUTLINE = 0xFFC7C7CC;
            PRIMARY_CONT = blend(seed, 0xFFFFFFFF, 0.80f);
            ON_PRIMARY_CONT = blend(seed, 0xFF000000, 0.55f);
        }
    }

    /** Surfaces for the non-iOS styles. Material You tints everything with the seed; the others stay neutral. */
    private static void applyStyleTonal(int seed) {
        if (style == MATERIAL) {
            if (dark) {
                BG = blend(0xFF111014, seed, 0.06f); SURFACE = blend(0xFF1D1B20, seed, 0.09f); SURFACE2 = blend(0xFF2B2930, seed, 0.11f);
                CARD = blend(0xFF1D1B20, seed, 0.10f); CARD2 = blend(0xFF2B2930, seed, 0.12f); CHIP = blend(0xFF2B2930, seed, 0.16f);
                DIVIDER = blend(0xFF36343B, seed, 0.10f); OUTLINE = blend(0xFF938F99, seed, 0.12f);
                LINE = DIVIDER; LINE2 = blend(0xFF49454F, seed, 0.12f); TEXT = 0xFFE6E0E9; TEXT2 = blend(0xFFCAC4D0, seed, 0.08f); MUTED = blend(0xFF938F99, seed, 0.10f);
                PRIMARY_CONT = blend(seed, 0xFF000000, 0.55f); ON_PRIMARY_CONT = blend(seed, 0xFFFFFFFF, 0.75f);
            } else {
                BG = blend(0xFFFEF7FF, seed, 0.03f); SURFACE = blend(0xFFF7F2FA, seed, 0.06f); SURFACE2 = blend(0xFFECE6F0, seed, 0.08f);
                CARD = blend(0xFFF3EDF7, seed, 0.07f); CARD2 = blend(0xFFE8E2EC, seed, 0.09f); CHIP = blend(0xFFE8DEF8, seed, 0.18f);
                DIVIDER = blend(0xFFE0DAE4, seed, 0.06f); OUTLINE = blend(0xFF79747E, seed, 0.10f);
                LINE = DIVIDER; LINE2 = blend(0xFFCAC4D0, seed, 0.08f); TEXT = 0xFF1D1B20; TEXT2 = blend(0xFF49454F, seed, 0.08f); MUTED = blend(0xFF6F6A75, seed, 0.10f);
                PRIMARY_CONT = blend(seed, 0xFFFFFFFF, 0.78f); ON_PRIMARY_CONT = blend(seed, 0xFF000000, 0.6f);
            }
            SEL = PRIMARY_CONT;
            DIM = LINE2;
            return;
        }
        CARD = SURFACE;
        CARD2 = dark ? SURFACE2 : BG;
        CHIP = SURFACE2;
        DIVIDER = LINE;
        OUTLINE = LINE2;
        SEL = blend(dark ? SURFACE2 : SURFACE, seed, dark ? 0.28f : 0.16f);
        PRIMARY_CONT = dark ? blend(seed, 0xFF000000, 0.62f) : blend(seed, 0xFFFFFFFF, 0.82f);
        ON_PRIMARY_CONT = dark ? blend(seed, 0xFFFFFFFF, 0.70f) : blend(seed, 0xFF000000, 0.55f);
        if (style == ONEUI && !dark) CARD2 = 0xFFF4F4F4;
        if (style == LIQUID) {   // glass picks up a breath of the accent
            CARD = blend(SURFACE, seed, dark ? 0.06f : 0.025f);
            CARD2 = dark ? blend(SURFACE2, seed, 0.08f) : BG;
            CHIP = blend(SURFACE2, seed, dark ? 0.10f : 0.06f);
        }
    }

    /** The colour of a switch that's on: iOS green, Nothing red, otherwise the accent colour. */
    static int switchOn() {
        if (style == IOS) return dark ? 0xFF30D158 : 0xFF34C759;
        if (style == NOTHING) return styleAccent();
        return seed;
    }

    /** Space colour adjusted for the current theme. */
    static int accent(int spaceColor) {
        if (dark) return spaceColor;
        for (int i = 0; i < SPACE_COLORS.length; i++) if (SPACE_COLORS[i] == spaceColor) return SPACE_COLORS_LIGHT[i];
        return blend(spaceColor, 0xFF000000, 0.4f);
    }

    static int dialogTheme() {
        return dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }
    static final int[] TILE_COLORS = {0xFFF28B82, 0xFF8AB4F8, 0xFF81C995, 0xFFFDD663, 0xFFC4B5FD, 0xFFFDBA74, 0xFF78D9EC, 0xFFFF8BCB};

    private Ui() {}

    static void init(Context c) { density = c.getResources().getDisplayMetrics().density; loadLook(c); }

    static int dp(float v) { return Math.round(v * density); }

    static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        if (style == LIQUID && (color >>> 24) > 0x20) {
            // Liquid Glass: lit from above (a lighter top edge fading into the colour) with a fine bright rim
            int a = color >>> 24;
            g.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            g.setColors(new int[]{blend(color, (a << 24) | 0xFFFFFF, dark ? 0.10f : 0.35f), color, blend(color, (a << 24), dark ? 0.0f : 0.03f)});
            g.setStroke(Math.max(1, dp(0.8f)), dark ? 0x2EFFFFFF : 0x80FFFFFF);
        } else g.setColor(color);
        // Fluent is squarer everywhere (pills stay pills: big radii are clamped by the view's height anyway)
        g.setCornerRadius(dp(style == FLUENT && radiusDp < 100 ? Math.min(radiusDp, 8f) : radiusDp));
        return g;
    }

    static GradientDrawable roundStroke(int color, float radiusDp, int stroke, float strokeDp) {
        GradientDrawable g = round(color, radiusDp);
        g.setStroke(Math.max(1, dp(strokeDp)), stroke);
        return g;
    }

    static Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x33FFFFFF : 0x1F000000), content, content == null ? round(0xFFFFFFFF, 999) : null);
    }

    static int alpha(int color, float a) {
        return (Math.round(a * 255) << 24) | (color & 0x00FFFFFF);
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        // One UI / iOS weights: medium for labels and buttons, bold only for large titles
        t.setTypeface(face(sp, bold));
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Type for the current style: iOS/One UI/HyperOS bold titles, Material's regular headlines, Fluent's semibold, Nothing's dot-matrix. */
    static Typeface face(float sp, boolean bold) {
        if (!bold) return Typeface.create("sans-serif", Typeface.NORMAL);
        boolean title = sp >= 20;
        switch (style) {
            case MATERIAL: return title ? Typeface.create("sans-serif", Typeface.NORMAL) : Typeface.create("sans-serif-medium", Typeface.NORMAL);
            case FLUENT: return Typeface.create("sans-serif-medium", Typeface.NORMAL);
            case NOTHING: return title ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.create("sans-serif-medium", Typeface.NORMAL);
            default: return title ? Typeface.create("sans-serif", Typeface.BOLD) : Typeface.create("sans-serif-medium", Typeface.NORMAL);
        }
    }

    /** Section headings: iOS small caps, Material accent-coloured, Fluent semibold, Nothing monospace caps, One UI/HyperOS quiet grey. */
    static TextView label(Context c, String s) {
        TextView t;
        switch (style) {
            case MATERIAL:
                t = text(c, sentence(s), 14, seed, true);
                break;
            case FLUENT:
                t = text(c, sentence(s), 14, TEXT, true);
                break;
            case NOTHING:
                t = text(c, s.toUpperCase(), 12, MUTED, false);
                t.setTypeface(Typeface.MONOSPACE);
                t.setLetterSpacing(0.08f);
                return t;
            case ONEUI: case HYPER:
                t = text(c, sentence(s), 13.5f, MUTED, false);
                break;
            default:
                t = text(c, s.toUpperCase(), 12.5f, MUTED, false);
                t.setLetterSpacing(0.03f);
        }
        return t;
    }

    private static String sentence(String s) {
        if (s == null || s.isEmpty()) return "";
        String l = s.equals(s.toUpperCase()) && s.length() > 1 ? s.charAt(0) + s.substring(1).toLowerCase() : s;
        return Character.toUpperCase(l.charAt(0)) + l.substring(1);
    }

    static TextView single(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static ImageView icon(Context c, int res, int tint, int sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setColorFilter(tint, PorterDuff.Mode.SRC_IN);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    static ImageButton iconButton(Context c, int res, int tint, int bg, int sizeDp, String desc) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(res);
        b.setColorFilter(tint, PorterDuff.Mode.SRC_IN);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setContentDescription(desc);
        b.setBackground(ripple(bg == 0 ? null : round(bg, sizeDp / 2f)));
        int pad = dp(sizeDp) / 2 - dp(11);
        b.setPadding(pad, pad, pad, pad);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        b.setLayoutParams(lp);
        return b;
    }

    static TextView pillButton(Context c, String s, int bg, int fg) {
        TextView t = text(c, s, 14, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        t.setMinHeight(dp(44));
        t.setBackground(ripple(round(bg, 22)));
        t.setClickable(true);
        return t;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static View space(Context c) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return v;
    }

    static View gap(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(dp), dp(dp)));
        return v;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(SURFACE2);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    static LinearLayout.LayoutParams lpw(int h) { return new LinearLayout.LayoutParams(0, h, 1f); }

    static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, int l, int t, int r, int b) {
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    static FrameLayout.LayoutParams flp(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }

    /** A rounded letter tile used when a site has no favicon yet. */
    static TextView letterTile(Context c, String name, int sizeDp, float radiusDp) {
        String letter = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
        TextView t = text(c, letter, sizeDp * 0.45f, 0xFF0F1115, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(tileColor(name), radiusDp));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return t;
    }

    static int tileColor(String key) {
        int h = key == null ? 0 : key.hashCode();
        return TILE_COLORS[Math.abs(h % TILE_COLORS.length)];
    }

    static String host(String url) {
        if (url == null) return "";
        try {
            String h = Uri.parse(url).getHost();
            if (h == null) return "";
            return h.startsWith("www.") ? h.substring(4) : h;
        } catch (Exception e) {
            return "";
        }
    }

    static String prettyName(String title, String url) {
        if (title != null && !title.trim().isEmpty()) return title.trim();
        String h = host(url);
        return h.isEmpty() ? "New tab" : h;
    }

    static int blend(int a, int b, float t) {
        int r = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    static String ago(long t) {
        long d = System.currentTimeMillis() - t;
        if (d < 60000) return "now";
        if (d < 3600000) return (d / 60000) + "m";
        if (d < 86400000) return (d / 3600000) + "h";
        return (d / 86400000) + "d";
    }

    // ------------------------------------------------------------------ Liquid Glass

    /** Glass look, set in Appearance: 0 = clear, 1 = balanced, 2 = tinted (like iOS 27's slider). */
    static int glassLevel = 1;
    /** Corner style (like One UI 9's presets): 1 = rounded, 0.6 = squarer. Pills always stay pills. */
    static float cornerScale = 1f;

    static void loadLook(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("ui", 0);
        glassLevel = p.getInt("glass", 1);
        style = Math.max(0, Math.min(STYLES.length - 1, p.getInt("uiStyle", IOS)));
        motion = p.getInt("motion", 0);
        // the phone's own "Remove animations" setting means off here too
        try { if (android.provider.Settings.Global.getFloat(c.getContentResolver(), android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) motion = 2; } catch (Exception ignored) {}
        cornerScale = (p.getBoolean("squarer", false) ? 0.6f : 1f) * STYLE_CORNERS[style];
    }

    static float glassOpacity(float o) {
        if (glassLevel == 0) return Math.max(0.42f, o - 0.22f);
        if (glassLevel == 2) return Math.min(0.98f, o + 0.14f);
        return o;
    }

    /** A translucent glass surface: frosted fill, bright specular rim on top fading toward the bottom, soft shadow outline. */
    static final class Glass extends Drawable {
        private final float radius;
        private final float opacity;
        private final int tint;
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint rim = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint sheen = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();

        private final android.graphics.Paint edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint spec = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        Glass(float radiusDp, float opacity, int tint) {
            this.radius = dp(radiusDp);
            this.opacity = glassOpacity(opacity);
            edge.setStyle(android.graphics.Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1f, density * 1.4f));
            edge.setColor(0x14FFFFFF);
            edge.setStrokeWidth(Math.max(1f, density * 0.8f));
            this.tint = tint;
            rim.setStyle(android.graphics.Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1f, density * 1.1f));
            sheen.setStyle(android.graphics.Paint.Style.STROKE);
            sheen.setStrokeWidth(Math.max(1f, density * 0.8f));
        }

        @Override
        protected void onBoundsChange(android.graphics.Rect b) {
            // Solid surface (One UI / HyperOS / ColorOS / OriginOS): opaque, very lightly tinted, no gloss.
            int base = dark ? CARD2 : CARD;
            fill.setShader(null);
            fill.setColor(base);
        }

        private float rad(android.graphics.Rect b) {
            float pill = b.height() / 2f;
            return radius >= pill ? pill : Math.min(pill, radius * cornerScale);
        }

        @Override
        public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            float rad = rad(b);
            r.set(b.left, b.top, b.right, b.bottom);
            c.drawRoundRect(r, rad, rad, fill);
            if (!dark) return;
            // a hairline keeps dark surfaces distinct on true-black backgrounds
            r.set(b.left + 0.5f, b.top + 0.5f, b.right - 0.5f, b.bottom - 0.5f);
            c.drawRoundRect(r, rad, rad, edge);
        }

        @Override
        public void getOutline(android.graphics.Outline o) {
            android.graphics.Rect b = getBounds();
            o.setRoundRect(b, rad(b));
            o.setAlpha(dark ? 0.5f : 0.22f);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    static Drawable glass(float radiusDp) { return new Glass(radiusDp, dark ? 0.80f : 0.74f, 0); }

    static Drawable glass(float radiusDp, float opacity) { return new Glass(radiusDp, opacity, 0); }

    static Drawable glassTint(float radiusDp, float opacity, int tint) { return new Glass(radiusDp, opacity, tint); }

    /** Plain background (the coloured glow went with the glass look). */
    static Drawable aurora(int accent) {
        if (style == LIQUID) return new Aura(accent);
        return new android.graphics.drawable.ColorDrawable(BG);
    }

    // ------------------------------------------------------------------ Glass OS (fluid glass) building blocks

    /** The iridescent colours of the Glass OS orb and rims: pink, lavender, sky, mint, peach. */
    static final int[] IRIS = {0xFFFF9BD2, 0xFFB79CFF, 0xFF8EC5FF, 0xFF9FF0D9, 0xFFFFC38A, 0xFFFF9BD2};

    /**
     * Glass OS start page background: soft warm light pooling in the corners (peach and coral, a breath of your
     * accent, a little lavender), like the gradient cards in Samsung's Fluid AI concept.
     */
    static final class Aura extends Drawable {
        final int accent;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Aura(int accent) { this.accent = accent; }
        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect r = getBounds();
            c.drawColor(BG);
            float w = r.width(), h = r.height(), big = Math.max(w, h);
            blob(c, r.left + w * 0.95f, r.top + h * 0.05f, big * 0.62f, dark ? 0x66FF7A45 : 0x55FF8A55);
            blob(c, r.left + w * 0.05f, r.top + h * 0.55f, big * 0.55f, alpha(accent, dark ? 0.28f : 0.20f));
            blob(c, r.left + w * 0.75f, r.top + h * 0.95f, big * 0.55f, dark ? 0x44B79CFF : 0x40B79CFF);
        }
        private void blob(android.graphics.Canvas c, float x, float y, float rad, int col) {
            p.setShader(new android.graphics.RadialGradient(x, y, rad, new int[]{col, col & 0x00FFFFFF}, null, android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(x, y, rad, p);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }

    /**
     * A glass surface: lit from above, a fine rim (iridescent if asked), and optionally a round "bite" scooped
     * out of its top edge where a floating button nests, the negative space Fluid AI uses everywhere.
     */
    static final class GlassShape extends Drawable {
        final int fill;
        final float radius, bite;
        final boolean iris;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path path = new android.graphics.Path();
        GlassShape(int fill, float radiusPx, float bitePx, boolean iris) {
            this.fill = fill; this.radius = radiusPx; this.bite = bitePx; this.iris = iris;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1, dp(iris ? 1.6f : 0.9f)));
        }
        @Override protected void onBoundsChange(android.graphics.Rect r) {
            path.reset();
            android.graphics.RectF rf = new android.graphics.RectF(r);
            float rr = Math.min(radius, Math.min(rf.width(), rf.height()) / 2f);
            path.addRoundRect(rf, rr, rr, android.graphics.Path.Direction.CW);
            if (bite > 0 && android.os.Build.VERSION.SDK_INT >= 19) {
                android.graphics.Path hole = new android.graphics.Path();
                hole.addCircle(rf.centerX(), rf.top, bite, android.graphics.Path.Direction.CW);
                path.op(hole, android.graphics.Path.Op.DIFFERENCE);
            }
            int a = fill >>> 24;
            p.setShader(new android.graphics.LinearGradient(0, rf.top, 0, rf.bottom,
                    new int[]{blend(fill, (a << 24) | 0xFFFFFF, dark ? 0.08f : 0.3f), fill, fill}, new float[]{0f, 0.35f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            if (iris) rim.setShader(new android.graphics.SweepGradient(rf.centerX(), rf.centerY(), IRIS, null));
            else rim.setShader(new android.graphics.LinearGradient(0, rf.top, 0, rf.bottom, new int[]{dark ? 0x55FFFFFF : 0xCCFFFFFF, dark ? 0x14FFFFFF : 0x33FFFFFF}, null, android.graphics.Shader.TileMode.CLAMP));
        }
        @Override public void draw(android.graphics.Canvas c) { c.drawPath(path, p); c.drawPath(path, rim); }
        @Override public void getOutline(android.graphics.Outline o) {
            android.graphics.Rect r = getBounds();
            o.setRoundRect(r, Math.min(radius, Math.min(r.width(), r.height()) / 2f));
            o.setAlpha(0.99f);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /**
     * The Glass OS orb: a glowing iridescent ring that slowly turns and breathes. It shows that Tern is working
     * (loading a page) and sits in the scoop at the top of sheets.
     */
    static final class Orb extends View {
        final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        float turn;
        private android.animation.ValueAnimator spin;
        Orb(android.content.Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            glow.setStyle(Paint.Style.STROKE);
            setLayerType(LAYER_TYPE_HARDWARE, null);
        }
        /** Only turns while you can see it, so a hidden orb costs nothing. */
        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (visible) start(); else if (spin != null) { spin.cancel(); spin = null; }
        }
        private void start() {
            if (motion == 2 || spin != null || !isAttachedToWindow()) return;
            spin = android.animation.ValueAnimator.ofFloat(0f, 1f);
            spin.setDuration(3200);
            spin.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            spin.setInterpolator(new android.view.animation.LinearInterpolator());
            spin.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator a) { turn = (Float) a.getAnimatedValue(); invalidate(); }
            });
            spin.start();
        }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (isShown()) start(); }
        @Override protected void onDetachedFromWindow() { if (spin != null) { spin.cancel(); spin = null; } super.onDetachedFromWindow(); }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float breathe = 0.5f + 0.5f * (float) Math.sin(turn * Math.PI * 4);
            float r = Math.min(cx, cy) * 0.62f;
            android.graphics.SweepGradient sg = new android.graphics.SweepGradient(cx, cy, IRIS, null);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setRotate(turn * 360, cx, cy);
            sg.setLocalMatrix(m);
            glow.setShader(sg);
            glow.setStrokeWidth(r * 0.9f);
            glow.setAlpha((int) (60 + 50 * breathe));
            glow.setMaskFilter(new android.graphics.BlurMaskFilter(r * 0.5f, android.graphics.BlurMaskFilter.Blur.NORMAL));
            c.drawCircle(cx, cy, r, glow);
            ring.setShader(sg);
            ring.setStrokeWidth(r * 0.42f);
            c.drawCircle(cx, cy, r, ring);
            // a white core highlight, like the ring in the concept
            ring.setShader(null);
            ring.setColor(0xCCFFFFFF);
            ring.setStrokeWidth(r * 0.12f);
            c.drawArc(new android.graphics.RectF(cx - r, cy - r, cx + r, cy + r), 200 + turn * 360, 70, false, ring);
        }
    }

    /**
     * Glass OS type-in: the text appears letter by letter, each letter resolving out of transparency, with the
     * whole line sharpening from a blur (like "Hello" in the concept).
     */
    static void typeIn(final TextView t) {
        if (style != LIQUID || !rich()) return;
        final CharSequence full = t.getText();
        final int n = full.length();
        if (n == 0) return;
        final int col = t.getCurrentTextColor();
        android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(0f, n + 3f);
        va.setDuration(d(Math.min(900, 120 + n * 45L)));
        va.setInterpolator(new android.view.animation.DecelerateInterpolator());
        va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(android.animation.ValueAnimator a) {
                float k = (Float) a.getAnimatedValue();
                android.text.SpannableString sp = new android.text.SpannableString(full);
                for (int i = 0; i < n; i++) {
                    float v = Math.max(0f, Math.min(1f, (k - i) / 3f));
                    if (v < 1f) sp.setSpan(new android.text.style.ForegroundColorSpan(alpha(col, v)), i, i + 1, 0);
                }
                t.setText(sp);
            }
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            public void onAnimationEnd(android.animation.Animator a) { t.setText(full); }
        });
        va.start();
        materialize(t, 0);
    }

    /** Springy "liquid" squeeze when pressed. */
    /** iOS button feel: a quick, slight shrink and dim on touch, then a soft spring back. */
    static android.animation.StateListAnimator press() {
        android.animation.StateListAnimator s = new android.animation.StateListAnimator();
        if (style == LIQUID) {
            android.animation.ObjectAnimator down = android.animation.ObjectAnimator.ofPropertyValuesHolder((Object) null,
                    android.animation.PropertyValuesHolder.ofFloat("scaleX", 1.07f), android.animation.PropertyValuesHolder.ofFloat("scaleY", 1.07f),
                    android.animation.PropertyValuesHolder.ofFloat("translationZ", dp(6)));
            down.setDuration(d(180));
            down.setInterpolator(new Spring(0.6f, 13f));
            android.animation.ObjectAnimator up = android.animation.ObjectAnimator.ofPropertyValuesHolder((Object) null,
                    android.animation.PropertyValuesHolder.ofFloat("scaleX", 1f), android.animation.PropertyValuesHolder.ofFloat("scaleY", 1f),
                    android.animation.PropertyValuesHolder.ofFloat("translationZ", 0f));
            up.setDuration(d(560));
            up.setInterpolator(new Spring(0.5f, 11f));   // a little wobble as it settles, like a droplet
            s.addState(new int[]{android.R.attr.state_pressed}, down);
            s.addState(new int[0], up);
            return s;
        }
        // each company's press: Safari shrinks and dims; Samsung barely moves; Chrome squeezes (with a ripple);
        // Xiaomi squishes and bounces back; Edge just dims, quickly; Nothing blinks
        float sc, al;
        long dn, upMs;
        android.animation.TimeInterpolator back;
        switch (style) {
            case ONEUI: sc = 0.97f; al = 0.82f; dn = 150; upMs = 320; back = iosEase(); break;
            case MATERIAL: sc = 0.96f; al = 1f; dn = 120; upMs = 380; back = spring(); break;
            case HYPER: sc = 0.92f; al = 0.85f; dn = 120; upMs = 560; back = new Spring(0.5f, 12f); break;
            case FLUENT: sc = 1f; al = 0.7f; dn = 80; upMs = 160; back = iosEase(); break;
            case NOTHING: sc = 1f; al = 0.4f; dn = 0; upMs = 120; back = new android.view.animation.LinearInterpolator(); break;
            default: sc = 0.96f; al = 0.72f; dn = 110; upMs = 420; back = spring();
        }
        android.animation.ObjectAnimator down = android.animation.ObjectAnimator.ofPropertyValuesHolder((Object) null,
                android.animation.PropertyValuesHolder.ofFloat("scaleX", sc), android.animation.PropertyValuesHolder.ofFloat("scaleY", sc),
                android.animation.PropertyValuesHolder.ofFloat("alpha", al));
        down.setDuration(d(dn));
        down.setInterpolator(iosEase());
        android.animation.ObjectAnimator up = android.animation.ObjectAnimator.ofPropertyValuesHolder((Object) null,
                android.animation.PropertyValuesHolder.ofFloat("scaleX", 1f), android.animation.PropertyValuesHolder.ofFloat("scaleY", 1f),
                android.animation.PropertyValuesHolder.ofFloat("alpha", 1f));
        up.setDuration(d(upMs));
        up.setInterpolator(back);
        s.addState(new int[]{android.R.attr.state_pressed}, down);
        s.addState(new int[0], up);
        return s;
    }

    /**
     * A real damped spring, like SwiftUI's default (.smooth / .snappy): fast start, a barely-there overshoot
     * (under 1%), then it settles. Used for things that open, move or resize.
     */
    static android.animation.TimeInterpolator spring() {
        switch (style) {
            case MATERIAL: return new Spring(0.78f, 12f);    // Material 3 Expressive: a little more life
            case ONEUI: return new Spring(0.9f, 12f);
            case HYPER: return new Spring(0.76f, 12f);       // HyperOS is known for its bounce
            case FLUENT: return new Spring(0.97f, 14f);      // Windows: settles without overshoot
            case NOTHING: return new Spring(0.9f, 13f);
            case LIQUID: return new Spring(0.7f, 11f);         // fluid, with a visible overshoot
            default: return new Spring(0.86f, 11f);
        }
    }

    /** A slightly livelier spring for small things (chips, the island, toggles). */
    static android.animation.TimeInterpolator bouncy() { return style == FLUENT ? new Spring(0.9f, 13f) : style == LIQUID ? new Spring(0.55f, 11f) : new Spring(0.72f, 11f); }

    /**
     * Liquid Glass "materialise": instead of a plain fade, the view comes in from a soft blur and settles sharp
     * (Android 12+). Labels and new panels use it.
     */
    static void materialize(final View v, long delay) {
        if (style != LIQUID || !rich() || android.os.Build.VERSION.SDK_INT < 31) return;
        final android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(1f, 0f);
        va.setStartDelay(delay);
        va.setDuration(d(420));
        va.setInterpolator(iosEase());
        va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(android.animation.ValueAnimator a) {
                float f = (Float) a.getAnimatedValue();
                if (f <= 0.01f) { v.setRenderEffect(null); return; }
                float r = dp(14) * f;
                v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.DECAL));
            }
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            public void onAnimationEnd(android.animation.Animator a) { v.setRenderEffect(null); }
            public void onAnimationCancel(android.animation.Animator a) { v.setRenderEffect(null); }
        });
        va.start();
    }

    /**
     * Liquid Glass "pull": while you hold a button and drag, it follows your finger a little way and stretches
     * along the pull, then springs back when you let go. It never steals the tap.
     */
    static void pullable(final View v) {
        if (style != LIQUID || !rich()) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            float x0, y0;
            public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: x0 = e.getRawX(); y0 = e.getRawY(); break;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                        float max = dp(10);
                        // rubber-band: the further you pull, the less it follows
                        float fx = (float) (max * Math.tanh(dx / (max * 2.5))), fy = (float) (max * Math.tanh(dy / (max * 2.5)));
                        view.setTranslationX(fx);
                        view.setTranslationY(fy);
                        float stretch = Math.min(0.12f, (Math.abs(fx) + Math.abs(fy)) / max * 0.06f);
                        boolean horiz = Math.abs(fx) >= Math.abs(fy);
                        view.setScaleX(1.07f + (horiz ? stretch : -stretch / 2));
                        view.setScaleY(1.07f + (horiz ? -stretch / 2 : stretch));
                        break;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        view.animate().translationX(0).translationY(0).scaleX(1f).scaleY(1f).setDuration(d(620)).setInterpolator(new Spring(0.45f, 11f)).start();
                        break;
                }
                return false;
            }
        });
    }

    /** Changes a label the Liquid Glass way: the new text resolves out of a blur. Elsewhere it just changes. */
    static void swapText(TextView t, CharSequence s) {
        if (s == null || s.toString().contentEquals(t.getText())) return;
        t.setText(s);
        materialize(t, 0);
    }

    // ------------------------------------------------------------------ motion settings

    /** Settings › Appearance › Motion: 0 = full, 1 = reduced (shorter, no zooms or parallax), 2 = off. */
    static int motion = 0;

    /** A duration adjusted for the motion setting. */
    static long d(long ms) { return motion == 2 ? 0 : motion == 1 ? Math.round(ms * 0.6) : ms; }

    /** True when the bigger flourishes (zooms, staggered lists, the sheet card stack) should play. */
    static boolean rich() { return motion == 0; }

    /** Children of a list slide up and fade in one after another (only the first few, so long lists stay quick). */
    static void stagger(android.view.ViewGroup g, int max, long step, long startDelay) {
        if (!rich() || g == null) return;
        int n = Math.min(max, g.getChildCount());
        for (int i = 0; i < n; i++) {
            final View v = g.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            // each style's own list entrance
            float ty, s0;
            long ms, st = step;
            android.animation.TimeInterpolator in;
            switch (style) {
                case LIQUID: ty = 22; s0 = 0.92f; ms = 620; in = bouncy(); break;
                case ONEUI: ty = 0; s0 = 0.97f; ms = 360; in = iosEase(); break;
                case MATERIAL: ty = 28; s0 = 1f; ms = 500; in = iosEase(); break;
                case HYPER: ty = 30; s0 = 0.94f; ms = 640; in = bouncy(); break;
                case FLUENT: ty = 10; s0 = 1f; ms = 240; in = iosEase(); st = step / 2; break;
                case NOTHING: ty = 0; s0 = 1f; ms = 0; in = iosEase(); st = step + 10; break;   // rows switch on one by one
                default: ty = 14; s0 = 1f; ms = 420; in = iosEase();
            }
            v.setAlpha(0f);
            v.setTranslationY(dp(ty));
            v.setScaleX(s0);
            v.setScaleY(s0);
            v.animate().alpha(1f).translationY(0).scaleX(1f).scaleY(1f).setStartDelay(startDelay + i * st).setDuration(d(ms)).setInterpolator(in)
                    .withEndAction(new Runnable() { public void run() { v.animate().setStartDelay(0); } }).start();
        }
    }

    static final class Spring implements android.animation.TimeInterpolator {
        private final float z, w, wd, end;
        Spring(float damping, float omega) {
            z = damping; w = omega; wd = (float) (omega * Math.sqrt(1 - damping * damping));
            end = raw(1f);
        }
        private float raw(float t) {
            double e = Math.exp(-z * w * t);
            return (float) (1 - e * (Math.cos(wd * t) + (z * w / wd) * Math.sin(wd * t)));
        }
        public float getInterpolation(float t) { return t >= 1f ? 1f : raw(t) / end; }
    }

    /** iOS's navigation / sheet curve: quick out of the gate, long gentle landing, no overshoot. */
    static android.animation.TimeInterpolator iosEase() {
        switch (style) {
            case MATERIAL: return new android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f);   // emphasized decelerate
            case ONEUI: return new android.view.animation.PathInterpolator(0.22f, 0.25f, 0f, 1f);
            case HYPER: return new android.view.animation.PathInterpolator(0.2f, 0.9f, 0.1f, 1f);
            case FLUENT: return new android.view.animation.PathInterpolator(0.1f, 0.9f, 0.2f, 1f);      // Windows "fast out"
            case NOTHING: return new android.view.animation.PathInterpolator(0.3f, 0f, 0f, 1f);
            default: return new android.view.animation.PathInterpolator(0.32f, 0.72f, 0f, 1f);
        }
    }

    /** Used for the bar's morph and the sidebar: the same calm iOS curve. */
    static android.animation.TimeInterpolator liquidEase() { return iosEase(); }

    /** For things leaving the screen: picks up speed as it goes, like a dismissed sheet. */
    static android.animation.TimeInterpolator iosOut() {
        if (style == MATERIAL) return new android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f);   // emphasized accelerate
        return new android.view.animation.PathInterpolator(0.4f, 0f, 0.9f, 0.6f);
    }

}
