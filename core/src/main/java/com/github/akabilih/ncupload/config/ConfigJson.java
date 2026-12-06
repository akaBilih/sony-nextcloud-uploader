package com.github.akabilih.ncupload.config;

import com.github.akabilih.ncupload.json.Json;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The settings as the phone web UI sees them (GET / PUT /api/config). Same shape as config.json except that app
 * passwords are write-only: GET gives {@code "apppassSet": true|false}; PUT may carry {@code "apppass"}, and an
 * absent or empty one keeps the stored password of the account with that id.
 * <pre>
 * {"version":2,
 *  "servers":[{"id","name","url"}],
 *  "accounts":[{"id","serverId","user","name","apppassSet"}],
 *  "profiles":[{"id","name"}] (one per account, same id: read only), "activeProfile":"a1" (an account),
 *  "rules":[{"id","name","enabled","dateFrom","dateTo","kinds":["JPG","ARW","VIDEO"],"accountId","folder","profileId"}],
 *  "kinds":[...], "tokens":[...], "problems":[...]}
 * </pre>
 * Rules are tried in list order (the first that matches wins), so reordering is a PUT with the new order. Only the
 * rules of the active account are used (a rule belongs to the account it uploads to); it is changed with
 * POST /api/profile/active (an account id), not by a PUT.
 */
public final class ConfigJson {
    private ConfigJson() {
    }

    public static String toPublicJson(AppConfig c) {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("version", (long) AppConfig.VERSION);
        List<Object> ss = new ArrayList<Object>();
        for (AppConfig.Server s : c.servers) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", s.id);
            m.put("name", s.name);
            m.put("url", s.url);
            ss.add(m);
        }
        root.put("servers", ss);
        List<Object> as = new ArrayList<Object>();
        for (AppConfig.Account a : c.accounts) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", a.id);
            m.put("serverId", a.serverId);
            m.put("user", a.user);
            m.put("name", a.displayName());
            m.put("apppassSet", a.appPassword != null && a.appPassword.length() > 0);
            m.put("enabled", a.enabled);
            as.add(m);
        }
        root.put("accounts", as);
        List<Object> rs = new ArrayList<Object>();
        for (AppConfig.Rule r : c.rules)
            rs.add(AppConfig.ruleToMap(r));
        root.put("rules", rs);
        root.put("profiles", c.profilesToList());
        AppConfig.Profile active = c.activeProfile();
        root.put("activeProfile", active == null ? "" : active.id);
        root.put("kinds", new ArrayList<Object>(Arrays.asList((Object[]) AppConfig.KINDS)));
        root.put("tokens", new ArrayList<Object>(Arrays.asList((Object[]) AppConfig.TOKENS)));
        root.put("problems", new ArrayList<Object>(c.problems()));
        return Json.write(root);
    }

    /**
     * Builds the new settings from a PUT body. {@code current} supplies the key and the stored passwords; it is not
     * changed. Missing ids get new ones.
     *
     * @throws IllegalArgumentException with a message for the user when the body cannot be accepted
     */
    @SuppressWarnings("unchecked")
    /**
     * What a save from the phone changed, one line each, for the log: "account added: sam on s1 [a2]", "rule changed:
     * Todo [r1]", "account added: sam on s1 [a2]"... Names and ids only: a new password is "password changed".
     */
    public static List<String> changes(AppConfig before, AppConfig after) {
        List<String> out = new ArrayList<String>();
        if (before == null)
            before = new AppConfig();
        for (AppConfig.Server s : after.servers) {
            AppConfig.Server o = before.server(s.id);
            if (o == null)
                out.add("server added: " + s.name + " " + s.url + " [" + s.id + "]");
            else if (!o.url.equals(s.url) || !o.name.equals(s.name))
                out.add("server changed: " + s.name + " " + s.url + " [" + s.id + "]");
        }
        for (AppConfig.Server s : before.servers)
            if (after.server(s.id) == null)
                out.add("server deleted: " + s.name + " [" + s.id + "]");
        for (AppConfig.Account a : after.accounts) {
            AppConfig.Account o = before.account(a.id);
            if (o == null) {
                out.add("account added: " + a.user + " on " + a.serverId + " [" + a.id + "]");
            } else {
                List<String> what = new ArrayList<String>();
                if (!o.user.equals(a.user) || !o.serverId.equals(a.serverId))
                    what.add("user/server");
                if (!o.displayName().equals(a.displayName()))
                    what.add("name");
                if (!String.valueOf(o.appPassword).equals(String.valueOf(a.appPassword)))
                    what.add("password");
                if (!what.isEmpty())
                    out.add("account changed (" + join(what) + "): " + a.user + " [" + a.id + "]");
                if (o.enabled != a.enabled)
                    out.add("account " + (a.enabled ? "enabled" : "disabled") + ": " + a.displayName() + " [" + a.id + "]");
            }
        }
        for (AppConfig.Account a : before.accounts)
            if (after.account(a.id) == null)
                out.add("account deleted: " + a.user + " [" + a.id + "]");
        for (AppConfig.Rule r : after.rules) {
            AppConfig.Rule o = before.rule(r.id);
            if (o == null)
                out.add("rule added: " + r.name + " [" + r.id + "] -> " + r.accountId);
            else if (!AppConfig.ruleToMap(o).equals(AppConfig.ruleToMap(r)))
                out.add("rule changed: " + r.name + " [" + r.id + "]");
        }
        for (AppConfig.Rule r : before.rules)
            if (after.rule(r.id) == null)
                out.add("rule deleted: " + r.name + " [" + r.id + "]");
        if (out.isEmpty())
            out.add("no change (order only)");
        return out;
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l)
            b.append(b.length() > 0 ? ", " : "").append(s);
        return b.toString();
    }

    public static AppConfig apply(AppConfig current, String body) {
        Object o;
        try {
            o = Json.parse(body);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not valid JSON");
        }
        if (!(o instanceof Map))
            throw new IllegalArgumentException("expected a JSON object");
        Map<String, Object> root = (Map<String, Object>) o;
        AppConfig c = new AppConfig();
        c.box = current.box;
        c.copyDeviceFrom(current);

        Set<String> ids = new HashSet<String>();
        Set<String> given = new HashSet<String>();
        for (String k : new String[]{"servers", "accounts", "rules"})
            for (Map<String, Object> m : list(root, k))
                given.add(str(m, "id").trim());
        for (Map<String, Object> m : list(root, "servers")) {
            String url = str(m, "url");
            if (url.length() == 0)
                throw new IllegalArgumentException("a server has no URL");
            url = SyncConfig.normalizeUrl(url);
            if (!url.toLowerCase(Locale.US).startsWith("https://"))
                throw new IllegalArgumentException("server URL must start with https:// (" + url + ")");
            String id = id(m, "s", ids, given);
            String name = str(m, "name");
            c.servers.add(new AppConfig.Server(id, name.length() > 0 ? name : hostOf(url), url));
        }
        for (Map<String, Object> m : list(root, "accounts")) {
            String serverId = str(m, "serverId");
            if (c.server(serverId) == null)
                throw new IllegalArgumentException("account " + str(m, "user") + ": unknown server " + serverId);
            String user = str(m, "user").trim();
            if (user.length() == 0)
                throw new IllegalArgumentException("an account has no user name");
            String id = id(m, "a", ids, given);
            AppConfig.Account a = new AppConfig.Account(id, serverId, user, "");
            a.name = str(m, "name").trim();
            if (a.name.equals(user))
                a.name = "";
            a.enabled = !Boolean.FALSE.equals(m.get("enabled"));
            String pass = str(m, "apppass");
            AppConfig.Account old = current.account(id);
            AppConfig.Server oldServer = old == null ? null : current.server(old.serverId);
            if (pass.length() > 0)
                c.setPassword(a, pass);
            else if (old != null && oldServer != null && old.user.equals(user)
                    && oldServer.url.equalsIgnoreCase(c.server(serverId).url))
                a.appPassword = old.appPassword; // same user on the same URL: keep it (still sealed)
            // else: new URL or user -> the password must be typed again (never sent to a server it was not typed for)
            c.accounts.add(a);
        }
        // "profiles" in the body is ignored: they are the accounts (0.7.3), rebuilt by normalizeProfiles below
        for (Map<String, Object> m : list(root, "rules")) {
            AppConfig.Rule r = AppConfig.ruleFromMap(m);
            if (c.account(r.accountId) == null)
                throw new IllegalArgumentException("rule " + r.name + ": unknown account " + r.accountId);
            r.id = id(m, "r", ids, given);
            if (r.name == null || r.name.trim().length() == 0)
                r.name = "Rule " + (c.rules.size() + 1);
            if (!validDay(r.dateFrom) || !validDay(r.dateTo))
                throw new IllegalArgumentException("rule " + r.name + ": dates must be yyyy-MM-dd or empty");
            if (r.dateFrom.length() > 0 && r.dateTo.length() > 0 && r.dateTo.compareTo(r.dateFrom) < 0)
                throw new IllegalArgumentException("rule " + r.name + ": ends before it starts");
            c.rules.add(r);
        }
        c.normalizeProfiles();
        return c;
    }

    private static String id(Map<String, Object> m, String prefix, Set<String> used, Set<String> given) {
        String id = str(m, "id").trim();
        if (id.length() == 0 || used.contains(id) || !id.matches("[A-Za-z0-9_-]{1,40}")) {
            // New item: an id nobody uses, not even an item later in the body
            int n = 1;
            while (used.contains(prefix + n) || given.contains(prefix + n))
                n++;
            id = prefix + n;
        }
        used.add(id);
        return id;
    }

    static boolean validDay(String d) {
        return d.length() == 0 || d.matches("\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])");
    }

    private static String hostOf(String url) {
        String s = url.substring(url.indexOf("://") + 3);
        int i = s.indexOf('/');
        return i < 0 ? s : s.substring(0, i);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> m, String k) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        Object v = m.get(k);
        if (v instanceof List)
            for (Object x : (List<Object>) v)
                if (x instanceof Map)
                    out.add((Map<String, Object>) x);
        return out;
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : String.valueOf(v);
    }
}
