package com.github.akabilih.ncupload.config;

import com.github.akabilih.ncupload.json.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Everything the user configures (0.3.0): Nextcloud servers, accounts on them, and rules that say which photos go
 * where. Kept as JSON in the app's private storage (never on the card, it holds app passwords).
 * <p>
 * A rule matches a file when the rule is enabled, the file's capture day (camera local time, "yyyy-MM-dd") is
 * within {@code dateFrom..dateTo} (inclusive; an empty end is open) and its kind is included. The first matching
 * rule wins. The remote folder is a template such as {@code /Fotos/{yyyy}/{yyyy-MM-dd}}.
 * <p>
 * Text for the screen or the log never contains an app password: use {@link #describe()}.
 * <p>
 * Who uses the camera (0.7.3): an account IS the person. Servers are shared; every account owns its rules (a rule
 * uploads to its own account) and only the rules of the active account are used. {@link #profiles} is a view of the
 * switched-on accounts kept for the camera's picker and the phone page ({@link #normalizeProfiles}).
 */
public final class AppConfig {
    public static final int VERSION = 2;
    public static final String[] KINDS = {"JPG", "ARW", "VIDEO"};
    /** Tokens a folder template may use. */
    public static final String[] TOKENS = {"{yyyy}", "{yy}", "{MM}", "{dd}", "{yyyy-MM-dd}", "{kind}"};

    public static final class Server {
        public String id;
        public String name;
        /** "https://host[:port][/base]" */
        public String url;

        public Server(String id, String name, String url) {
            this.id = id;
            this.name = name;
            this.url = url;
        }
    }

    public static final class Account {
        public String id;
        public String serverId;
        public String user;
        /** Shown name ("Biel"); empty = the user name. */
        public String name = "";
        /**
         * Off (0.8.4, Biel): not offered on the camera and its rules do not run, but the account, its password and
         * its rules are kept, to switch it on again later from the phone.
         */
        public boolean enabled = true;
        /**
         * Stored form of the app password: {@code "v1:..."} sealed with the config's {@link SecretBox}, or plain
         * text until the next save (fresh from the web UI).
         * Write-only for the user: shown as set / not set, never as text. Use {@link AppConfig#connection}.
         */
        public String appPassword;

        public Account(String id, String serverId, String user, String appPassword) {
            this.id = id;
            this.serverId = serverId;
            this.user = user;
            this.appPassword = appPassword;
        }

        public String displayName() {
            return name == null || name.length() == 0 ? user : name;
        }
    }

    public static final class Rule {
        public String id;
        public String name;
        public boolean enabled = true;
        /** "yyyy-MM-dd" or "" (no start). */
        public String dateFrom;
        /** "yyyy-MM-dd" inclusive, or "" (open: photos taken later keep matching). */
        public String dateTo;
        /** Subset of {@link #KINDS}. */
        public Set<String> kinds = new LinkedHashSet<String>();
        public String accountId;
        public String folderTemplate;
        /** The account this rule belongs to: always {@link #accountId} since 0.7.3 (see {@link #normalizeProfiles}). */
        public String profileId = "";

        public Rule(String id, String name, String dateFrom, String dateTo, String accountId, String folderTemplate, String... kinds) {
            this.id = id;
            this.name = name;
            this.dateFrom = dateFrom == null ? "" : dateFrom;
            this.dateTo = dateTo == null ? "" : dateTo;
            this.accountId = accountId;
            this.folderTemplate = folderTemplate;
            Collections.addAll(this.kinds, kinds.length == 0 ? KINDS : kinds);
        }

        /** Does this rule take a file of {@code kind} captured on {@code day} ("yyyy-MM-dd")? */
        public boolean matches(String day, String kind) {
            if (!enabled || day == null || !kinds.contains(kind))
                return false;
            if (dateFrom.length() > 0 && day.compareTo(dateFrom) < 0)
                return false;
            return dateTo.length() == 0 || day.compareTo(dateTo) <= 0;
        }

        /** "2026-12-05 .. open" */
        public String range() {
            return (dateFrom.length() == 0 ? "start" : dateFrom) + " .. " + (dateTo.length() == 0 ? "open" : dateTo);
        }
    }

    public static final class Profile {
        public String id;
        public String name;

        public Profile(String id, String name) {
            this.id = id;
            this.name = name == null ? "" : name;
        }
    }

    public final List<Server> servers = new ArrayList<Server>();
    public final List<Account> accounts = new ArrayList<Account>();
    /** Every rule of every profile, in order; see {@link #activeRules()}. */
    public final List<Rule> rules = new ArrayList<Rule>();
    /** One per account, same id, named as the account is shown: derived, never edited on its own. */
    public final List<Profile> profiles = new ArrayList<Profile>();
    /** Id of the account in use on the camera (device option "activeProfile", saved with the settings). */
    public String activeProfile = "";
    // Device options (config.json "device"; not in the web UI yet: experiments behind flags)
    /** TLS policy: "auto" (platform TLS 1.2, BouncyCastle as fallback, since 0.8.0), "chacha", "aesgcm" or "native". */
    public String tlsMode = "auto";
    /** Upload order: "date" (the card's order) or "jpgFirst" (JPG, then ARW, then video). See UploadPlan.ordered. */
    public String uploadOrder = ORDER_DATE;
    /** Files sent at the same time, 1 or 2 (0.8.1): two hide Nextcloud's wait after each file. */
    public int parallel = 2;
    public static final String ORDER_DATE = "date", ORDER_JPG_FIRST = "jpgFirst";
    /** Dim the screen after this many seconds without a key press during an upload; 0 = never. */
    public int dimAfterSeconds = 20;
    /**
     * Switch the display output off (Sony DisplayManager, as the TimeLapse app does) instead of only dimming. Off by
     * default since 0.7.5: on the RX100 V the Wi-Fi dropped some 10-25 s after it (Biel's log, three uploads). Stored
     * as device.screenOff.
     */
    public boolean panelOff = false;

    /** Seals app passwords on save and opens them in {@link #connection}; null = plain text (tests only). */
    public SecretBox box;

    // --- lookups -------------------------------------------------------------------------------

    public Server server(String id) {
        for (Server s : servers)
            if (s.id.equals(id))
                return s;
        return null;
    }

    public Account account(String id) {
        for (Account a : accounts)
            if (a.id.equals(id))
                return a;
        return null;
    }

    public Rule rule(String id) {
        for (Rule r : rules)
            if (r.id.equals(id))
                return r;
        return null;
    }

    public Profile profile(String id) {
        for (Profile p : profiles)
            if (p.id.equals(id))
                return p;
        return null;
    }

    /** The profile in use: the saved one, else the first; null only if there are no profiles. */
    public Profile activeProfile() {
        Profile p = profile(activeProfile);
        return p != null || profiles.isEmpty() ? p : profiles.get(0);
    }

    /**
     * Does rule {@code r} belong to profile {@code p}? A rule of a switched-off account belongs to none; another rule
     * without a known profile belongs to the first one.
     */
    public boolean inProfile(Rule r, Profile p) {
        Account owner = account(r.accountId);
        if (owner != null && !owner.enabled)
            return false;
        if (p == null)
            return true;
        if (profile(r.profileId) == null)
            return !profiles.isEmpty() && profiles.get(0) == p;
        return r.profileId.equals(p.id);
    }

    /** The rules of profile {@code p}, in order. */
    public List<Rule> rulesOf(Profile p) {
        List<Rule> out = new ArrayList<Rule>();
        for (Rule r : rules)
            if (inProfile(r, p))
                out.add(r);
        return out;
    }

    /** The rules of the active profile, in order: the only ones the planner uses (none if every account is off). */
    public List<Rule> activeRules() {
        return noAccountEnabled() ? new ArrayList<Rule>() : rulesOf(activeProfile());
    }

    /** True if there are accounts but every one is switched off (0.8.4). */
    public boolean noAccountEnabled() {
        for (Account a : accounts)
            if (a.enabled)
                return false;
        return !accounts.isEmpty();
    }

    /**
     * The name shown for a profile: its own, else the first account's shown name, else "" (the screen shows a
     * translated default). A profile made before any account keeps an empty name, so it takes the account's name later.
     */
    public String profileName(Profile p) {
        if (p == null)
            return "";
        if (p.name.trim().length() > 0)
            return p.name.trim();
        return accounts.isEmpty() ? "" : accounts.get(0).displayName();
    }

    /**
     * Profiles are the accounts: one per switched-on account, same id and shown name; every rule belongs to the
     * account it uploads to. The active profile stays if it is still offered, else the first one. Safe to call again.
     */
    public void normalizeProfiles() {
        for (Rule r : rules)
            r.profileId = r.accountId;
        profiles.clear();
        for (Account a : accounts)
            if (a.enabled) // a switched-off account is not offered (0.8.4)
                profiles.add(new Profile(a.id, a.displayName()));
        activeProfile = profile(activeProfile) != null ? activeProfile : profiles.isEmpty() ? "" : profiles.get(0).id;
    }

    /** The first enabled rule of the active profile that takes this file, or null. */
    public Rule ruleFor(String day, String kind) {
        for (Rule r : activeRules())
            if (r.matches(day, kind))
                return r;
        return null;
    }

    /** A fresh id such as "r3". */
    public String newId(String prefix) {
        int n = 1;
        while (server(prefix + n) != null || account(prefix + n) != null || rule(prefix + n) != null
                || profile(prefix + n) != null)
            n++;
        return prefix + n;
    }

    /** The account's connection settings, or null if the account or its server is missing. */
    public SyncConfig connection(String accountId) {
        Account a = account(accountId);
        Server s = a == null ? null : server(a.serverId);
        if (s == null)
            return null;
        String pass;
        try {
            pass = password(a);
        } catch (IOException e) {
            pass = "";
        }
        return new SyncConfig(s.url, a.user, pass, "", "");
    }

    /** The account's app password in clear, only in memory, only when connecting. */
    public String password(Account a) throws IOException {
        String p = a.appPassword == null ? "" : a.appPassword;
        if (p.startsWith(SecretBox.PREFIX)) {
            if (box == null)
                throw new IOException("no key to open the stored app password");
            return box.decrypt(p);
        }
        return p;
    }

    /**
     * The stored app password of {@code accountId}, but only if {@code url} and {@code user} are still the ones it
     * was saved for: a password is never sent to a server it was not typed for. Null otherwise (or unreadable).
     */
    public String storedPasswordFor(String accountId, String url, String user) {
        Account a = account(accountId);
        Server s = a == null ? null : server(a.serverId);
        if (s == null || a.appPassword == null || a.appPassword.length() == 0 || user == null || url == null)
            return null;
        if (!a.user.equals(user.trim()) || !SyncConfig.normalizeUrl(s.url).equalsIgnoreCase(SyncConfig.normalizeUrl(url)))
            return null;
        try {
            return password(a);
        } catch (IOException e) {
            return null;
        }
    }

    /** Sets a new app password (sealed right away when there is a key). */
    public void setPassword(Account a, String plain) {
        a.appPassword = box != null && plain.length() > 0 ? box.encrypt(plain) : plain;
    }

    /** True if some app password is still stored as plain text. */
    public boolean hasPlainPasswords() {
        for (Account a : accounts)
            if (a.appPassword != null && a.appPassword.length() > 0 && !a.appPassword.startsWith(SecretBox.PREFIX))
                return true;
        return false;
    }

    /** Ledger key for an account: "user@host[:port]" (same as 0.2.0, so its ledger still counts). */
    public String accountKey(String accountId) {
        SyncConfig c = connection(accountId);
        return c == null ? accountId : c.account();
    }

    // --- templates -----------------------------------------------------------------------------

    /**
     * Expands a folder template for a file captured on {@code day} ("yyyy-MM-dd"): "/Fotos/{yyyy}/{yyyy-MM-dd}" ->
     * "Fotos/2026/2026-12-05" (no slashes at the ends).
     */
    public static String expand(String template, String day, String kind) {
        String y = day.substring(0, 4), m = day.substring(5, 7), d = day.substring(8, 10);
        String s = template.replace("{yyyy-MM-dd}", day).replace("{yyyy}", y).replace("{yy}", y.substring(2))
                .replace("{MM}", m).replace("{dd}", d).replace("{kind}", kind.toLowerCase(Locale.US));
        StringBuilder b = new StringBuilder();
        for (String part : s.split("/")) {
            String p = part.trim();
            if (p.length() == 0)
                continue;
            if (b.length() > 0)
                b.append('/');
            b.append(p);
        }
        return b.toString();
    }

    /** Null if the template is usable, else why not. */
    public static String templateProblem(String template) {
        if (template == null || template.replace("/", "").trim().length() == 0)
            return "the folder is empty";
        String rest = template;
        for (String t : TOKENS)
            rest = rest.replace(t, "");
        if (rest.contains("{") || rest.contains("}"))
            return "unknown {token} in the folder (allowed: " + join(TOKENS) + ")";
        for (String part : template.split("/"))
            if (part.trim().equals("..") || part.trim().equals("."))
                return "the folder cannot contain . or ..";
        for (char c : rest.toCharArray())
            if (c < 32 || "\\:*?\"<>|".indexOf(c) >= 0)
                return "the folder contains a character Nextcloud does not accept: " + (c < 32 ? "control" : String.valueOf(c));
        return null;
    }

    // --- checks ---------------------------------------------------------------------------------

    /** Every problem that stops an upload; empty when all is fine. No secrets in the text. */
    public List<String> problems() {
        List<String> p = new ArrayList<String>();
        if (servers.isEmpty())
            p.add("no server configured");
        if (accounts.isEmpty())
            p.add("no account configured");
        else if (noAccountEnabled())
            p.add("no account enabled");
        List<Rule> active = activeRules();
        if (active.isEmpty() && !noAccountEnabled())
            p.add(accounts.size() > 1 ? "account " + profileName(activeProfile()) + " has no rule" : "no rule configured");
        for (Server s : servers) {
            String q = new SyncConfig(s.url, "u", "p", "f", "").problem();
            if (q != null)
                p.add("server " + s.name + ": " + q);
        }
        for (Account a : accounts) {
            if (!a.enabled)
                continue; // switched off: its problems do not stop the others
            if (server(a.serverId) == null)
                p.add("account " + a.user + ": its server is missing");
            if (a.user == null || a.user.length() == 0)
                p.add("account " + a.id + ": user is empty");
            if (a.appPassword == null || a.appPassword.length() == 0)
                p.add("account " + a.user + ": app password not set");
            else
                try {
                    password(a);
                } catch (IOException e) {
                    p.add("account " + a.user + ": the stored app password cannot be read (" + e.getMessage() + "): enter it again");
                }
        }
        for (Rule r : active) {
            if (!r.enabled)
                continue;
            if (account(r.accountId) == null)
                p.add("rule " + r.name + ": its account is missing");
            String t = templateProblem(r.folderTemplate);
            if (t != null)
                p.add("rule " + r.name + ": " + t);
            if (r.dateFrom.length() > 0 && !isDay(r.dateFrom))
                p.add("rule " + r.name + ": start date must look like 2026-12-05");
            if (r.dateTo.length() > 0 && !isDay(r.dateTo))
                p.add("rule " + r.name + ": end date must look like 2026-12-05");
            if (r.dateFrom.length() > 0 && r.dateTo.length() > 0 && r.dateFrom.compareTo(r.dateTo) > 0)
                p.add("rule " + r.name + ": start date is after the end date");
            if (r.kinds.isEmpty())
                p.add("rule " + r.name + ": no kind of file selected");
        }
        return p;
    }

    /** Lines for the screen and the log; passwords only as "set" / "NOT set". */
    public List<String> describe() {
        List<String> out = new ArrayList<String>();
        for (Server s : servers)
            out.add("server " + s.id + " \"" + s.name + "\": " + s.url);
        for (Account a : accounts)
            out.add("account " + a.id + ": " + a.user + " on " + a.serverId + ", app password "
                    + (a.appPassword == null || a.appPassword.length() == 0 ? "NOT set" : "set")
                    + (a.enabled ? "" : " (switched off)"));
        for (Profile pr : profiles)
            out.add("profile " + pr.id + " \"" + profileName(pr) + "\"" + (pr == activeProfile() ? " (active)" : ""));
        for (Rule r : rules)
            out.add("rule " + r.id + " \"" + r.name + "\"" + (r.enabled ? "" : " (off)") + ": " + r.range() + ", "
                    + join(r.kinds.toArray(new String[0])) + " -> " + r.accountId + ":" + r.folderTemplate);
        return out;
    }

    static boolean isDay(String s) {
        return s.matches("\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])");
    }

    // --- JSON -------------------------------------------------------------------------------------

    /** The private config.json; app passwords are sealed first when there is a key. */
    public String toJson() {
        if (box != null)
            for (Account a : accounts)
                if (a.appPassword != null && a.appPassword.length() > 0 && !a.appPassword.startsWith(SecretBox.PREFIX))
                    a.appPassword = box.encrypt(a.appPassword);
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("version", (long) VERSION);
        List<Object> ss = new ArrayList<Object>();
        for (Server s : servers) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", s.id);
            m.put("name", s.name);
            m.put("url", s.url);
            ss.add(m);
        }
        root.put("servers", ss);
        List<Object> as = new ArrayList<Object>();
        for (Account a : accounts) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", a.id);
            m.put("serverId", a.serverId);
            m.put("user", a.user);
            if (a.name != null && a.name.length() > 0)
                m.put("name", a.name);
            if (!a.enabled)
                m.put("enabled", false);
            m.put("apppass", a.appPassword);
            as.add(m);
        }
        root.put("accounts", as);
        List<Object> rs = new ArrayList<Object>();
        for (Rule r : rules)
            rs.add(ruleToMap(r));
        root.put("rules", rs);
        Map<String, Object> dev = new LinkedHashMap<String, Object>();
        dev.put("tlsMode", tlsMode);
        dev.put("uploadOrder", uploadOrder);
        dev.put("parallel", (long) parallel);
        dev.put("dimAfterSeconds", (long) dimAfterSeconds);
        dev.put("screenOff", panelOff);
        dev.put("activeProfile", activeProfile);
        root.put("device", dev);
        return Json.write(root) + "\n";
    }

    /** For the phone page: the shown names ("" = not named yet and no account). */
    public List<Object> profilesToList() {
        List<Object> ps = new ArrayList<Object>();
        for (Profile p : profiles) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", p.id);
            m.put("name", profileName(p));
            ps.add(m);
        }
        return ps;
    }

    public static Map<String, Object> ruleToMap(Rule r) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", r.id);
        m.put("name", r.name);
        m.put("enabled", r.enabled);
        m.put("dateFrom", r.dateFrom);
        m.put("dateTo", r.dateTo);
        m.put("kinds", new ArrayList<Object>(r.kinds));
        m.put("accountId", r.accountId);
        m.put("folder", r.folderTemplate);
        m.put("profileId", r.profileId);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static Rule ruleFromMap(Map<String, Object> m) {
        Rule r = new Rule(str(m, "id"), str(m, "name"), str(m, "dateFrom"), str(m, "dateTo"), str(m, "accountId"),
                str(m, "folder"));
        r.kinds.clear();
        Object k = m.get("kinds");
        if (k instanceof List)
            for (Object o : (List<Object>) k) {
                String kind = String.valueOf(o).toUpperCase(Locale.US);
                for (String known : KINDS)
                    if (known.equals(kind))
                        r.kinds.add(kind);
            }
        r.enabled = !Boolean.FALSE.equals(m.get("enabled"));
        r.profileId = str(m, "profileId").trim();
        return r;
    }

    /** Reads the settings as this version writes them; unknown keys are ignored (no older formats: 0.8.4). */
    @SuppressWarnings("unchecked")
    public static AppConfig fromJson(String text) {
        Object o = Json.parse(text);
        if (!(o instanceof Map))
            throw new IllegalArgumentException("settings are not a JSON object");
        Map<String, Object> root = (Map<String, Object>) o;
        AppConfig c = new AppConfig();
        for (Map<String, Object> m : list(root, "servers"))
            c.servers.add(new Server(str(m, "id"), str(m, "name"), str(m, "url")));
        for (Map<String, Object> m : list(root, "accounts")) {
            Account a = new Account(str(m, "id"), str(m, "serverId"), str(m, "user"), str(m, "apppass"));
            a.name = str(m, "name");
            a.enabled = !Boolean.FALSE.equals(m.get("enabled"));
            c.accounts.add(a);
        }
        for (Map<String, Object> m : list(root, "rules"))
            c.rules.add(ruleFromMap(m));
        Object dev = root.get("device");
        if (dev instanceof Map)
            c.copyDevice((Map<String, Object>) dev);
        c.normalizeProfiles();
        return c;
    }

    void copyDevice(Map<String, Object> d) {
        String t = str(d, "tlsMode");
        if (t.equals("auto") || t.equals("chacha") || t.equals("aesgcm") || t.equals("native"))
            tlsMode = t;
        uploadOrder = ORDER_JPG_FIRST.equals(str(d, "uploadOrder")) ? ORDER_JPG_FIRST : ORDER_DATE;
        if (d.get("parallel") instanceof Number)
            parallel = Math.max(1, Math.min(2, ((Number) d.get("parallel")).intValue()));
        if (d.get("dimAfterSeconds") instanceof Number)
            dimAfterSeconds = Math.max(0, ((Number) d.get("dimAfterSeconds")).intValue());
        panelOff = Boolean.TRUE.equals(d.get("screenOff")); // default off
        activeProfile = str(d, "activeProfile").trim();
    }

    /** Copies the device options (they are not edited from the web UI). */
    public void copyDeviceFrom(AppConfig o) {
        tlsMode = o.tlsMode;
        uploadOrder = o.uploadOrder;
        parallel = o.parallel;
        dimAfterSeconds = o.dimAfterSeconds;
        panelOff = o.panelOff;
        activeProfile = o.activeProfile;
    }

    /** What a fresh install starts with: nothing configured. */
    public static AppConfig empty() {
        return new AppConfig();
    }

    // --- helpers ----------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> m, String k) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        Object v = m.get(k);
        if (v instanceof List)
            for (Object o : (List<Object>) v)
                if (o instanceof Map)
                    out.add((Map<String, Object>) o);
        return out;
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : v.toString();
    }

    static String join(String[] a) {
        StringBuilder b = new StringBuilder();
        for (String s : a) {
            if (b.length() > 0)
                b.append(", ");
            b.append(s);
        }
        return b.toString();
    }
}
