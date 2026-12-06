package com.github.akabilih.ncupload.config;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * What the app keeps in its private folder (/data/data/&lt;package&gt;) and how to give space back (0.8.2: Biel's
 * phone page could not save a setting, "ENOSPC": the camera's internal memory was full). Plain Java, no Android.
 */
public final class PrivateSpace {
    private PrivateSpace() {
    }

    /** Bytes under f (a file or a folder, recursively). "lib" is a link to the app's native code: not ours to count. */
    public static long size(File f) {
        if (f.isFile())
            return f.length();
        File[] kids = f.listFiles();
        if (kids == null)
            return 0;
        long n = 0;
        for (File k : kids)
            n += size(k);
        return n;
    }

    private static int count(File f) {
        if (f.isFile())
            return 1;
        File[] kids = f.listFiles();
        if (kids == null)
            return 0;
        int n = 0;
        for (File k : kids)
            n += count(k);
        return n;
    }

    /**
     * One line per folder of the app's private folder ("files 6 KB (3 files), cache 1.2 MB (301 files), ...") and
     * one per biggest file (ten at most, 4 KB or more), the biggest first. Names and sizes only, never contents.
     */
    public static List<String> describe(File appDir) {
        List<String> out = new ArrayList<String>();
        File[] kids = appDir.listFiles();
        if (kids == null) {
            out.add(appDir.getPath() + ": cannot list");
            return out;
        }
        StringBuilder sb = new StringBuilder();
        long total = 0;
        List<File> big = new ArrayList<File>();
        for (File k : sorted(kids)) {
            if (k.getName().equals("lib"))
                continue;
            long s = size(k);
            total += s;
            sb.append(sb.length() > 0 ? ", " : "").append(k.getName()).append(' ').append(human(s));
            if (k.isDirectory())
                sb.append(" (").append(count(k)).append(" files)");
            collectBig(k, big);
        }
        out.add("app folder " + human(total) + ": " + (sb.length() == 0 ? "empty" : sb.toString()));
        Collections.sort(big, new Comparator<File>() {
            public int compare(File a, File b) {
                long d = b.length() - a.length();
                return d < 0 ? -1 : d > 0 ? 1 : 0;
            }
        });
        for (int i = 0; i < big.size() && i < 10; i++)
            out.add("  big: " + big.get(i).getPath().substring(appDir.getPath().length() + 1) + " " + human(big.get(i).length()));
        return out;
    }

    private static void collectBig(File f, List<File> big) {
        if (f.isFile()) {
            if (f.length() >= 4 * 1024)
                big.add(f);
            return;
        }
        File[] kids = f.listFiles();
        if (kids != null)
            for (File k : kids)
                collectBig(k, big);
    }

    private static File[] sorted(File[] files) {
        File[] c = files.clone();
        java.util.Arrays.sort(c, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        return c;
    }

    /**
     * Deletes temporary files left by a save that failed (*.tmp, any case) under dir, recursively. Returns the bytes
     * given back. Only for the app's own private folders.
     */
    public static long deleteTemps(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null)
            return 0;
        long freed = 0;
        for (File k : kids) {
            if (k.isDirectory()) {
                freed += deleteTemps(k);
            } else if (k.getName().toLowerCase(Locale.US).endsWith(".tmp")) {
                long s = k.length();
                if (k.delete())
                    freed += s;
            }
        }
        return freed;
    }

    /** Logs and reports that go to the card's NCSYNC folder, or inside when the card cannot be written. */
    static final String[] REPORTS = {"LOG.TXT", "LOG1.TXT", "STAGE1.TXT", "STAGE2.TXT", "SPEED.TXT", "INDEX.JSN",
            "TEST.TXT", "TEST2.TXT"};

    /**
     * Deletes the logs and reports an early version wrote to the private folder when the card could not be written
     * (0.1.x: the card's 8.3-only file system), and screenshots SHOTnnn.PNG. Only those names: never the settings,
     * the key, the vetoes or a ledger. Call only when the card works. Returns the bytes given back.
     */
    public static long deleteOldReports(File filesDir) {
        File[] kids = filesDir.listFiles();
        if (kids == null)
            return 0;
        long freed = 0;
        for (File k : kids) {
            if (!k.isFile())
                continue;
            String n = k.getName().toUpperCase(Locale.US);
            boolean report = n.startsWith("SHOT") && n.endsWith(".PNG");
            for (String r : REPORTS)
                report |= n.equals(r);
            long s = k.length();
            if (report && k.delete())
                freed += s;
        }
        return freed;
    }

    /** "512 B", "12 KB", "3.4 MB". */
    public static String human(long b) {
        if (b < 1024)
            return b + " B";
        if (b < 1024 * 1024)
            return (b / 1024) + " KB";
        return String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0));
    }
}
