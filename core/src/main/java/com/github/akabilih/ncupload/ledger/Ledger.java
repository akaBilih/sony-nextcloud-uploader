package com.github.akabilih.ncupload.ledger;

import com.github.akabilih.ncupload.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which files have already been uploaded, kept as a JSON file on the memory card so nothing is uploaded twice.
 * A file is identified by its path on the card, size and modification time, plus the account and remote path it
 * went to (0.3.0: changing a rule's folder uploads the file again to the new place).
 * <p>
 * Saving is crash-safe on FAT: write {@code LEDGER.TMP} and sync it, move the old file to {@code LEDGER.BAK},
 * move the new one into place, then delete the backup. Loading falls back to the backup when the main file is
 * missing or unreadable. The side files replace the extension ({@code LEDGER.JSN} -> {@code LEDGER.TMP}) because
 * the camera's card layer (FuFsys) only accepts 8.3 names: {@code LEDGER.JSN.tmp} would fail.
 */
public final class Ledger {
    public static final class Entry {
        public final String path;
        public final long size;
        public final long mtime;
        public final String account;
        public final String remote;
        public final String uploaded;

        public Entry(String path, long size, long mtime, String account, String remote, String uploaded) {
            this.path = path;
            this.size = size;
            this.mtime = mtime;
            this.account = account;
            this.remote = remote;
            this.uploaded = uploaded;
        }

        String key() {
            return key(path, size, mtime, account, remote);
        }

        static String key(String path, long size, long mtime, String account, String remote) {
            return account + "|" + path + "|" + size + "|" + mtime + "|" + remote;
        }
    }

    private final File file;
    private final Map<String, Entry> entries = new LinkedHashMap<String, Entry>();

    private Ledger(File file) {
        this.file = file;
    }

    /** Loads the ledger, or starts an empty one if there is none yet. */
    public static Ledger load(File file) throws IOException {
        Ledger l = new Ledger(file);
        File bak = sibling(file, "BAK");
        IOException mainError = null;
        if (file.exists()) {
            try {
                l.read(file);
                return l;
            } catch (IOException e) {
                mainError = e;
            } catch (RuntimeException e) {
                mainError = new IOException("Unreadable ledger " + file + ": " + e.getMessage());
            }
        }
        if (bak.exists()) {
            l.entries.clear();
            l.read(bak);
            return l;
        }
        if (mainError != null)
            throw mainError; // never silently start over: everything would be uploaded again
        return l;
    }

    /** True if this card file (path, size, mtime) already went to this remote path of this account. */
    public boolean contains(String path, long size, long mtime, String account, String remote) {
        return entries.containsKey(Entry.key(path, size, mtime, account, remote));
    }

    public void add(Entry e) {
        entries.put(e.key(), e);
    }

    public int size() {
        return entries.size();
    }

    public List<Entry> entries() {
        return new ArrayList<Entry>(entries.values());
    }

    public void save() throws IOException {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("version", 1L);
        List<Object> list = new ArrayList<Object>();
        for (Entry e : entries.values()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("path", e.path);
            m.put("size", e.size);
            m.put("mtime", e.mtime);
            m.put("account", e.account);
            m.put("remote", e.remote);
            m.put("uploaded", e.uploaded);
            list.add(m);
        }
        root.put("entries", list);
        byte[] data = (Json.write(root) + "\n").getBytes("UTF-8");

        File dir = file.getAbsoluteFile().getParentFile();
        if (dir != null)
            dir.mkdirs();
        File tmp = sibling(file, "TMP");
        File bak = sibling(file, "BAK");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(data);
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (bak.exists() && file.exists() && !bak.delete())
            throw new IOException("Cannot delete " + bak);
        if (file.exists() && !file.renameTo(bak))
            throw new IOException("Cannot move " + file + " to " + bak);
        if (!tmp.renameTo(file))
            throw new IOException("Cannot move " + tmp + " to " + file + " (the previous ledger is in " + bak + ")");
        bak.delete();
    }

    /** The same name with another extension: LEDGER.JSN -> LEDGER.TMP (8.3-safe). */
    static File sibling(File f, String ext) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        return new File(f.getAbsoluteFile().getParentFile(), (dot > 0 ? name.substring(0, dot) : name) + "." + ext);
    }

    @SuppressWarnings("unchecked")
    private void read(File f) throws IOException {
        Object root = Json.parse(readAll(f));
        if (!(root instanceof Map))
            throw new IOException("Ledger " + f + " is not a JSON object");
        Object list = ((Map<String, Object>) root).get("entries");
        if (!(list instanceof List))
            throw new IOException("Ledger " + f + " has no entries list");
        for (Object o : (List<Object>) list) {
            Map<String, Object> m = (Map<String, Object>) o;
            add(new Entry(str(m, "path"), num(m, "size"), num(m, "mtime"), str(m, "account"),
                    str(m, "remote"), str(m, "uploaded")));
        }
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : v.toString();
    }

    private static long num(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v instanceof Number ? ((Number) v).longValue() : 0;
    }

    private static String readAll(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0)
                b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally {
            in.close();
        }
    }
}
