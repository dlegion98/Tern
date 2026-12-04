package com.bastion.browser;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ideas from Dia: an assistant that knows your tabs. Chat about the page you're on, @-mention other tabs,
 * run Skills (built-in or your own), and get writing help on text you select. You bring your own key
 * (Gemini has a free tier); nothing is sent until you ask.
 */
final class Assistant {
    final MainActivity a;

    Assistant(MainActivity a) { this.a = a; }

    private SharedPreferences prefs;

    SharedPreferences p() {
        if (prefs == null) prefs = a.getSharedPreferences("ai", 0);
        return prefs;
    }

    // ------------------------------------------------------------------ provider

    static final String[] PROVIDERS = {"gemini", "claude", "openai"};
    static final String[] PROVIDER_NAMES = {"Gemini", "Claude", "ChatGPT"};
    static final String[] DEFAULT_MODELS = {"gemini-2.5-flash", "claude-haiku-5-5", "gpt-5-mini"};
    static final String[] KEY_PAGES = {"https://aistudio.google.com/apikey", "https://console.anthropic.com/settings/keys", "https://platform.openai.com/api-keys"};

    int provider() {
        String s = p().getString("provider", "gemini");
        for (int i = 0; i < PROVIDERS.length; i++) if (PROVIDERS[i].equals(s)) return i;
        return 0;
    }

    String key() { return p().getString("key_" + PROVIDERS[provider()], "").trim(); }

    String model() {
        String m = p().getString("model_" + PROVIDERS[provider()], "").trim();
        return m.isEmpty() ? DEFAULT_MODELS[provider()] : m;
    }

    boolean ready() { return !key().isEmpty(); }

    boolean useHistory() { return p().getBoolean("history", false); }

    boolean writingHelp() { return p().getBoolean("writing", true); }

    // ------------------------------------------------------------------ skills

    static final String[][] BUILTIN = {
            {"Summarise", "Summarise this in a few short bullet points, then one line on why it matters."},
            {"Key points", "List the key facts, numbers, names and dates. Bullets only."},
            {"Explain simply", "Explain this simply, as if to a curious 12-year-old. Keep it short."},
            {"Compare tabs", "Compare the tabs I've included. Show the main differences side by side (a short table or bullets), then say which fits best for what."},
            {"Pros & cons", "Give the main pros and cons, then a one-line verdict."},
            {"To-do list", "Turn this into a clear checklist of things to do, in order."},
            {"Quiz me", "Ask me 3 quick questions to check I understood this. One at a time; wait for my answer before the next."},
            {"Reply for me", "Draft a short, friendly reply to this. Give only the reply."},
    };

    JSONArray custom() {
        try { return new JSONArray(p().getString("skills", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    void saveCustom(JSONArray arr) { p().edit().putString("skills", arr.toString()).apply(); }

    List<String[]> skills() {
        List<String[]> l = new ArrayList<>();
        JSONArray c = custom();
        for (int i = 0; i < c.length(); i++) {
            JSONObject o = c.optJSONObject(i);
            if (o != null) l.add(new String[]{o.optString("name"), o.optString("prompt"), "custom"});
        }
        for (String[] s : BUILTIN) l.add(new String[]{s[0], s[1], null});
        return l;
    }

    // ------------------------------------------------------------------ reading tabs

    interface Got { void done(String text); }

    private static final String EXTRACT = "(function(L){try{var s=(window.getSelection&&getSelection().toString())||'';"
            + "var m=document.querySelector('article')||document.querySelector('main,[role=main]')||document.body;"
            + "var t=(m&&m.innerText)||'';if(t.length<600&&document.body)t=document.body.innerText||'';"
            + "t=t.replace(/[ \\t]+\\n/g,'\\n').replace(/\\n{3,}/g,'\\n\\n');"
            + "var d=document.querySelector('meta[name=description]');"
            + "return JSON.stringify({t:t.slice(0,L),d:d?d.content:''})}catch(e){return '{}'}})";

    /** Reads the text of each tab (loaded ones only; others are described by title and address). */
    void gather(final List<Store.Tab> tabs, final Got g) {
        if (tabs.isEmpty()) { g.done(""); return; }
        final String[] parts = new String[tabs.size()];
        final int[] left = {tabs.size()};
        final boolean[] finished = {false};
        final Runnable finish = new Runnable() {
            public void run() {
                if (finished[0]) return;
                finished[0] = true;
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < parts.length; i++) {
                    Store.Tab t = tabs.get(i);
                    b.append("\n\n=== Tab ").append(i + 1).append(": ").append(Ui.prettyName(t.title, t.url)).append(" — ").append(t.url).append(" ===\n");
                    b.append(parts[i] == null ? "(Couldn't read this page; only its title and address are known.)" : parts[i]);
                }
                g.done(b.toString());
            }
        };
        int limit = Math.max(6000, 28000 / tabs.size());
        for (int i = 0; i < tabs.size(); i++) {
            final int k = i;
            Store.Tab t = tabs.get(i);
            WebView w = a.webviews.get(t.id);
            if (w == null || t.url == null || !t.url.startsWith("http")) {
                if (--left[0] == 0) finish.run();
                continue;
            }
            w.evaluateJavascript(EXTRACT + "(" + limit + ")", new ValueCallback<String>() {
                public void onReceiveValue(String v) {
                    try {
                        JSONObject o = new JSONObject(new JSONArray("[" + v + "]").getString(0));
                        String d = o.optString("d"), tx = o.optString("t");
                        parts[k] = (d.isEmpty() ? "" : "Description: " + d + "\n\n") + tx;
                    } catch (Exception ignored) {}
                    if (--left[0] == 0) finish.run();
                }
            });
        }
        a.ui.postDelayed(finish, 3500); // a page that never answers shouldn't hold the chat up
    }

    // ------------------------------------------------------------------ talking to the model

    interface Reply { void done(String text, String error); }

    void send(final String system, final List<String[]> msgs, final Reply r) {
        final int prov = provider();
        final String key = key(), model = model();
        final List<String[]> copy = new ArrayList<>(msgs);
        new Thread(new Runnable() {
            public void run() {
                String out = null, err = null;
                try { out = call(prov, key, model, system, copy); }
                catch (java.net.UnknownHostException e) { err = "You're offline. Check your connection and try again."; }
                catch (java.net.SocketTimeoutException e) { err = "The assistant took too long to answer. Try again."; }
                catch (Exception e) { err = e.getMessage() == null ? "Something went wrong." : e.getMessage(); }
                final String o = out, er = err;
                a.ui.post(new Runnable() { public void run() { r.done(o, er); } });
            }
        }, "assistant").start();
    }

    static String call(int prov, String key, String model, String system, List<String[]> msgs) throws Exception {
        String url;
        JSONObject body = new JSONObject();
        Map<String, String> headers = new HashMap<>();
        if (prov == 0) {
            url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
            headers.put("x-goog-api-key", key);
            body.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))));
            JSONArray contents = new JSONArray();
            for (String[] m : msgs) contents.put(new JSONObject().put("role", "user".equals(m[0]) ? "user" : "model")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", m[1]))));
            body.put("contents", contents);
        } else if (prov == 1) {
            url = "https://api.anthropic.com/v1/messages";
            headers.put("x-api-key", key);
            headers.put("anthropic-version", "2023-06-01");
            body.put("model", model).put("max_tokens", 2048).put("system", system);
            JSONArray ms = new JSONArray();
            for (String[] m : msgs) ms.put(new JSONObject().put("role", m[0]).put("content", m[1]));
            body.put("messages", ms);
        } else {
            url = "https://api.openai.com/v1/chat/completions";
            headers.put("Authorization", "Bearer " + key);
            JSONArray ms = new JSONArray();
            ms.put(new JSONObject().put("role", "system").put("content", system));
            for (String[] m : msgs) ms.put(new JSONObject().put("role", m[0]).put("content", m[1]));
            body.put("model", model).put("messages", ms);
        }
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(120000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
        OutputStream os = c.getOutputStream();
        os.write(body.toString().getBytes("UTF-8"));
        os.close();
        int code = c.getResponseCode();
        java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String resp = in == null ? "" : new String(Ext.readAll(in), "UTF-8");
        c.disconnect();
        if (code >= 400) {
            String msg = "";
            try {
                JSONObject e = new JSONObject(resp);
                Object er = e.opt("error");
                msg = er instanceof JSONObject ? ((JSONObject) er).optString("message") : String.valueOf(er == null ? "" : er);
            } catch (Exception ignored) {}
            if (code == 401 || code == 403 || (code == 400 && msg.toLowerCase(Locale.ROOT).contains("api key")))
                throw new Exception("Your " + PROVIDER_NAMES[prov] + " key was turned down. Check it in Settings → Assistant.");
            if (code == 404) throw new Exception("The model “" + model + "” wasn't found. Change it in Settings → Assistant.");
            if (code == 429) throw new Exception("You've hit your " + PROVIDER_NAMES[prov] + " usage limit for now. Try again in a minute.");
            throw new Exception(PROVIDER_NAMES[prov] + " said: " + (msg.isEmpty() ? "error " + code : msg));
        }
        JSONObject o = new JSONObject(resp);
        StringBuilder out = new StringBuilder();
        if (prov == 0) {
            JSONArray cands = o.optJSONArray("candidates");
            JSONObject cand = cands == null ? null : cands.optJSONObject(0);
            JSONArray parts = cand == null || cand.optJSONObject("content") == null ? null : cand.optJSONObject("content").optJSONArray("parts");
            if (parts != null) for (int i = 0; i < parts.length(); i++) if (!parts.optJSONObject(i).optBoolean("thought")) out.append(parts.optJSONObject(i).optString("text"));
            if (out.length() == 0 && cand != null && "SAFETY".equals(cand.optString("finishReason"))) throw new Exception("Gemini declined to answer that.");
        } else if (prov == 1) {
            JSONArray parts = o.optJSONArray("content");
            if (parts != null) for (int i = 0; i < parts.length(); i++) if ("text".equals(parts.optJSONObject(i).optString("type"))) out.append(parts.optJSONObject(i).optString("text"));
        } else {
            JSONArray ch = o.optJSONArray("choices");
            if (ch != null && ch.length() > 0) out.append(ch.optJSONObject(0).optJSONObject("message").optString("content"));
        }
        if (out.length() == 0) throw new Exception("The assistant sent back an empty answer. Try again.");
        return out.toString().trim();
    }

    String systemPrompt(String tabs, String quote) {
        StringBuilder b = new StringBuilder();
        b.append("You are the assistant built into Tern, a web browser on an Android phone. Be helpful, accurate and concise. ")
                .append("Use short paragraphs and bullets; use **bold** sparingly; no preamble and no sign-off. ")
                .append("When the question is about the user's tabs, answer from the tab contents below and say if they don't contain the answer. ")
                .append("Don't invent links. Today is ").append(new java.text.SimpleDateFormat("EEEE d MMMM yyyy", Locale.UK).format(new java.util.Date()))
                .append(". Reply in the language the user writes in (their phone is set to ").append(Locale.getDefault().getDisplayLanguage(Locale.ENGLISH)).append(").");
        if (useHistory() && !a.store.space().isPrivate) {
            StringBuilder h = new StringBuilder();
            int n = 0;
            for (Store.Item it : a.store.history) {
                if (n >= 25) break;
                if (it.url == null || !it.url.startsWith("http")) continue;
                h.append("\n- ").append(Ui.prettyName(it.title, it.url)).append(" (").append(Ui.host(it.url)).append(")");
                n++;
            }
            if (n > 0) b.append("\n\nPages the user visited recently (newest first), for context:").append(h);
        }
        if (quote != null && !quote.isEmpty()) b.append("\n\nThe user selected this text on the page:\n\"\"\"\n").append(quote).append("\n\"\"\"");
        if (tabs != null && !tabs.isEmpty()) b.append("\n\nThe user's included tabs:").append(tabs);
        else b.append("\n\nNo tabs are included in this chat.");
        return b.toString();
    }

    // ------------------------------------------------------------------ the chat panel

    private static final class Chat {
        final List<String[]> msgs = new ArrayList<>();          // role, text (what the model sees)
        final List<String[]> shown = new ArrayList<>();         // role, text, label (what the user sees)
        final LinkedHashSet<String> tabs = new LinkedHashSet<>();
        String quote;
        String draft = "";
        boolean replaceable;
        WebView source;
    }

    private final Map<String, Chat> chats = new HashMap<>();
    private Chat chat;
    private FrameLayout wrap;
    private LinearLayout list, ctxRow;
    private ScrollView scroll;
    private EditText input;
    private boolean busy;
    private int turn;

    private Chat chatFor(Store.Tab t) {
        String id = t == null ? "none" : t.id;
        Chat c = chats.get(id);
        if (c == null) {
            c = new Chat();
            if (t != null && !Store.HOME.equals(t.url)) c.tabs.add(t.id);
            chats.put(id, c);
        }
        return c;
    }

    /** Opens the chat for the current tab. A question or a selected passage can be passed in. */
    void open(String question, String quote) {
        chat = chatFor(a.currentTab());
        if (quote != null) { chat.quote = quote; chat.replaceable = false; chat.source = null; }
        build();
        if (question != null && !question.trim().isEmpty()) ask(question.trim(), null);
    }

    boolean isOpen() { return wrap != null && wrap.getParent() != null; }

    private void close() {
        if (wrap != null) a.removeOverlay(wrap);
        wrap = null;
    }

    void build() { build(true); }

    void build(boolean focus) {
        if (wrap != null) a.removeOverlayNow(wrap);
        final FrameLayout w = new FrameLayout(a);
        wrap = w;
        View scrim = new View(a);
        scrim.setBackgroundColor(Ui.dark ? 0x99000000 : 0x59000000);
        scrim.setClickable(true);
        scrim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { close(); } });
        w.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout card = Ui.col(a);
        card.setBackground(Ui.round(Ui.SURFACE, 28 * Ui.cornerScale));
        card.setElevation(Ui.dp(18));
        card.setClickable(true);
        card.setClipToOutline(true);

        // header
        LinearLayout head = Ui.row(a);
        head.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(6), Ui.dp(4));
        FrameLayout badge = new FrameLayout(a);
        badge.setBackground(Ui.round(Ui.PRIMARY_CONT, 12));
        badge.addView(Ui.icon(a, R.drawable.ic_sparkle, Ui.ON_PRIMARY_CONT, 18), Ui.flp(Ui.dp(18), Ui.dp(18), Gravity.CENTER));
        head.addView(badge, Ui.lp(Ui.dp(34), Ui.dp(34)));
        LinearLayout ht = Ui.col(a);
        ht.setPadding(Ui.dp(12), 0, 0, 0);
        ht.addView(Ui.text(a, "Ask Tern", 17, Ui.TEXT, true));
        TextView sub = Ui.single(Ui.text(a, ready() ? PROVIDER_NAMES[provider()] + " · " + model() : "Not set up yet", 12, Ui.MUTED, false));
        ht.addView(sub);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton fresh = Ui.iconButton(a, R.drawable.ic_plus, Ui.TEXT2, 0, 44, "New chat");
        Panels.click(fresh, new Runnable() {
            public void run() {
                Store.Tab t = a.currentTab();
                chats.remove(t == null ? "none" : t.id);
                chat = chatFor(t);
                build(true);
            }
        });
        head.addView(fresh);
        ImageButton cp = Ui.iconButton(a, R.drawable.ic_copy, Ui.TEXT2, 0, 44, "Copy the whole chat");
        Panels.click(cp, new Runnable() {
            public void run() {
                if (chat.shown.isEmpty()) { a.toast("Nothing to copy yet"); return; }
                StringBuilder b = new StringBuilder();
                for (String[] m : chat.shown) if (!"error".equals(m[0])) b.append("user".equals(m[0]) ? "You: " : "Tern: ").append("user".equals(m[0]) && m[2] != null ? m[2] : plain(m[1])).append("\n\n");
                a.copy(b.toString().trim());
                a.toast("Chat copied");
            }
        });
        head.addView(cp);
        ImageButton set = Ui.iconButton(a, R.drawable.ic_settings, Ui.TEXT2, 0, 44, "Assistant settings");
        Panels.click(set, new Runnable() { public void run() { settingsPage(); } });
        head.addView(set);
        ImageButton x = Ui.iconButton(a, R.drawable.ic_close, Ui.TEXT2, 0, 44, "Close");
        Panels.click(x, new Runnable() { public void run() { close(); } });
        head.addView(x);
        card.addView(head, Ui.lp(-1, -2));

        // what's included
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        ctxRow = Ui.row(a);
        ctxRow.setPadding(Ui.dp(14), Ui.dp(4), Ui.dp(14), Ui.dp(8));
        hs.addView(ctxRow);
        card.addView(hs, Ui.lp(-1, -2));
        renderContext();
        card.addView(Ui.divider(a));

        // conversation
        scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        list = Ui.col(a);
        list.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
        scroll.addView(list);
        card.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        renderMessages();

        // skills
        HorizontalScrollView ss = new HorizontalScrollView(a);
        ss.setHorizontalScrollBarEnabled(false);
        LinearLayout skillRow = Ui.row(a);
        skillRow.setPadding(Ui.dp(12), Ui.dp(6), Ui.dp(12), Ui.dp(6));
        for (final String[] s : skills()) {
            TextView chip = chip(s[0], s[2] != null ? Ui.PRIMARY_CONT : Ui.CHIP, s[2] != null ? Ui.ON_PRIMARY_CONT : Ui.TEXT2);
            Panels.click(chip, new Runnable() { public void run() { runSkill(s); } });
            if (s[2] != null) Panels.longClick(chip, new Runnable() { public void run() { editSkill(s[0]); } });
            skillRow.addView(chip, Ui.margins(Ui.lp(-2, Ui.dp(34)), 0, 0, 8, 0));
        }
        TextView addSkill = chip("+ New skill", 0x00000000, a.accent());
        addSkill.setBackground(Ui.ripple(Ui.roundStroke(0x00000000, 17, Ui.OUTLINE, 1f)));
        Panels.click(addSkill, new Runnable() { public void run() { editSkill(null); } });
        skillRow.addView(addSkill, Ui.lp(-2, Ui.dp(34)));
        ss.addView(skillRow);
        card.addView(ss, Ui.lp(-1, -2));

        // input
        LinearLayout box = Ui.row(a);
        box.setGravity(Gravity.BOTTOM);
        box.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(5), Ui.dp(5));
        box.setBackground(Ui.round(Ui.CARD2, 24));
        input = new EditText(a);
        input.setHint(chat.tabs.isEmpty() ? "Ask anything · @ adds a tab" : "Ask about this page · @ adds a tab");
        if (!chat.draft.isEmpty()) { input.setText(chat.draft); input.setSelection(input.length()); }
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(15.5f);
        input.setBackground(null);
        input.setMaxLines(5);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
        box.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        final ImageButton send = Ui.iconButton(a, R.drawable.ic_forward, Ui.ON_ACCENT, 0, 40, "Send");
        send.setBackground(Ui.round(a.accent(), 20));
        send.setRotation(-90);
        send.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        Panels.click(send, new Runnable() {
            public void run() {
                String q = input.getText().toString().trim();
                if (q.isEmpty() || busy) return;
                input.setText("");
                ask(q, null);
            }
        });
        box.addView(send, Ui.lp(Ui.dp(40), Ui.dp(40)));
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            public void onTextChanged(CharSequence s, int st, int before, int count) {
                if (count == 1 && st < s.length() && s.charAt(st) == '@' && (st == 0 || Character.isWhitespace(s.charAt(st - 1)))) {
                    final int at = st;
                    a.ui.post(new Runnable() {
                        public void run() {
                            Editable e = input.getText();
                            if (at < e.length() && e.charAt(at) == '@') e.delete(at, at + 1);
                            pickTab();
                        }
                    });
                }
            }
            public void afterTextChanged(Editable e) { if (chat != null) chat.draft = e.toString(); }
        });
        LinearLayout inputRow = Ui.col(a);
        inputRow.setPadding(Ui.dp(12), Ui.dp(2), Ui.dp(12), Ui.dp(12));
        inputRow.addView(box, Ui.lp(-1, -2));
        card.addView(inputRow, Ui.lp(-1, -2));

        FrameLayout.LayoutParams lp;
        if (a.wide) {
            lp = Ui.flp(Ui.dp(440), -1, Gravity.END);
            lp.setMargins(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        } else {
            lp = Ui.flp(-1, -1, Gravity.BOTTOM);
            lp.setMargins(Ui.dp(6), Ui.dp(48), Ui.dp(6), Ui.dp(6));
        }
        w.addView(card, lp);
        // iOS: slides up from the bottom on phones, in from the side on wide screens
        card.setTranslationY(a.wide ? 0 : a.getResources().getDisplayMetrics().heightPixels * 0.7f);
        card.setTranslationX(a.wide ? Ui.dp(460) : 0);
        card.animate().translationY(0).translationX(0).setDuration(Ui.d(520)).setInterpolator(Ui.spring()).start();
        a.pushOverlay(w);
        if (ready() && focus) {
            input.requestFocus();
            input.postDelayed(new Runnable() {
                public void run() {
                    android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                    if (im != null && chat.shown.isEmpty()) im.showSoftInput(input, 0);
                }
            }, 200);
        }
    }

    private TextView chip(String text, int bg, int fg) {
        TextView t = Ui.single(Ui.text(a, text, 13, fg, true));
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        t.setBackground(Ui.ripple(Ui.round(bg, 17)));
        return t;
    }

    private void renderContext() {
        if (ctxRow == null) return;
        ctxRow.removeAllViews();
        for (final String id : new ArrayList<>(chat.tabs)) {
            Store.Tab t = a.store.findTab(id);
            if (t == null) { chat.tabs.remove(id); continue; }
            LinearLayout c = Ui.row(a);
            c.setPadding(Ui.dp(8), 0, Ui.dp(4), 0);
            c.setBackground(Ui.round(Ui.CARD2, 16));
            c.addView(a.panels.favicon(t.url, Ui.prettyName(t.title, t.url), 16), Ui.lp(Ui.dp(18), Ui.dp(18)));
            TextView n = Ui.single(Ui.text(a, Ui.prettyName(t.title, t.url), 12.5f, Ui.TEXT2, false));
            n.setMaxWidth(Ui.dp(150));
            n.setPadding(Ui.dp(6), 0, Ui.dp(2), 0);
            c.addView(n);
            ImageButton rm = Ui.iconButton(a, R.drawable.ic_close, Ui.MUTED, 0, 28, "Leave out " + Ui.prettyName(t.title, t.url));
            rm.setPadding(Ui.dp(7), Ui.dp(7), Ui.dp(7), Ui.dp(7));
            Panels.click(rm, new Runnable() { public void run() { chat.tabs.remove(id); renderContext(); } });
            c.addView(rm, Ui.lp(Ui.dp(28), Ui.dp(28)));
            ctxRow.addView(c, Ui.margins(Ui.lp(-2, Ui.dp(32)), 0, 0, 6, 0));
        }
        if (chat.quote != null) {
            LinearLayout c = Ui.row(a);
            c.setPadding(Ui.dp(10), 0, Ui.dp(4), 0);
            c.setBackground(Ui.round(Ui.PRIMARY_CONT, 16));
            TextView n = Ui.single(Ui.text(a, "“" + chat.quote.replace('\n', ' ') + "”", 12.5f, Ui.ON_PRIMARY_CONT, false));
            n.setMaxWidth(Ui.dp(170));
            c.addView(n);
            ImageButton rm = Ui.iconButton(a, R.drawable.ic_close, Ui.ON_PRIMARY_CONT, 0, 28, "Remove selection");
            rm.setPadding(Ui.dp(7), Ui.dp(7), Ui.dp(7), Ui.dp(7));
            Panels.click(rm, new Runnable() { public void run() { chat.quote = null; chat.replaceable = false; renderContext(); } });
            c.addView(rm, Ui.lp(Ui.dp(28), Ui.dp(28)));
            ctxRow.addView(c, Ui.margins(Ui.lp(-2, Ui.dp(32)), 0, 0, 6, 0));
        }
        TextView add = chip("@ Add tab", 0x00000000, a.accent());
        add.setBackground(Ui.ripple(Ui.roundStroke(0x00000000, 16, Ui.OUTLINE, 1f)));
        Panels.click(add, new Runnable() { public void run() { pickTab(); } });
        ctxRow.addView(add, Ui.lp(-2, Ui.dp(32)));
    }

    private void pickTab() {
        final List<Store.Tab> options = new ArrayList<>();
        for (Store.Tab t : a.store.space().tabs) if (!Store.HOME.equals(t.url) && !chat.tabs.contains(t.id)) options.add(t);
        if (options.isEmpty()) { a.toast("All your open tabs are already included"); return; }
        String[] names = new String[options.size() + (options.size() > 1 ? 1 : 0)];
        int i = 0;
        if (options.size() > 1) names[i++] = "All open tabs (" + options.size() + ")";
        for (Store.Tab t : options) names[i++] = Ui.prettyName(t.title, t.url) + "  ·  " + Ui.host(t.url);
        final boolean all = options.size() > 1;
        a.panels.dialog().setTitle("Include a tab").setItems(names, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int which) {
                if (all && which == 0) { for (Store.Tab t : options) chat.tabs.add(t.id); }
                else chat.tabs.add(options.get(which - (all ? 1 : 0)).id);
                renderContext();
                input.requestFocus();
            }
        }).show();
    }

    private void renderMessages() {
        list.removeAllViews();
        if (!ready()) { list.addView(setupCard()); return; }
        if (chat.shown.isEmpty()) {
            LinearLayout e = Ui.col(a);
            e.setGravity(Gravity.CENTER_HORIZONTAL);
            e.setPadding(Ui.dp(12), Ui.dp(36), Ui.dp(12), Ui.dp(12));
            e.addView(Ui.icon(a, R.drawable.ic_sparkle, a.accent(), 34));
            TextView t = Ui.text(a, chat.tabs.isEmpty() ? "What can I help with?" : "Ask about this page", 19, Ui.TEXT, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(12), 0, Ui.dp(6));
            e.addView(t);
            TextView s = Ui.text(a, "Pick a skill below, type @ to bring in another tab, or just ask. Select text on a page and choose Rewrite for writing help.", 13.5f, Ui.MUTED, false);
            s.setGravity(Gravity.CENTER);
            e.addView(s);
            Store.Tab pt = a.currentTab();
            if (pt != null && !Store.HOME.equals(pt.url) && !chat.tabs.isEmpty()) {
                String hay = (pt.url + " " + pt.title).toLowerCase(Locale.ROOT);
                String[] starters = hay.matches(".*(amazon|ebay|argos|currys|/product|/dp/|shop|buy|deal|price).*")
                        ? new String[]{"Is this a good deal?", "What are the main pros and cons?", "What should I check before buying?"}
                        : hay.matches(".*(youtube|video|watch|podcast).*")
                        ? new String[]{"What is this about?", "What are the key points?", "Is it worth my time?"}
                        : hay.matches(".*(recipe|cook|bake).*")
                        ? new String[]{"List the ingredients", "Give me the steps, short", "How can I make it quicker?"}
                        : new String[]{"Summarise this page", "What are the key facts?", "Explain it simply"};
                LinearLayout sc = Ui.col(a);
                sc.setPadding(0, Ui.dp(18), 0, 0);
                for (final String st : starters) {
                    TextView ch = Ui.text(a, st, 14.5f, Ui.TEXT, false);
                    ch.setPadding(Ui.dp(16), Ui.dp(11), Ui.dp(16), Ui.dp(11));
                    ch.setBackground(Ui.ripple(Ui.round(Ui.CARD2, 14)));
                    Panels.click(ch, new Runnable() { public void run() { ask(st, null); } });
                    sc.addView(ch, Ui.margins(Ui.lp(-1, -2), 0, 0, 0, 8));
                }
                e.addView(sc, Ui.lp(-1, -2));
            }
            list.addView(e, Ui.lp(-1, -2));
            return;
        }
        for (int i = 0; i < chat.shown.size(); i++) addBubble(chat.shown.get(i), i == chat.shown.size() - 1);
        scrollDown();
    }

    private void scrollDown() {
        scroll.post(new Runnable() { public void run() { scroll.fullScroll(View.FOCUS_DOWN); } });
    }

    private View addBubble(String[] m, boolean last) {
        if ("user".equals(m[0])) {
            TextView t = Ui.text(a, m[2] != null ? m[2] : m[1], 15, Ui.ON_PRIMARY_CONT, false);
            t.setTextIsSelectable(true);
            t.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(10));
            t.setBackground(Ui.round(Ui.PRIMARY_CONT, 20));
            t.setMaxWidth(Ui.dp(a.wide ? 340 : 300));
            LinearLayout.LayoutParams lp = Ui.lp(-2, -2);
            lp.gravity = Gravity.END;
            lp.topMargin = Ui.dp(10);
            lp.bottomMargin = Ui.dp(6);
            list.addView(t, lp);
            return t;
        }
        LinearLayout box = Ui.col(a);
        boolean error = "error".equals(m[0]);
        TextView t = Ui.text(a, "", 15, error ? Ui.WARN : Ui.TEXT, false);
        t.setLineSpacing(Ui.dp(3), 1f);
        t.setText(error ? m[1] : md(m[1]));
        t.setTextIsSelectable(true);
        t.setMovementMethod(LinkMovementMethod.getInstance());
        box.addView(t, Ui.lp(-1, -2));
        final String text = m[1];
        LinearLayout acts = Ui.row(a);
        acts.setPadding(0, Ui.dp(4), 0, 0);
        if (error) {
            TextView retry = chip("Try again", Ui.CHIP, Ui.TEXT2);
            Panels.click(retry, new Runnable() {
                public void run() {
                    chat.shown.remove(chat.shown.size() - 1);
                    if (!chat.msgs.isEmpty() && "user".equals(chat.msgs.get(chat.msgs.size() - 1)[0])) {
                        String[] u = chat.msgs.remove(chat.msgs.size() - 1);
                        String[] su = chat.shown.isEmpty() ? null : chat.shown.remove(chat.shown.size() - 1);
                        ask(u[1], su == null ? null : su[2]);
                    } else renderMessages();
                }
            });
            acts.addView(retry, Ui.lp(-2, Ui.dp(32)));
            if (text.contains("Settings → Assistant")) {
                TextView open = chip("Open settings", Ui.CHIP, Ui.TEXT2);
                Panels.click(open, new Runnable() { public void run() { settingsPage(); } });
                acts.addView(open, Ui.margins(Ui.lp(-2, Ui.dp(32)), 8, 0, 0, 0));
            }
        } else {
            ImageButton cp = Ui.iconButton(a, R.drawable.ic_copy, Ui.MUTED, 0, 34, "Copy");
            cp.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
            Panels.click(cp, new Runnable() { public void run() { a.copy(plain(text)); a.toast("Copied"); } });
            acts.addView(cp);
            ImageButton say = Ui.iconButton(a, R.drawable.ic_play, Ui.MUTED, 0, 34, "Read aloud");
            say.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
            Panels.click(say, new Runnable() { public void run() { speak(plain(text)); } });
            acts.addView(say);
            ImageButton sh = Ui.iconButton(a, R.drawable.ic_share, Ui.MUTED, 0, 34, "Share");
            sh.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
            Panels.click(sh, new Runnable() {
                public void run() {
                    android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, plain(text));
                    a.startActivity(android.content.Intent.createChooser(i, "Share"));
                }
            });
            acts.addView(sh);
            if (last && !(chat.quote != null && chat.replaceable)) {
                for (final String[] fu : new String[][]{{"Shorter", "Make that shorter."}, {"More detail", "Go into more detail."}, {"Explain simply", "Explain that more simply."}}) {
                    TextView fc = chip(fu[0], Ui.CHIP, Ui.TEXT2);
                    Panels.click(fc, new Runnable() { public void run() { ask(fu[1], fu[0]); } });
                    acts.addView(fc, Ui.margins(Ui.lp(-2, Ui.dp(32)), 6, 0, 0, 0));
                }
            }
            if (last && chat.replaceable && chat.source != null) {
                TextView rep = chip("Replace selection", a.accent(), Ui.ON_ACCENT);
                Panels.click(rep, new Runnable() { public void run() { replaceSelection(plain(text)); } });
                acts.addView(rep, Ui.margins(Ui.lp(-2, Ui.dp(32)), 6, 0, 0, 0));
            }
            if (last && chat.quote != null && chat.replaceable) {
                for (final String tweak : new String[]{"Shorter", "Friendlier", "More formal"}) {
                    TextView c = chip(tweak, Ui.CHIP, Ui.TEXT2);
                    Panels.click(c, new Runnable() { public void run() { ask("Make it " + tweak.toLowerCase(Locale.ROOT) + ". Reply with only the rewritten text.", tweak); } });
                    acts.addView(c, Ui.margins(Ui.lp(-2, Ui.dp(32)), 6, 0, 0, 0));
                }
            }
        }
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(acts);
        box.addView(hs, Ui.lp(-1, -2));
        list.addView(box, Ui.margins(Ui.lp(-1, -2), 0, 4, 0, 8));
        return box;
    }

    /** Sends a message (label = what the bubble shows, e.g. a skill's name). */
    void ask(final String text, final String label) {
        if (!ready()) { renderMessages(); return; }
        if (busy) return;
        busy = true;
        final Chat c = chat;
        c.msgs.add(new String[]{"user", text});
        c.shown.add(new String[]{"user", text, label});
        renderMessages();
        final TextView dots = Ui.text(a, "Thinking…", 14, Ui.MUTED, false);
        dots.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        final LinearLayout thinking = Ui.row(a);
        thinking.addView(dots, new LinearLayout.LayoutParams(0, -2, 1f));
        final int myTurn = ++turn;
        TextView stop = Ui.text(a, "Stop", 14, a.accent(), true);
        stop.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(4), Ui.dp(8));
        Panels.click(stop, new Runnable() {
            public void run() {
                // the answer that's on its way is ignored; your question stays so you can edit and ask again
                turn++;
                busy = false;
                if (!c.msgs.isEmpty() && "user".equals(c.msgs.get(c.msgs.size() - 1)[0])) c.msgs.remove(c.msgs.size() - 1);
                if (!c.shown.isEmpty()) { String[] last = c.shown.remove(c.shown.size() - 1); if (input != null && last[2] == null) { input.setText(last[1]); input.setSelection(input.length()); } }
                renderMessages();
            }
        });
        thinking.addView(stop);
        list.addView(thinking);
        final android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofFloat(dots, "alpha", 1f, 0.35f);
        pulse.setDuration(Ui.d(700));
        pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        pulse.start();
        scrollDown();
        final List<Store.Tab> tabs = new ArrayList<>();
        for (String id : c.tabs) { Store.Tab t = a.store.findTab(id); if (t != null) tabs.add(t); }
        if (!tabs.isEmpty()) dots.setText(tabs.size() == 1 ? "Reading the page…" : "Reading " + tabs.size() + " tabs…");
        gather(tabs, new Got() {
            public void done(String ctx) {
                dots.setText("Thinking…");
                if (myTurn != turn) return;
                send(systemPrompt(ctx, c.quote), c.msgs, new Reply() {
                    public void done(String out, String err) {
                        if (myTurn != turn) return;   // stopped
                        busy = false;
                        pulse.cancel();
                        if (out != null) {
                            c.msgs.add(new String[]{"assistant", out});
                            c.shown.add(new String[]{"assistant", out, null});
                        } else {
                            c.shown.add(new String[]{"error", err, null});
                        }
                        if (c == chat && isOpen()) renderMessages();
                    }
                });
            }
        });
    }

    private void runSkill(String[] s) {
        if (!ready()) { renderMessages(); return; }
        if ("Compare tabs".equals(s[0]) && chat.tabs.size() < 2) {
            for (Store.Tab t : a.store.space().tabs) if (!Store.HOME.equals(t.url) && chat.tabs.size() < 6) chat.tabs.add(t.id);
            renderContext();
            if (chat.tabs.size() < 2) { a.toast("Open at least two tabs to compare"); return; }
        }
        ask(s[1], "⚡ " + s[0]);
    }

    // ------------------------------------------------------------------ setup inside the chat

    private View setupCard() {
        LinearLayout c = Ui.col(a);
        c.setPadding(Ui.dp(4), Ui.dp(12), Ui.dp(4), Ui.dp(12));
        c.addView(Ui.text(a, "Set up the assistant", 19, Ui.TEXT, true));
        TextView t = Ui.text(a, "Tern's assistant uses an AI service you choose, with your own key. Gemini has a free key that takes a minute to get. "
                + "Your key stays on this phone, and pages are only sent when you ask something.", 14, Ui.TEXT2, false);
        t.setPadding(0, Ui.dp(8), 0, Ui.dp(16));
        c.addView(t);
        c.addView(a.panels.segmented(PROVIDER_NAMES, provider(), new Panels.ChoiceHandler() {
            public void pick(int w) { p().edit().putString("provider", PROVIDERS[w]).apply(); renderMessages(); }
        }), Ui.lp(-1, -2));
        LinearLayout btns = Ui.row(a);
        btns.setPadding(0, Ui.dp(16), 0, 0);
        TextView get = Ui.pillButton(a, "Get a " + PROVIDER_NAMES[provider()] + " key", Ui.CHIP, Ui.TEXT);
        Panels.click(get, new Runnable() { public void run() { close(); a.openTab(KEY_PAGES[provider()], false); } });
        btns.addView(get, new LinearLayout.LayoutParams(0, Ui.dp(44), 1f));
        TextView paste = Ui.pillButton(a, "Paste key", a.accent(), Ui.ON_ACCENT);
        Panels.click(paste, new Runnable() { public void run() { askKey(new Runnable() { public void run() { build(); } }); } });
        btns.addView(paste, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(44), 1f), 10, 0, 0, 0));
        c.addView(btns, Ui.lp(-1, -2));
        return c;
    }

    private void askKey(final Runnable after) {
        String clip = "";
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence s = cm.getPrimaryClip().getItemAt(0).getText();
                if (s != null && s.toString().trim().matches("[A-Za-z0-9_\\-.]{20,}")) clip = s.toString().trim();
            }
        } catch (Exception ignored) {}
        a.panels.prompt(PROVIDER_NAMES[provider()] + " API key", clip, "Paste your key", new Panels.TextHandler() {
            public void done(String text) {
                p().edit().putString("key_" + PROVIDERS[provider()], text.trim()).apply();
                if (after != null) after.run();
            }
        });
    }

    // ------------------------------------------------------------------ custom skills

    private void editSkill(final String name) {
        JSONObject found = null;
        final JSONArray arr = custom();
        int idx = -1;
        for (int i = 0; i < arr.length(); i++) if (arr.optJSONObject(i).optString("name").equals(name)) { found = arr.optJSONObject(i); idx = i; }
        final int at = idx;
        LinearLayout f = Ui.col(a);
        f.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0);
        final EditText n = new EditText(a);
        n.setHint("Name, e.g. Recipe card");
        n.setSingleLine(true);
        n.setTextColor(Ui.TEXT);
        n.setHintTextColor(Ui.MUTED);
        final EditText pr = new EditText(a);
        pr.setHint("What it should do, e.g. Turn this recipe into ingredients and numbered steps");
        pr.setMinLines(3);
        pr.setTextColor(Ui.TEXT);
        pr.setHintTextColor(Ui.MUTED);
        if (found != null) { n.setText(found.optString("name")); pr.setText(found.optString("prompt")); }
        f.addView(n);
        f.addView(pr);
        android.app.AlertDialog.Builder b = a.panels.dialog().setTitle(found == null ? "New skill" : "Edit skill").setView(f)
                .setPositiveButton("Save", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        String nm = n.getText().toString().trim(), p2 = pr.getText().toString().trim();
                        if (nm.isEmpty() || p2.isEmpty()) return;
                        JSONArray out = new JSONArray();
                        for (int i = 0; i < arr.length(); i++) if (i != at) out.put(arr.optJSONObject(i));
                        try { out.put(new JSONObject().put("name", nm).put("prompt", p2)); } catch (Exception ignored) {}
                        saveCustom(out);
                        refreshAfterSkills();
                    }
                }).setNegativeButton("Cancel", null);
        if (found != null) b.setNeutralButton("Delete", new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                JSONArray out = new JSONArray();
                for (int i = 0; i < arr.length(); i++) if (i != at) out.put(arr.optJSONObject(i));
                saveCustom(out);
                refreshAfterSkills();
            }
        });
        b.show();
    }

    private View settingsView;

    private void refreshAfterSkills() {
        if (settingsView != null && settingsView.getParent() != null) { reopenSettings(); return; }
        if (isOpen()) build();
    }

    // ------------------------------------------------------------------ writing help (selected text)

    static final String READ_SELECTION = "(function(){try{var e=document.activeElement,r={ed:false,t:''};"
            + "if(e&&(e.tagName=='TEXTAREA'||(e.tagName=='INPUT'&&/^(text|search|email|url|)$/i.test(e.type||'')))&&e.selectionEnd>e.selectionStart){"
            + "window.__ternSel={el:e,s:e.selectionStart,e:e.selectionEnd};r.ed=true;r.t=e.value.substring(e.selectionStart,e.selectionEnd);}"
            + "else{var s=getSelection();r.t=s?s.toString():'';"
            + "if(e&&e.isContentEditable&&s&&s.rangeCount){window.__ternSel={el:e,range:s.getRangeAt(0).cloneRange()};r.ed=true;}}"
            + "return JSON.stringify(r)}catch(x){return '{}'}})()";

    /** "Ask Tern" or "Rewrite" from the text selection menu. */
    void fromSelection(final WebView w, final boolean rewrite) {
        w.evaluateJavascript(READ_SELECTION, new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                String sel = "";
                boolean editable = false;
                try {
                    JSONObject o = new JSONObject(new JSONArray("[" + v + "]").getString(0));
                    sel = o.optString("t").trim();
                    editable = o.optBoolean("ed");
                } catch (Exception ignored) {}
                if (sel.isEmpty()) { a.toast("Select some text first"); return; }
                if (sel.length() > 8000) sel = sel.substring(0, 8000);
                chat = chatFor(a.currentTab());
                chat.quote = sel;
                chat.replaceable = rewrite;
                chat.source = editable ? w : null;
                build();
                if (rewrite) ask("Rewrite the selected text so it's clear, natural and correct. Keep my meaning, tone and language. Reply with only the rewritten text.", "✍️ Rewrite");
            }
        });
    }

    private void replaceSelection(String text) {
        final WebView w = chat.source;
        if (w == null) return;
        String js = "(function(x){var q=window.__ternSel;if(!q)return 0;try{if(q.range){q.el.focus();var s=getSelection();s.removeAllRanges();s.addRange(q.range);"
                + "document.execCommand('insertText',false,x);}else{var e=q.el;e.focus();e.setRangeText(x,q.s,q.e,'end');"
                + "e.dispatchEvent(new Event('input',{bubbles:true}));}window.__ternSel=null;return 1}catch(err){return 0}})(" + JSONObject.quote(text) + ")";
        w.evaluateJavascript(js, new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if ("1".equals(v)) { chat.source = null; chat.replaceable = false; chat.quote = null; close(); a.panels.flash("Replaced"); }
                else { a.copy(text0(v)); a.toast("Couldn't put it back in the box, so it's copied instead"); }
            }
            private String text0(String ignored) { return plainLast(); }
        });
    }

    private android.speech.tts.TextToSpeech tts;

    private void speak(final String text) {
        if (tts != null) { tts.stop(); tts.shutdown(); tts = null; return; }   // second tap stops
        tts = new android.speech.tts.TextToSpeech(a, new android.speech.tts.TextToSpeech.OnInitListener() {
            public void onInit(int st) {
                if (st != android.speech.tts.TextToSpeech.SUCCESS || tts == null) { a.toast("Read aloud isn't available"); return; }
                tts.setLanguage(Locale.getDefault());
                tts.speak(text.length() > 3900 ? text.substring(0, 3900) : text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "answer");
            }
        });
    }

    private String plainLast() {
        for (int i = chat.shown.size() - 1; i >= 0; i--) if ("assistant".equals(chat.shown.get(i)[0])) return plain(chat.shown.get(i)[1]);
        return "";
    }

    // ------------------------------------------------------------------ settings

    void settingsPage() {
        LinearLayout c = Ui.col(a);
        final Panels pn = a.panels;
        c.addView(pn.section("Service"));
        c.addView(pn.segRow("Use", pn.segmented(PROVIDER_NAMES, provider(), new Panels.ChoiceHandler() {
            public void pick(int w) { p().edit().putString("provider", PROVIDERS[w]).apply(); reopenSettings(); }
        })));
        String k = key();
        c.addView(pn.valueRow("API key", k.isEmpty() ? "Add" : "••••" + k.substring(Math.max(0, k.length() - 4)), new Runnable() {
            public void run() { askKey(new Runnable() { public void run() { reopenSettings(); } }); }
        }));
        c.addView(pn.valueRow("Model", model(), new Runnable() {
            public void run() {
                pn.prompt("Model", model(), DEFAULT_MODELS[provider()], new Panels.TextHandler() {
                    public void done(String text) { p().edit().putString("model_" + PROVIDERS[provider()], text.trim()).apply(); reopenSettings(); }
                });
            }
        }));
        c.addView(pn.valueRow("Get a " + PROVIDER_NAMES[provider()] + " key", provider() == 0 ? "Free" : null, new Runnable() {
            public void run() { a.removeOverlay(settingsView); a.openTab(KEY_PAGES[provider()], false); }
        }));
        c.addView(pn.section("What it can see"));
        c.addView(pn.switchRow("Use my recent history", "Sends the titles of the last 25 pages you visited, so answers can build on what you've been reading. Never in private Spaces",
                useHistory(), new Panels.Toggled() { public void set(boolean on) { p().edit().putBoolean("history", on).apply(); } }));
        c.addView(pn.switchRow("Writing help when you select text", "Adds Ask Tern and Rewrite to the menu that appears when you select text",
                writingHelp(), new Panels.Toggled() { public void set(boolean on) { p().edit().putBoolean("writing", on).apply(); } }));
        c.addView(pn.section("Your skills"));
        JSONArray cs = custom();
        for (int i = 0; i < cs.length(); i++) {
            final String nm = cs.optJSONObject(i).optString("name");
            c.addView(pn.valueRow(nm, null, new Runnable() { public void run() { editSkill(nm); } }));
        }
        c.addView(pn.valueRow("New skill", null, new Runnable() { public void run() { editSkill(null); } }));
        c.addView(pn.section("Privacy"));
        TextView note = Ui.text(a, "Nothing is sent until you ask something. Then your question, the text of the tabs you included and anything you selected go to "
                + PROVIDER_NAMES[provider()] + " using your key. Your key and your skills stay on this phone.", 13.5f, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(12), 0, Ui.dp(12));
        c.addView(note);
        if (!k.isEmpty()) c.addView(pn.valueRow("Remove key", null, new Runnable() {
            public void run() { p().edit().remove("key_" + PROVIDERS[provider()]).apply(); reopenSettings(); }
        }));
        settingsView = pn.page("Assistant", c, null);
    }

    private void reopenSettings() {
        if (settingsView != null) a.removeOverlayNow(settingsView);
        a.panels.quietPage = true;
        settingsPage();
        a.panels.quietPage = false;
    }

    /** Settings closed (or rebuilt) with the chat underneath: bring the chat up to date. */
    void overlayClosed(View v) {
        if (v == settingsView && isOpen()) {
            a.ui.post(new Runnable() { public void run() { if (isOpen()) build(false); } });
        }
    }

    // ------------------------------------------------------------------ light Markdown

    private static final Pattern INLINE = Pattern.compile("\\*\\*(.+?)\\*\\*|`([^`]+)`|\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)|(?<![\\w*])\\*([^*\\n]+)\\*(?!\\w)");
    private static final Pattern BARE_URL = Pattern.compile("https?://[^\\s)\\]>\"']+");

    CharSequence md(String s) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        String[] lines = s.replace("\r", "").split("\n", -1);
        boolean code = false;
        for (int li = 0; li < lines.length; li++) {
            String line = lines[li];
            if (line.trim().startsWith("```")) { code = !code; continue; }
            int start = b.length();
            if (code) {
                b.append(line);
                b.setSpan(new TypefaceSpan("monospace"), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new BackgroundColorSpan(Ui.alpha(Ui.FG, 0.06f)), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.matches("^\\s*\\|?\\s*:?-{3,}.*")) {
                continue; // table divider row
            } else if (line.trim().startsWith("|")) {
                String cells = line.trim().replaceAll("^\\||\\|$", "").replaceAll("\\s*\\|\\s*", "  │  ").trim();
                inline(b, cells);
                b.setSpan(new RelativeSizeSpan(0.92f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.matches("^#{1,6}\\s+.*")) {
                inline(b, line.replaceFirst("^#{1,6}\\s+", ""));
                b.setSpan(new StyleSpan(Typeface.BOLD), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new RelativeSizeSpan(1.08f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.matches("^\\s*[-*•]\\s+.*")) {
                int indent = line.indexOf(line.trim());
                b.append("•  ");
                inline(b, line.trim().substring(1).trim());
                b.setSpan(new LeadingMarginSpan.Standard(Ui.dp(4 + indent * 6), Ui.dp(18 + indent * 6)), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.matches("^\\s*\\d+[.)]\\s+.*")) {
                String t = line.trim();
                int dot = t.indexOf(t.matches("^\\d+\\..*") ? '.' : ')');
                b.append(t.substring(0, dot + 1)).append("  ");
                b.setSpan(new ForegroundColorSpan(a.accent()), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                inline(b, t.substring(dot + 1).trim());
                b.setSpan(new LeadingMarginSpan.Standard(Ui.dp(4), Ui.dp(22)), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.startsWith(">")) {
                inline(b, line.replaceFirst("^>\\s?", ""));
                b.setSpan(new ForegroundColorSpan(Ui.TEXT2), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new LeadingMarginSpan.Standard(Ui.dp(12)), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                inline(b, line);
            }
            if (li < lines.length - 1) b.append('\n');
        }
        // trim trailing newlines
        while (b.length() > 0 && b.charAt(b.length() - 1) == '\n') b.delete(b.length() - 1, b.length());
        // bare links open in Tern
        Matcher m = BARE_URL.matcher(b);
        List<int[]> spans = new ArrayList<>();
        while (m.find()) spans.add(new int[]{m.start(), m.end()});
        for (int[] r : spans) {
            if (b.getSpans(r[0], r[1], ClickableSpan.class).length > 0) continue;
            String u = b.subSequence(r[0], r[1]).toString().replaceAll("[.,;:]+$", "");
            b.setSpan(link(u), r[0], r[0] + u.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return b;
    }

    private void inline(SpannableStringBuilder b, String s) {
        Matcher m = INLINE.matcher(s);
        int last = 0;
        while (m.find()) {
            b.append(s, last, m.start());
            int st = b.length();
            if (m.group(1) != null) { b.append(m.group(1)); b.setSpan(new StyleSpan(Typeface.BOLD), st, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
            else if (m.group(2) != null) {
                b.append(m.group(2));
                b.setSpan(new TypefaceSpan("monospace"), st, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new BackgroundColorSpan(Ui.alpha(Ui.FG, 0.07f)), st, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(3) != null) { b.append(m.group(3)); b.setSpan(link(m.group(4)), st, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
            else if (m.group(5) != null) { b.append(m.group(5)); b.setSpan(new StyleSpan(Typeface.ITALIC), st, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
            last = m.end();
        }
        b.append(s, last, s.length());
    }

    private ClickableSpan link(final String url) {
        return new URLSpan(url) {
            @Override
            public void onClick(View v) { close(); a.openTab(url, false); }
        };
    }

    /** The answer without Markdown symbols, for copying, sharing and putting back into a text box. */
    static String plain(String s) {
        return s.replaceAll("(?m)^#{1,6}\\s+", "").replaceAll("\\*\\*(.+?)\\*\\*", "$1").replaceAll("`([^`]+)`", "$1")
                .replaceAll("(?m)^```.*$\\n?", "").replaceAll("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)", "$1 ($2)").trim();
    }
}
