package com.bastion.browser;

import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Bastion's own autofill: saves and fills passwords, suggests strong passwords on sign-up forms, and fills
 * addresses and payment cards. Everything is kept in a vault encrypted with a key held in the Android Keystore.
 */
final class Autofill {
    static final String ALIAS = "bastion_vault";
    final MainActivity a;
    private final SharedPreferences p;
    private JSONObject vault;
    private long unlockedUntil;
    private Runnable pendingAuth;
    private View bar;
    private String js;

    Autofill(MainActivity a) {
        this.a = a;
        p = a.getSharedPreferences("autofill", 0);
    }

    boolean offerSave() { return p.getBoolean("offer", true); }
    boolean fillAddresses() { return p.getBoolean("addresses", true); }
    boolean fillCards() { return p.getBoolean("cards", true); }
    boolean lockFill() { return p.getBoolean("lockFill", false); }

    String script() {
        if (js == null) {
            try { js = new String(Ext.readAll(a.getAssets().open("autofill.js")), "UTF-8"); } catch (Exception e) { js = ""; }
        }
        return js;
    }

    // ================================================================== encrypted vault

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
            kg.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    JSONObject vault() {
        if (vault != null) return vault;
        vault = new JSONObject();
        String raw = p.getString("vault", null);
        if (raw != null) {
            try {
                String[] parts = raw.split(":");
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
                vault = new JSONObject(new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), "UTF-8"));
            } catch (Exception e) {
                vault = new JSONObject(); // key lost (e.g. restored from a backup): start fresh
            }
        }
        for (String k : new String[]{"logins", "profiles", "cards", "never"}) if (vault.optJSONArray(k) == null) try { vault.put(k, new JSONArray()); } catch (Exception ignored) {}
        return vault;
    }

    void save() {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] ct = c.doFinal(vault().toString().getBytes("UTF-8"));
            p.edit().putString("vault", Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)).apply();
        } catch (Exception e) {
            a.toast("Couldn't save to the password vault");
        }
    }

    JSONArray logins() { return vault().optJSONArray("logins"); }
    JSONArray profiles() { return vault().optJSONArray("profiles"); }
    JSONArray cards() { return vault().optJSONArray("cards"); }

    List<JSONObject> loginsFor(String host) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray l = logins();
        for (int i = 0; i < l.length(); i++) {
            JSONObject o = l.optJSONObject(i);
            if (o == null) continue;
            String h = o.optString("host");
            if (h.equals(host) || Shield.sameSite(h, host)) out.add(o);
        }
        java.util.Collections.sort(out, new java.util.Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) { return Long.compare(y.optLong("used"), x.optLong("used")); }
        });
        return out;
    }

    boolean never(String host) {
        JSONArray n = vault().optJSONArray("never");
        for (int i = 0; i < n.length(); i++) if (n.optString(i).equals(host)) return true;
        return false;
    }

    static String generate() {
        String up = "ABCDEFGHJKLMNPQRSTUVWXYZ", lo = "abcdefghijkmnopqrstuvwxyz", dg = "23456789", sy = "-_.!@#$%";
        String all = up + lo + dg + sy;
        SecureRandom r = new SecureRandom();
        char[] c = new char[16];
        c[0] = up.charAt(r.nextInt(up.length()));
        c[1] = lo.charAt(r.nextInt(lo.length()));
        c[2] = dg.charAt(r.nextInt(dg.length()));
        c[3] = sy.charAt(r.nextInt(sy.length()));
        for (int i = 4; i < c.length; i++) c[i] = all.charAt(r.nextInt(all.length()));
        for (int i = c.length - 1; i > 0; i--) { int j = r.nextInt(i + 1); char t = c[i]; c[i] = c[j]; c[j] = t; }
        return new String(c);
    }

    // ================================================================== unlock (screen lock / fingerprint)

    void requireUnlock(String why, Runnable r) {
        if (System.currentTimeMillis() < unlockedUntil) { r.run(); return; }
        KeyguardManager km = (KeyguardManager) a.getSystemService(android.content.Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) { r.run(); return; }
        Intent i = km.createConfirmDeviceCredentialIntent("Tern", why);
        if (i == null) { r.run(); return; }
        pendingAuth = r;
        a.suppressLock = true;
        a.startActivityForResult(i, MainActivity.REQ_VAULT);
    }

    void onUnlockResult(boolean ok) {
        Runnable r = pendingAuth;
        pendingAuth = null;
        if (!ok || r == null) return;
        unlockedUntil = System.currentTimeMillis() + 5 * 60000;
        a.ui.post(r);
    }

    // ================================================================== the page bridge

    final class Bridge {
        final String tabId;
        Bridge(String id) { tabId = id; }

        /** Only the tab's own site is ever offered its data. */
        private String hostIfCurrent(String url) {
            Store.Tab t = a.store.findTab(tabId);
            if (t == null || url == null) return null;
            String th = Ui.host(t.url), uh = Ui.host(url);
            return th.isEmpty() || !th.equals(uh) ? null : th;
        }

        @JavascriptInterface
        public void focus(final String kind, final String url) {
            a.ui.post(new Runnable() {
                public void run() {
                    String host = hostIfCurrent(url);
                    Store.Tab cur = a.currentTab();
                    if (host == null || cur == null || !cur.id.equals(tabId) || kind == null || kind.isEmpty()) { hideBar(); return; }
                    showBar(host, kind);
                }
            });
        }

        /** The page has typed text that hasn't been sent yet ("Forms stay safe"). */
        @JavascriptInterface
        public void typing(final boolean on) {
            a.ui.post(new Runnable() { public void run() { if (on) a.dirtyTabs.add(tabId); else a.dirtyTabs.remove(tabId); } });
        }

        @JavascriptInterface
        public void submitted(final String user, final String pass, final String url, final boolean isNew) {
            a.ui.post(new Runnable() {
                public void run() {
                    String host = hostIfCurrent(url);
                    Store.Space sp = a.store.spaceOf(a.store.findTab(tabId) == null ? null : a.store.findTab(tabId));
                    if (host == null || pass == null || pass.isEmpty() || !offerSave() || never(host)) return;
                    if (sp != null && sp.isPrivate) return;
                    hideBar();
                    offerToSave(host, user == null ? "" : user.trim(), pass);
                }
            });
        }
    }

    // ================================================================== suggestion bar above the keyboard

    void hideBar() {
        if (bar != null) { MainActivity.detach(bar); bar = null; }
    }

    private TextView chip(String text, int icon, final Runnable r) {
        TextView t = Ui.text(a, text, 14, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(Ui.dp(14), 0, Ui.dp(16), 0);
        t.setSingleLine(true);
        t.setMaxWidth(Ui.dp(260));
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setBackground(Ui.round(Ui.alpha(Ui.FG, Ui.dark ? 0.10f : 0.06f), 18));
        if (icon != 0) {
            android.graphics.drawable.Drawable d = a.getDrawable(icon).mutate();
            d.setTint(a.accent());
            d.setBounds(0, 0, Ui.dp(16), Ui.dp(16));
            t.setCompoundDrawables(d, null, null, null);
            t.setCompoundDrawablePadding(Ui.dp(8));
        }
        Panels.click(t, r);
        t.setLayoutParams(Ui.margins(Ui.lp(-2, Ui.dp(36)), 0, 0, 8, 0));
        return t;
    }

    void showBar(final String host, String kind) {
        hideBar();
        final WebView w = a.currentWebView();
        if (w == null) return;
        LinearLayout row = Ui.row(a);
        row.setPadding(Ui.dp(8), 0, Ui.dp(4), 0);
        boolean any = false;
        if (kind.equals("pw") || kind.equals("user")) {
            for (final JSONObject lg : loginsFor(host)) {
                any = true;
                String user = lg.optString("user");
                row.addView(chip(user.isEmpty() ? "Password for " + host : user, R.drawable.ic_lock, new Runnable() {
                    public void run() {
                        Runnable fill = new Runnable() {
                            public void run() {
                                w.evaluateJavascript("window.__bastionFillLogin&&__bastionFillLogin(" + JSONObject.quote(lg.optString("user")) + "," + JSONObject.quote(lg.optString("pass")) + ")", null);
                                try { lg.put("used", System.currentTimeMillis()); } catch (Exception ignored) {}
                                save();
                                hideBar();
                            }
                        };
                        if (lockFill()) requireUnlock("Fill your password for " + host, fill); else fill.run();
                    }
                }));
            }
        } else if (kind.equals("newpw")) {
            final String gen = generate();
            any = true;
            row.addView(chip("Use strong password  " + gen.substring(0, 4) + "••••", R.drawable.ic_sparkle, new Runnable() {
                public void run() {
                    w.evaluateJavascript("window.__bastionFillNewPw&&__bastionFillNewPw(" + JSONObject.quote(gen) + ")", null);
                    a.copy(gen);
                    a.toast("Strong password filled — Tern will offer to save it");
                    hideBar();
                }
            }));
        } else if (kind.equals("address") && fillAddresses()) {
            JSONArray pr = profiles();
            for (int i = 0; i < pr.length(); i++) {
                final JSONObject prof = pr.optJSONObject(i);
                if (prof == null) continue;
                any = true;
                row.addView(chip(profileLabel(prof), R.drawable.ic_home, new Runnable() {
                    public void run() {
                        w.evaluateJavascript("window.__bastionFillProfile&&__bastionFillProfile(" + prof.toString() + ")", null);
                        hideBar();
                    }
                }));
            }
        } else if (kind.equals("card") && fillCards()) {
            JSONArray cs = cards();
            for (int i = 0; i < cs.length(); i++) {
                final JSONObject card = cs.optJSONObject(i);
                if (card == null) continue;
                any = true;
                row.addView(chip(cardLabel(card), R.drawable.ic_lock, new Runnable() {
                    public void run() {
                        requireUnlock("Fill your card on " + host, new Runnable() {
                            public void run() {
                                w.evaluateJavascript("window.__bastionFillProfile&&__bastionFillProfile(" + card.toString() + ")", null);
                                hideBar();
                            }
                        });
                    }
                }));
            }
        }
        if (!any) return;
        final String fkind = kind;
        row.addView(chip("Manage", 0, new Runnable() {
            public void run() {
                hideBar();
                if (fkind.equals("address")) addressesPage(); else if (fkind.equals("card")) cardsPage(); else passwordsPage();
            }
        }));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        LinearLayout box = Ui.row(a);
        box.setBackground(Ui.glass(26, 0.94f));
        box.setElevation(Ui.dp(12));
        box.addView(hs, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton x = Ui.iconButton(a, R.drawable.ic_close, Ui.MUTED, 0, 40, "Hide suggestions");
        Panels.click(x, new Runnable() { public void run() { hideBar(); } });
        box.addView(x);
        FrameLayout.LayoutParams lp = Ui.flp(-1, Ui.dp(52), Gravity.BOTTOM);
        lp.setMargins(Ui.dp(10), 0, Ui.dp(10), a.barInset());
        a.chipLayer.addView(box, lp);
        bar = box;
        box.setAlpha(0f);
        box.setTranslationY(Ui.dp(16));
        box.animate().alpha(1f).translationY(0).setDuration(Ui.d(220)).setInterpolator(Ui.liquidEase()).start();
    }

    static String profileLabel(JSONObject p) {
        String n = p.optString("label");
        if (n.isEmpty()) n = p.optString("name").isEmpty() ? (p.optString("given") + " " + p.optString("family")).trim() : p.optString("name");
        String line = p.optString("line1");
        return (n.isEmpty() ? "Address" : n) + (line.isEmpty() ? "" : " · " + line);
    }

    static String cardLabel(JSONObject c) {
        String num = c.optString("ccNumber").replaceAll("\\s", "");
        String last = num.length() >= 4 ? num.substring(num.length() - 4) : num;
        String brand = num.startsWith("4") ? "Visa" : num.matches("^5[1-5].*|^2[2-7].*") ? "Mastercard" : num.matches("^3[47].*") ? "Amex" : "Card";
        return (c.optString("label").isEmpty() ? brand : c.optString("label")) + " •••• " + last;
    }

    // ================================================================== saving

    void offerToSave(final String host, final String user, final String pass) {
        JSONObject existing = null;
        for (JSONObject o : loginsFor(host)) if (o.optString("user").equals(user)) existing = o;
        if (existing != null && existing.optString("pass").equals(pass)) {
            try { existing.put("used", System.currentTimeMillis()); } catch (Exception ignored) {}
            save();
            return;
        }
        final JSONObject ex = existing;
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        LinearLayout head = Ui.row(a);
        FrameLayout ic = new FrameLayout(a);
        ic.setBackground(Ui.round(Ui.alpha(a.accent(), 0.18f), 22));
        ic.addView(Ui.icon(a, R.drawable.ic_lock, a.accent(), 20), Ui.flp(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
        head.addView(ic, Ui.lp(Ui.dp(44), Ui.dp(44)));
        TextView t = Ui.text(a, (ex != null ? "Update password for " : "Save password for ") + host + "?", 17, Ui.TEXT, true);
        t.setPadding(Ui.dp(12), 0, 0, 0);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(head);
        final EditText u = field(c, "Username", user, false);
        final EditText pw = field(c, "Password", pass, true);
        TextView note = Ui.text(a, "Saved encrypted on this phone. Tern fills it next time you sign in.", 12.5f, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(10), 0, 0);
        c.addView(note);
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(16), 0, 0);
        TextView nev = Ui.pillButton(a, ex != null ? "Not now" : "Never for this site", Ui.BG, Ui.TEXT);
        Panels.click(nev, new Runnable() {
            public void run() {
                if (ex == null) { vault().optJSONArray("never").put(host); save(); }
                a.removeOverlay(holder[0]);
            }
        });
        TextView ok = Ui.pillButton(a, ex != null ? "Update" : "Save", a.accent(), Ui.ON_ACCENT);
        Panels.click(ok, new Runnable() {
            public void run() {
                try {
                    JSONObject o = ex != null ? ex : new JSONObject().put("host", host).put("created", System.currentTimeMillis());
                    o.put("user", u.getText().toString().trim()).put("pass", pw.getText().toString()).put("used", System.currentTimeMillis());
                    if (ex == null) logins().put(o);
                    save();
                    a.toast("Password saved");
                } catch (Exception ignored) {}
                a.removeOverlay(holder[0]);
            }
        });
        btns.addView(nev, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 0, 0, 6, 0));
        btns.addView(ok, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 6, 0, 0, 0));
        c.addView(btns);
        holder[0] = a.panels.sheet(c);
    }

    private EditText field(LinearLayout c, String label, String value, boolean secret) {
        TextView l = Ui.text(a, label, 12, Ui.MUTED, false);
        l.setPadding(Ui.dp(4), Ui.dp(12), 0, Ui.dp(4));
        c.addView(l);
        EditText e = new EditText(a);
        e.setText(value);
        e.setSingleLine(true);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        e.setTextSize(15);
        e.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        e.setBackground(Ui.round(Ui.BG, 12));
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        c.addView(e, Ui.lp(-1, Ui.dp(46)));
        return e;
    }

    // ================================================================== management pages

    void passwordsPage() {
        final LinearLayout c = Ui.col(a);
        fillPasswords(c);
        ImageButton imp = Ui.iconButton(a, R.drawable.ic_download, Ui.TEXT2, 0, 48, "Import passwords from Chrome");
        Panels.click(imp, new Runnable() { public void run() { pickCsv(); } });
        a.panels.page("Passwords", c, imp);
    }

    private void fillPasswords(final LinearLayout c) {
        c.removeAllViews();
        c.addView(switchRow("Offer to save passwords", null, offerSave(), "offer"));
        c.addView(switchRow("Ask for screen lock before filling", "Fingerprint or PIN each time a password is filled", lockFill(), "lockFill"));
        TextView how = Ui.text(a, "Tern's passwords are encrypted with a key that never leaves this phone. Android autofill (for example Google Password Manager) keeps working too. To bring passwords from Chrome: on a computer go to passwords.google.com → Settings → Export, then tap the import button above.", 12.5f, Ui.MUTED, false);
        how.setLineSpacing(0, 1.3f);
        how.setPadding(0, Ui.dp(6), 0, Ui.dp(4));
        c.addView(how);
        final JSONArray l = logins();
        TextView h = Ui.label(a, l.length() + (l.length() == 1 ? " saved password" : " saved passwords"));
        h.setPadding(0, Ui.dp(20), 0, Ui.dp(6));
        c.addView(h);
        List<JSONObject> sorted = new ArrayList<>();
        for (int i = 0; i < l.length(); i++) if (l.optJSONObject(i) != null) sorted.add(l.optJSONObject(i));
        java.util.Collections.sort(sorted, new java.util.Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) { return x.optString("host").compareTo(y.optString("host")); }
        });
        for (final JSONObject o : sorted) {
            LinearLayout r = Ui.row(a);
            r.setMinimumHeight(Ui.dp(58));
            r.setPadding(Ui.dp(4), 0, Ui.dp(4), 0);
            r.setBackground(Ui.ripple(Ui.round(0x00000000, 12)));
            r.addView(Ui.letterTile(a, o.optString("host"), 32, 10));
            LinearLayout tx = Ui.col(a);
            tx.setPadding(Ui.dp(14), 0, 0, 0);
            tx.addView(Ui.single(Ui.text(a, o.optString("host"), 15, Ui.TEXT, false)));
            TextView us = Ui.single(Ui.text(a, o.optString("user").isEmpty() ? "No username" : o.optString("user"), 12.5f, Ui.MUTED, false));
            us.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(us);
            r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
            Panels.click(r, new Runnable() {
                public void run() { requireUnlock("View your password for " + o.optString("host"), new Runnable() { public void run() { loginDetail(o, c); } }); }
            });
            c.addView(r);
        }
        JSONArray nev = vault().optJSONArray("never");
        if (nev.length() > 0) {
            TextView nh = Ui.label(a, "Never saved for");
            nh.setPadding(0, Ui.dp(20), 0, Ui.dp(6));
            c.addView(nh);
            for (int i = 0; i < nev.length(); i++) {
                final int idx = i;
                TextView t = Ui.text(a, nev.optString(i) + "   ✕", 14, Ui.TEXT2, false);
                t.setPadding(Ui.dp(4), Ui.dp(10), 0, Ui.dp(10));
                Panels.click(t, new Runnable() { public void run() { vault().optJSONArray("never").remove(idx); save(); fillPasswords(c); } });
                c.addView(t);
            }
        }
    }

    private void loginDetail(final JSONObject o, final LinearLayout list) {
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        c.addView(Ui.text(a, o.optString("host"), 19, Ui.TEXT, true));
        final EditText u = field(c, "Username", o.optString("user"), false);
        final EditText pw = field(c, "Password", o.optString("pass"), true);
        LinearLayout copies = Ui.row(a);
        copies.setPadding(0, Ui.dp(12), 0, 0);
        TextView cu = Ui.pillButton(a, "Copy username", Ui.BG, Ui.TEXT);
        Panels.click(cu, new Runnable() { public void run() { a.copy(u.getText().toString()); a.toast("Username copied"); } });
        TextView cp = Ui.pillButton(a, "Copy password", Ui.BG, Ui.TEXT);
        Panels.click(cp, new Runnable() { public void run() { a.copy(pw.getText().toString()); a.toast("Password copied"); } });
        copies.addView(cu, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(42), 1f), 0, 0, 6, 0));
        copies.addView(cp, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(42), 1f), 6, 0, 0, 0));
        c.addView(copies);
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(14), 0, 0);
        TextView del = Ui.pillButton(a, "Delete", Ui.BG, Ui.WARN);
        Panels.click(del, new Runnable() {
            public void run() {
                JSONArray l = logins(), keep = new JSONArray();
                for (int i = 0; i < l.length(); i++) if (l.optJSONObject(i) != o) keep.put(l.opt(i));
                try { vault().put("logins", keep); } catch (Exception ignored) {}
                save();
                a.removeOverlay(holder[0]);
                fillPasswords(list);
            }
        });
        TextView sv = Ui.pillButton(a, "Save changes", a.accent(), Ui.ON_ACCENT);
        Panels.click(sv, new Runnable() {
            public void run() {
                try { o.put("user", u.getText().toString().trim()).put("pass", pw.getText().toString()); } catch (Exception ignored) {}
                save();
                a.removeOverlay(holder[0]);
                fillPasswords(list);
            }
        });
        btns.addView(del, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 0, 0, 6, 0));
        btns.addView(sv, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 6, 0, 0, 0));
        c.addView(btns);
        holder[0] = a.panels.sheet(c);
    }

    private View switchRow(String title, String sub, boolean on, final String key) {
        LinearLayout r = Ui.row(a);
        r.setMinimumHeight(Ui.dp(56));
        LinearLayout tx = Ui.col(a);
        tx.addView(Ui.text(a, title, 15, Ui.TEXT, false));
        if (sub != null) {
            TextView s = Ui.text(a, sub, 12.5f, Ui.MUTED, false);
            s.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(s);
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        final Toggle sw = new Toggle(a, a.accent());
        sw.setChecked(on);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean c) { p.edit().putBoolean(key, c).apply(); }
        });
        r.addView(sw);
        return r;
    }

    void addressesPage() {
        final LinearLayout c = Ui.col(a);
        fillAddressList(c);
        a.panels.page("Addresses", c, null);
    }

    private void fillAddressList(final LinearLayout c) {
        c.removeAllViews();
        c.addView(switchRow("Fill addresses", "Name, email, phone and address on forms", fillAddresses(), "addresses"));
        JSONArray pr = profiles();
        for (int i = 0; i < pr.length(); i++) {
            final JSONObject o = pr.optJSONObject(i);
            if (o == null) continue;
            c.addView(listRow(R.drawable.ic_home, profileLabel(o), (o.optString("email") + "  " + o.optString("tel")).trim(), new Runnable() {
                public void run() { editRecord(o, false, c); }
            }));
        }
        TextView add = Ui.pillButton(a, "Add address", a.accent(), Ui.ON_ACCENT);
        Panels.click(add, new Runnable() { public void run() { editRecord(null, false, c); } });
        c.addView(add, Ui.margins(Ui.lp(-1, Ui.dp(46)), 0, 18, 0, 0));
    }

    void cardsPage() {
        requireUnlock("Manage your payment cards", new Runnable() {
            public void run() {
                final LinearLayout c = Ui.col(a);
                fillCardList(c);
                a.panels.page("Payment cards", c, null);
            }
        });
    }

    private void fillCardList(final LinearLayout c) {
        c.removeAllViews();
        c.addView(switchRow("Fill payment cards", "Asks for your screen lock before filling", fillCards(), "cards"));
        TextView note = Ui.text(a, "Security codes (CVC) are never saved.", 12.5f, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(4), 0, Ui.dp(8));
        c.addView(note);
        JSONArray cs = cards();
        for (int i = 0; i < cs.length(); i++) {
            final JSONObject o = cs.optJSONObject(i);
            if (o == null) continue;
            c.addView(listRow(R.drawable.ic_lock, cardLabel(o), o.optString("ccName") + "  " + o.optString("ccMonth") + "/" + o.optString("ccYear"), new Runnable() {
                public void run() { editRecord(o, true, c); }
            }));
        }
        TextView add = Ui.pillButton(a, "Add card", a.accent(), Ui.ON_ACCENT);
        Panels.click(add, new Runnable() { public void run() { editRecord(null, true, c); } });
        c.addView(add, Ui.margins(Ui.lp(-1, Ui.dp(46)), 0, 18, 0, 0));
    }

    private View listRow(int icon, String title, String sub, Runnable r) {
        LinearLayout row = Ui.row(a);
        row.setMinimumHeight(Ui.dp(58));
        row.setPadding(Ui.dp(4), 0, Ui.dp(4), 0);
        row.setBackground(Ui.ripple(Ui.round(0x00000000, 12)));
        row.addView(Ui.icon(a, icon, a.accent(), 20));
        LinearLayout tx = Ui.col(a);
        tx.setPadding(Ui.dp(14), 0, 0, 0);
        tx.addView(Ui.single(Ui.text(a, title, 15, Ui.TEXT, false)));
        if (sub != null && !sub.trim().isEmpty()) {
            TextView s = Ui.single(Ui.text(a, sub, 12.5f, Ui.MUTED, false));
            s.setPadding(0, Ui.dp(3), 0, 0);
            tx.addView(s);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        Panels.click(row, r);
        return row;
    }

    private void editRecord(final JSONObject existing, final boolean card, final LinearLayout list) {
        final String[][] fields = card
                ? new String[][]{{"label", "Nickname (optional)"}, {"ccName", "Name on card"}, {"ccNumber", "Card number"}, {"ccMonth", "Expiry month (MM)"}, {"ccYear", "Expiry year (YYYY)"}}
                : new String[][]{{"label", "Label (e.g. Home)"}, {"given", "First name"}, {"family", "Last name"}, {"org", "Company"}, {"line1", "Address line 1"},
                        {"line2", "Address line 2"}, {"city", "Town or city"}, {"region", "County"}, {"postcode", "Postcode"}, {"countryName", "Country"},
                        {"tel", "Phone"}, {"email", "Email"}};
        LinearLayout c = Ui.col(a);
        final View[] holder = new View[1];
        c.addView(Ui.text(a, existing == null ? (card ? "Add card" : "Add address") : (card ? "Edit card" : "Edit address"), 19, Ui.TEXT, true));
        final EditText[] inputs = new EditText[fields.length];
        for (int i = 0; i < fields.length; i++) {
            String def = existing == null ? (fields[i][0].equals("countryName") ? Locale.getDefault().getDisplayCountry() : "") : existing.optString(fields[i][0]);
            inputs[i] = field(c, fields[i][1], def, false);
            String k = fields[i][0];
            if (k.equals("ccNumber") || k.equals("ccMonth") || k.equals("ccYear") || k.equals("tel")) inputs[i].setInputType(k.equals("tel") ? InputType.TYPE_CLASS_PHONE : InputType.TYPE_CLASS_NUMBER);
            if (k.equals("email")) inputs[i].setInputType(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS | InputType.TYPE_CLASS_TEXT);
        }
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(16), 0, 0);
        TextView del = Ui.pillButton(a, existing == null ? "Cancel" : "Delete", Ui.BG, existing == null ? Ui.TEXT : Ui.WARN);
        Panels.click(del, new Runnable() {
            public void run() {
                if (existing != null) {
                    JSONArray src = card ? cards() : profiles(), keep = new JSONArray();
                    for (int i = 0; i < src.length(); i++) if (src.optJSONObject(i) != existing) keep.put(src.opt(i));
                    try { vault().put(card ? "cards" : "profiles", keep); } catch (Exception ignored) {}
                    save();
                }
                a.removeOverlay(holder[0]);
                if (card) fillCardList(list); else fillAddressList(list);
            }
        });
        TextView sv = Ui.pillButton(a, "Save", a.accent(), Ui.ON_ACCENT);
        Panels.click(sv, new Runnable() {
            public void run() {
                try {
                    JSONObject o = existing != null ? existing : new JSONObject();
                    for (int i = 0; i < fields.length; i++) o.put(fields[i][0], inputs[i].getText().toString().trim());
                    if (card) {
                        String num = o.optString("ccNumber").replaceAll("\\D", "");
                        if (num.length() < 12) { a.toast("Check the card number"); return; }
                        o.put("ccNumber", num);
                        String y = o.optString("ccYear");
                        if (y.length() == 2) o.put("ccYear", "20" + y);
                    } else {
                        String full = (o.optString("given") + " " + o.optString("family")).trim();
                        o.put("name", full);
                        o.put("street", (o.optString("line1") + (o.optString("line2").isEmpty() ? "" : "\n" + o.optString("line2"))).trim());
                    }
                    if (existing == null) (card ? cards() : profiles()).put(o);
                    save();
                } catch (Exception ignored) {}
                a.removeOverlay(holder[0]);
                if (card) fillCardList(list); else fillAddressList(list);
            }
        });
        btns.addView(del, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 0, 0, 6, 0));
        btns.addView(sv, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(46), 1f), 6, 0, 0, 0));
        c.addView(btns);
        holder[0] = a.panels.sheet(c);
    }

    // ================================================================== import from Chrome / Google Password Manager (CSV)

    void pickCsv() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        a.suppressLock = true;
        a.startActivityForResult(i, MainActivity.REQ_PWCSV);
        a.toast("Choose the passwords .csv exported from Chrome or Google Password Manager");
    }

    void importCsv(Uri uri) {
        try {
            String text = new String(Ext.readAll(a.getContentResolver().openInputStream(uri)), "UTF-8").replace("﻿", "");
            List<String[]> rows = csv(text);
            if (rows.isEmpty()) { a.toast("That file is empty"); return; }
            String[] head = rows.get(0);
            int iu = -1, iuser = -1, ipass = -1;
            for (int i = 0; i < head.length; i++) {
                String h = head[i].trim().toLowerCase(Locale.ROOT);
                if (h.equals("url") || h.equals("origin") || h.equals("website")) iu = i;
                if (h.equals("username") || h.equals("login") || h.equals("user")) iuser = i;
                if (h.equals("password")) ipass = i;
            }
            if (iu < 0 || ipass < 0) { a.toast("This isn't a passwords export (needs url and password columns)"); return; }
            int added = 0;
            for (int r = 1; r < rows.size(); r++) {
                String[] row = rows.get(r);
                if (row.length <= Math.max(iu, ipass)) continue;
                String host = Ui.host(row[iu].contains("://") ? row[iu] : "https://" + row[iu]);
                String user = iuser >= 0 && iuser < row.length ? row[iuser] : "";
                String pass = row[ipass];
                if (host.isEmpty() || pass.isEmpty()) continue;
                boolean dup = false;
                for (JSONObject o : loginsFor(host)) if (o.optString("user").equals(user)) { o.put("pass", pass); dup = true; }
                if (!dup) { logins().put(new JSONObject().put("host", host).put("user", user).put("pass", pass).put("created", System.currentTimeMillis())); added++; }
            }
            save();
            a.toast("Imported " + added + " passwords. You can now delete the CSV file.");
        } catch (Exception e) {
            a.toast("Couldn't read that file");
        }
    }

    static List<String[]> csv(String text) {
        List<String[]> out = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (q) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { f.append('"'); i++; } else q = false;
                } else f.append(ch);
            } else if (ch == '"') q = true;
            else if (ch == ',') { cur.add(f.toString()); f.setLength(0); }
            else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                cur.add(f.toString());
                f.setLength(0);
                if (!(cur.size() == 1 && cur.get(0).isEmpty())) out.add(cur.toArray(new String[0]));
                cur = new ArrayList<>();
            } else f.append(ch);
        }
        if (f.length() > 0 || !cur.isEmpty()) { cur.add(f.toString()); out.add(cur.toArray(new String[0])); }
        return out;
    }
}
