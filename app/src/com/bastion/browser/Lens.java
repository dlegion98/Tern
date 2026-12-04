package com.bastion.browser;

import android.net.Uri;

import java.util.regex.Pattern;

/** Ideas from the Lens browser: clean links, smart buttons, custom pin icons. */
final class Lens {
    private Lens() {}

    /** Tracking tags that sites add to links (utm_…, fbclid, gclid…). They do nothing for you. */
    static final Pattern TRACKERS = Pattern.compile(
            "^(utm_[a-z_]+|fbclid|gclid|gclsrc|dclid|gbraid|wbraid|msclkid|mc_eid|mc_cid|igshid|igsh|yclid|_hsenc|_hsmi|__hssc|__hstc|__hsfp|hsctatracking"
                    + "|mkt_tok|vero_id|vero_conv|oly_anon_id|oly_enc_id|rb_clickid|s_cid|twclid|ttclid|li_fat_id|wickedid|epik|_openstat|ncid|sr_share"
                    + "|ref_src|ref_url|spm|scm|cmpid|si|trk|trkCampaign|_ga|_gl|irclickid|srsltid)$", Pattern.CASE_INSENSITIVE);

    static boolean enabled(MainActivity a) { return a.getSharedPreferences("ui", 0).getBoolean("cleanLinks", true); }

    /** The same link without tracking tags (returns the original if there's nothing to remove). */
    static String clean(String url) {
        if (url == null || !url.startsWith("http")) return url;
        int q = url.indexOf('?');
        if (q < 0) return url;
        int h = url.indexOf('#', q);
        String base = url.substring(0, q), query = h < 0 ? url.substring(q + 1) : url.substring(q + 1, h), frag = h < 0 ? "" : url.substring(h);
        String host = Uri.parse(url).getHost();
        // YouTube uses "si" for share tracking; other sites may use it for real things
        boolean yt = host != null && (host.endsWith("youtube.com") || host.equals("youtu.be"));
        StringBuilder kept = new StringBuilder();
        boolean removed = false;
        for (String part : query.split("&")) {
            if (part.isEmpty()) continue;
            String name = Uri.decode(part.split("=", 2)[0]);
            if (TRACKERS.matcher(name).matches() && (!name.equalsIgnoreCase("si") || yt)) { removed = true; continue; }
            if (kept.length() > 0) kept.append('&');
            kept.append(part);
        }
        if (!removed) return url;
        return base + (kept.length() > 0 ? "?" + kept : "") + frag;
    }

    /** Symbols you can give a pinned site (Lens has "custom pin icons"). */
    static final String[] PIN_ICONS = {
            "⭐", "❤️", "🏠", "💼", "📧", "📅", "📰", "📚", "🎓", "🛒", "💳", "🏦", "📈", "💰", "🧾", "✈️",
            "🗺️", "🍔", "☕", "🍿", "🎬", "🎵", "🎮", "⚽", "🏋️", "🧘", "🩺", "💊", "🐶", "🌱", "🌍", "☀️",
            "🌙", "⚡", "🔧", "💡", "🧪", "💻", "📱", "📷", "🎨", "✏️", "📝", "📌", "🔒", "🔔", "💬", "🚀",
            "🎧", "📺", "🎙️", "📻", "🛍️", "🏷️", "🎁", "🧳", "🚗", "🚆", "🚲", "⛽", "🏨", "🍕", "🍣", "🥗",
            "🍷", "🍺", "🏥", "🏫", "🏛️", "⚖️", "🧠", "🩹", "🌸", "🌊", "🔥", "❄️", "🌈", "👶", "🧑‍💻", "🤖"};
}
