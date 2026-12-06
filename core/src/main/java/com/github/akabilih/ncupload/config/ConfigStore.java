package com.github.akabilih.ncupload.config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * Where the settings live: config.json in the app's private storage (getFilesDir()), never on the card. Only the
 * format this version writes is read (0.8.4: no SETUP.TXT, no older formats, no copy on the card); unknown keys are
 * ignored. App passwords are sealed with {@link SecretBox} (key in {@code keyFile}, private storage) when they are
 * saved. Messages never contain a password.
 */
public final class ConfigStore {
    private ConfigStore() {
    }

    /** Without a key: app passwords stay plain text (tests and tools only). */
    public static AppConfig load(File saved, List<String> messages) {
        return load(saved, null, messages);
    }

    /** The saved settings, or empty ones (nothing set up yet, or unreadable: then {@code messages} says so). */
    public static AppConfig load(File saved, File keyFile, List<String> messages) {
        SecretBox box = null;
        if (keyFile != null) {
            try {
                box = SecretBox.loadOrCreate(keyFile);
            } catch (IOException e) {
                messages.add("Cannot read or create the encryption key (" + e.getMessage()
                        + "): app passwords will not be saved");
            }
        }
        AppConfig c = AppConfig.empty();
        if (saved.isFile()) {
            try {
                c = AppConfig.fromJson(read(saved));
            } catch (Exception e) {
                messages.add("Saved settings unreadable (" + e.getClass().getSimpleName() + "): set them up again");
            }
        }
        c.box = box;
        return c;
    }

    /**
     * One line for the log at startup: which file the settings came from and what it holds, e.g.
     * {@code config.json (/data/.../files/config.json, 1234 bytes): 2 profiles: Biel (1 rule, active), Familia (0 rules); 1 rule}.
     * Names and counts only: never a password.
     */
    public static String summary(File saved, AppConfig c) {
        StringBuilder b = new StringBuilder();
        b.append(saved.getName()).append(" (").append(saved.getAbsolutePath()).append(", ")
                .append(saved.isFile() ? saved.length() + " bytes" : "missing").append("): ")
                .append(c.profiles.size()).append(c.profiles.size() == 1 ? " profile: " : " profiles: ");
        AppConfig.Profile active = c.activeProfile();
        for (int i = 0; i < c.profiles.size(); i++) {
            AppConfig.Profile p = c.profiles.get(i);
            int n = c.rulesOf(p).size();
            if (i > 0)
                b.append(", ");
            b.append(c.profileName(p)).append(" [").append(p.id).append("] (").append(n).append(n == 1 ? " rule" : " rules")
                    .append(p == active ? ", active" : "").append(")");
        }
        b.append("; ").append(c.rules.size()).append(c.rules.size() == 1 ? " rule" : " rules")
                .append(", ").append(c.accounts.size()).append(c.accounts.size() == 1 ? " account" : " accounts");
        return b.toString();
    }

    public static void save(File saved, AppConfig config) throws IOException {
        writeAtomic(saved, config.toJson());
    }

    static String read(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > 256 * 1024)
                    throw new IOException("file too big");
            }
            return b.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    /**
     * Writes a temp file (config.TMP, 8.3-safe for the card copy), then moves it into place; the old file is never
     * overwritten in place, so a full disk (ENOSPC, 0.8.2) leaves the saved settings as they were. On the card (FAT),
     * where a rename does not replace, the old file is moved to .BAK first.
     */
    static void writeAtomic(File f, String text) throws IOException {
        File tmp = sibling(f, "TMP");
        File bak = sibling(f, "BAK");
        try {
            write(tmp, text);
        } catch (IOException e) {
            tmp.delete(); // a half-written temp file would only take more of the space that is missing
            throw e;
        }
        if (tmp.renameTo(f))
            return;
        bak.delete();
        if (f.exists() && !f.renameTo(bak)) {
            tmp.delete();
            throw new IOException("cannot move " + f.getName() + " aside to save the new settings");
        }
        if (!tmp.renameTo(f)) {
            bak.renameTo(f);
            tmp.delete();
            throw new IOException("cannot move " + tmp.getName() + " to " + f.getName());
        }
        bak.delete();
    }

    /** The same name with another extension: config.json -> config.TMP, CONFIG.JSN -> CONFIG.BAK. */
    static File sibling(File f, String ext) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        return new File(f.getAbsoluteFile().getParentFile(), (dot > 0 ? name.substring(0, dot) : name) + "." + ext);
    }

    /** Overwrites f with text (UTF-8, synced). */
    static void write(File f, String text) throws IOException {
        File dir = f.getAbsoluteFile().getParentFile();
        if (dir != null && !dir.isDirectory())
            dir.mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(text.getBytes("UTF-8"));
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
    }
}
