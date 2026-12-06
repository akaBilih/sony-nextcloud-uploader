package com.github.akabilih.ncupload.config;

import java.util.Locale;

/**
 * One server connection: url, user, app password (and the folder/day fields the checks still take). Built in
 * memory from the settings ({@link AppConfig#connection}); never saved on its own. Nothing here ever returns the app
 * password in text meant for the screen or the log: see {@link #summary()}.
 */
public final class SyncConfig {
    public final String url;
    public final String user;
    public final String appPassword;
    public final String folder;
    /** "yyyy-MM-dd", or "" for every day. */
    public final String day;

    public SyncConfig(String url, String user, String appPassword, String folder, String day) {
        this.url = url == null ? "" : url;
        this.user = user == null ? "" : user;
        this.appPassword = appPassword == null ? "" : appPassword;
        this.folder = folder == null ? "" : folder;
        this.day = day == null ? "" : day;
    }

    // --- checks and derived values -------------------------------------------------------------

    /** Null when ready to upload, else what is missing or wrong (no secret in it). */
    public String problem() {
        if (!url.startsWith("https://"))
            return "url must start with https:// (the app password is never sent without TLS)";
        if (host().length() == 0)
            return "url has no server name";
        if (user.length() == 0)
            return "user is empty";
        if (appPassword.length() == 0)
            return "apppass is empty";
        if (folder.replace("/", "").trim().length() == 0)
            return "folder is empty";
        if (day.length() > 0 && !day.matches("\\d{4}-\\d{2}-\\d{2}"))
            return "day must look like 2026-12-05 (or be empty for every day)";
        return null;
    }

    public String host() {
        String rest = afterScheme();
        int end = indexOfAny(rest, ":/");
        return (end < 0 ? rest : rest.substring(0, end)).toLowerCase(Locale.US);
    }

    public int port() {
        String rest = afterScheme();
        int slash = rest.indexOf('/');
        String hostPort = slash < 0 ? rest : rest.substring(0, slash);
        int colon = hostPort.indexOf(':');
        if (colon < 0)
            return 443;
        try {
            return Integer.parseInt(hostPort.substring(colon + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The Host header: "host" or "host:port". */
    public String hostHeader() {
        return port() == 443 ? host() : host() + ":" + port();
    }

    /** Path prefix when Nextcloud is not at the server root, e.g. "/nextcloud"; "" otherwise. */
    public String basePath() {
        String rest = afterScheme();
        int slash = rest.indexOf('/');
        return slash < 0 ? "" : rest.substring(slash);
    }

    /** Ledger account: which server and user a file went to. */
    public String account() {
        return user + "@" + hostHeader();
    }

    /** Upload folder without leading or trailing slashes, e.g. "CameraSync-test". */
    public String folderPath() {
        String f = folder.trim();
        while (f.startsWith("/"))
            f = f.substring(1);
        while (f.endsWith("/"))
            f = f.substring(0, f.length() - 1);
        return f;
    }

    /** For the screen and the log: never the password itself. */
    public String summary() {
        return "url=" + url + ", user=" + (user.length() == 0 ? "(empty)" : user) + ", folder=" + folder
                + ", day=" + (day.length() == 0 ? "(every day)" : day)
                + ", app password " + (appPassword.length() == 0 ? "NOT set" : "set");
    }

    @Override
    public String toString() {
        return summary();
    }

    // --- helpers -------------------------------------------------------------------------------

    /**
     * "drive.example.org/" -> "https://drive.example.org"; also drops a pasted WebDAV suffix
     * ("/remote.php/dav/...") and trailing slashes. "http://" is kept as is so {@link #problem()} refuses it.
     */
    static String normalizeUrl(String u) {
        String s = u.trim();
        if (!s.contains("://"))
            s = "https://" + s;
        int dav = s.indexOf("/remote.php/");
        if (dav > 0)
            s = s.substring(0, dav);
        int idx = s.indexOf("/index.php");
        if (idx > 0)
            s = s.substring(0, idx);
        while (s.endsWith("/"))
            s = s.substring(0, s.length() - 1);
        return s;
    }

    private String afterScheme() {
        int i = url.indexOf("://");
        return i < 0 ? url : url.substring(i + 3);
    }

    private static int indexOfAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++)
            if (chars.indexOf(s.charAt(i)) >= 0)
                return i;
        return -1;
    }
}
