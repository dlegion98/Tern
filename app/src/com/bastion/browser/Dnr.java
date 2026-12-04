package com.bastion.browser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** chrome.declarativeNetRequest rule engine (block, allow, allowAllRequests, upgradeScheme, redirect). */
final class Dnr {
    static final class Rule {
        int id, priority = 1;
        String ruleset, action, redirectUrl, extensionPath, regexSubstitution, transformScheme;
        String urlFilter, regexFilter, literal, domainType;
        boolean caseSensitive;
        Pattern rx;
        String[] reqDomains, exReqDomains, initDomains, exInitDomains, types, exTypes, methods, exMethods;
        JSONObject json;
    }

    static final class Verdict {
        final String action, target;
        Verdict(String a, String t) { action = a; target = t; }
    }

    private volatile Map<String, List<Rule>> byDomain = new HashMap<>();
    private volatile List<Rule> generic = new ArrayList<>();
    final List<JSONObject> dynamic = new ArrayList<>(), session = new ArrayList<>();
    int ruleCount;

    void build(List<Rule> rules) {
        Map<String, List<Rule>> idx = new HashMap<>();
        List<Rule> gen = new ArrayList<>();
        for (Rule r : rules) {
            List<String> keys = new ArrayList<>();
            if (r.reqDomains != null) for (String d : r.reqDomains) keys.add(d);
            else if (r.urlFilter != null && r.urlFilter.startsWith("||")) {
                String d = r.urlFilter.substring(2);
                int end = d.length();
                for (int i = 0; i < d.length(); i++) {
                    char c = d.charAt(i);
                    if (c == '^' || c == '/' || c == '|' || c == ':' || c == '?' || c == '*') { end = i; break; }
                }
                d = d.substring(0, end).toLowerCase(Locale.ROOT);
                if (d.contains(".") && end == d.length() && !(r.urlFilter.length() > 2 + end && r.urlFilter.charAt(2 + end) == '*')) keys.add(d);
            }
            if (keys.isEmpty()) gen.add(r);
            else for (String k : keys) {
                List<Rule> l = idx.get(k);
                if (l == null) { l = new ArrayList<>(); idx.put(k, l); }
                l.add(r);
            }
        }
        byDomain = idx;
        generic = gen;
        ruleCount = rules.size();
    }

    static Rule parse(JSONObject o, String ruleset) {
        try {
            Rule r = new Rule();
            r.json = o;
            r.ruleset = ruleset;
            r.id = o.optInt("id");
            r.priority = o.optInt("priority", 1);
            JSONObject act = o.getJSONObject("action");
            r.action = act.getString("type");
            JSONObject red = act.optJSONObject("redirect");
            if (red != null) {
                r.redirectUrl = red.optString("url", null);
                r.extensionPath = red.optString("extensionPath", null);
                r.regexSubstitution = red.optString("regexSubstitution", null);
                JSONObject tr = red.optJSONObject("transform");
                if (tr != null) r.transformScheme = tr.optString("scheme", null);
            }
            if (!(r.action.equals("block") || r.action.equals("allow") || r.action.equals("allowAllRequests")
                    || r.action.equals("upgradeScheme") || r.action.equals("redirect"))) return null; // modifyHeaders is not supported
            JSONObject c = o.optJSONObject("condition");
            if (c == null) c = new JSONObject();
            r.urlFilter = c.optString("urlFilter", null);
            r.regexFilter = c.optString("regexFilter", null);
            r.caseSensitive = c.optBoolean("isUrlFilterCaseSensitive", false);
            r.domainType = c.optString("domainType", null);
            r.reqDomains = arr(c, "requestDomains", null);
            r.exReqDomains = arr(c, "excludedRequestDomains", null);
            r.initDomains = arr(c, "initiatorDomains", arr(c, "domains", null));
            r.exInitDomains = arr(c, "excludedInitiatorDomains", arr(c, "excludedDomains", null));
            r.types = arr(c, "resourceTypes", null);
            r.exTypes = arr(c, "excludedResourceTypes", null);
            r.methods = arr(c, "requestMethods", null);
            r.exMethods = arr(c, "excludedRequestMethods", null);
            if (r.regexFilter != null) {
                r.rx = Pattern.compile(r.regexFilter, r.caseSensitive ? 0 : Pattern.CASE_INSENSITIVE);
            } else if (r.urlFilter != null) {
                r.literal = longestLiteral(r.urlFilter);
                if (!r.caseSensitive && r.literal != null) r.literal = r.literal.toLowerCase(Locale.ROOT);
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    private static String[] arr(JSONObject c, String key, String[] def) {
        JSONArray a = c.optJSONArray(key);
        if (a == null) return def;
        String[] s = new String[a.length()];
        for (int i = 0; i < s.length; i++) s[i] = a.optString(i).toLowerCase(Locale.ROOT);
        return s;
    }

    private static String longestLiteral(String f) {
        String best = null;
        for (String part : f.split("[\\*\\^\\|]")) if (best == null || part.length() > best.length()) best = part;
        return best == null || best.length() < 3 ? null : best;
    }

    static Pattern compileFilter(String f, boolean caseSensitive) {
        StringBuilder rx = new StringBuilder();
        String s = f;
        if (s.startsWith("||")) { rx.append("^[a-z][a-z0-9+.-]*://(?:[^/?#]*\\.)?"); s = s.substring(2); }
        else if (s.startsWith("|")) { rx.append('^'); s = s.substring(1); }
        boolean end = s.endsWith("|");
        if (end) s = s.substring(0, s.length() - 1);
        StringBuilder lit = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '*' || c == '^') {
                if (lit.length() > 0) { rx.append(Pattern.quote(lit.toString())); lit.setLength(0); }
                rx.append(c == '*' ? ".*" : "(?:[^\\w.%-]|$)");
            } else lit.append(c);
        }
        if (lit.length() > 0) rx.append(Pattern.quote(lit.toString()));
        if (end) rx.append('$');
        return Pattern.compile(rx.toString(), caseSensitive ? 0 : Pattern.CASE_INSENSITIVE);
    }

    private static boolean domainIn(String host, String[] list) {
        if (host == null || list == null) return false;
        for (String d : list) if (host.equals(d) || host.endsWith("." + d)) return true;
        return false;
    }

    private static boolean in(String v, String[] list) {
        for (String s : list) if (s.equals(v)) return true;
        return false;
    }

    private static boolean matches(Rule r, String url, String urlLower, String host, String initiator, String type, String method, boolean thirdParty) {
        if (r.types != null) { if (!in(type, r.types)) return false; }
        else if ("main_frame".equals(type)) return false;
        if (r.exTypes != null && in(type, r.exTypes)) return false;
        if (r.methods != null && !in(method, r.methods)) return false;
        if (r.exMethods != null && in(method, r.exMethods)) return false;
        if (r.reqDomains != null && !domainIn(host, r.reqDomains)) return false;
        if (r.exReqDomains != null && domainIn(host, r.exReqDomains)) return false;
        if (r.initDomains != null && !domainIn(initiator, r.initDomains)) return false;
        if (r.exInitDomains != null && domainIn(initiator, r.exInitDomains)) return false;
        if ("thirdParty".equals(r.domainType) && !thirdParty) return false;
        if ("firstParty".equals(r.domainType) && thirdParty) return false;
        if (r.rx == null && r.urlFilter != null) {
            if (r.literal != null && !(r.caseSensitive ? url : urlLower).contains(r.literal)) return false;
            r.rx = compileFilter(r.urlFilter, r.caseSensitive);
        }
        return r.rx == null || r.rx.matcher(url).find();
    }

    private static int rank(String action) {
        switch (action) {
            case "allow": return 5;
            case "allowAllRequests": return 4;
            case "block": return 3;
            case "upgradeScheme": return 2;
            default: return 1;
        }
    }

    Rule match(String url, String host, String initiator, String type, String method, Set<String> disabled) {
        String urlLower = url.toLowerCase(Locale.ROOT);
        boolean thirdParty = initiator != null && !Shield.sameSite(host, initiator);
        Rule best = null;
        Map<String, List<Rule>> idx = byDomain;
        String h = host;
        int guard = 0;
        while (h != null && guard++ < 10) {
            List<Rule> l = idx.get(h);
            if (l != null) for (Rule r : l) best = better(best, r, url, urlLower, host, initiator, type, method, thirdParty, disabled);
            int dot = h.indexOf('.');
            h = dot < 0 ? null : h.substring(dot + 1);
        }
        for (Rule r : generic) best = better(best, r, url, urlLower, host, initiator, type, method, thirdParty, disabled);
        return best;
    }

    private static Rule better(Rule best, Rule r, String url, String urlLower, String host, String initiator, String type, String method, boolean tp, Set<String> disabled) {
        if (best != null && (r.priority < best.priority || (r.priority == best.priority && rank(r.action) <= rank(best.action)))) return best;
        if (disabled != null && disabled.contains(r.ruleset + ":" + r.id)) return best;
        try {
            if (!matches(r, url, urlLower, host, initiator, type, method, tp)) return best;
        } catch (Exception e) {
            return best;
        }
        return r;
    }

    /** Works out the redirect target for a matched redirect rule. */
    static String redirectTarget(Rule r, String url, String extBase) {
        if (r.extensionPath != null) return extBase + r.extensionPath.replaceFirst("^/", "");
        if (r.redirectUrl != null) return r.redirectUrl;
        if (r.regexSubstitution != null && r.rx != null) {
            Matcher m = r.rx.matcher(url);
            if (m.find()) {
                String sub = r.regexSubstitution.replaceAll("\\\\(\\d)", "\\$$1");
                try { return m.replaceFirst(sub); } catch (Exception e) { return null; }
            }
        }
        if (r.transformScheme != null) return r.transformScheme + url.substring(url.indexOf(':'));
        return null;
    }

    static Set<String> set(JSONArray a) {
        Set<String> s = new HashSet<>();
        if (a != null) for (int i = 0; i < a.length(); i++) s.add(a.optString(i));
        return s;
    }
}
