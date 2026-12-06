package com.github.akabilih.ncupload.ledger;

import com.github.akabilih.ncupload.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Photos the user said must never be uploaded ("vetoed"), for every profile. Kept in the app's private storage (not
 * on the card: nothing on the card is ever changed), keyed by card path + size + modification time, the same identity
 * the ledger and the card index use. A renamed or copied file is a new file and is not vetoed.
 */
public final class Vetoes {
    private final File file;
    private final TreeSet<String> keys = new TreeSet<String>();

    private Vetoes(File file) {
        this.file = file;
    }

    public static String key(String cardPath, long size, long mtimeMs) {
        return cardPath + "|" + size + "|" + mtimeMs;
    }

    /** Reads the list; a missing file is an empty list. A damaged one is too (vetoes are a convenience, not data). */
    @SuppressWarnings("unchecked")
    public static Vetoes load(File file) {
        Vetoes v = new Vetoes(file);
        if (file == null || !file.isFile())
            return v;
        try {
            Object o = Json.parse(read(file));
            if (o instanceof Map && ((Map<String, Object>) o).get("vetoed") instanceof List)
                for (Object k : (List<Object>) ((Map<String, Object>) o).get("vetoed"))
                    if (k instanceof String)
                        v.keys.add((String) k);
        } catch (Exception ignored) {
            // start empty
        }
        return v;
    }

    /** An empty list that is never saved (tests, the demo). */
    public static Vetoes inMemory() {
        return new Vetoes(null);
    }

    public synchronized boolean contains(String cardPath, long size, long mtimeMs) {
        return keys.contains(key(cardPath, size, mtimeMs));
    }

    /** @return true if it changed */
    public synchronized boolean set(String cardPath, long size, long mtimeMs, boolean vetoed) {
        String k = key(cardPath, size, mtimeMs);
        return vetoed ? keys.add(k) : keys.remove(k);
    }

    public synchronized int size() {
        return keys.size();
    }

    /** Writes a temporary file, then renames it over the list. */
    public synchronized void save() throws IOException {
        if (file == null)
            return;
        Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
        root.put("version", 1L);
        root.put("vetoed", new ArrayList<Object>(keys));
        byte[] data = (Json.write(root) + "\n").getBytes("UTF-8");
        File dir = file.getAbsoluteFile().getParentFile();
        if (dir != null)
            dir.mkdirs();
        File tmp = new File(file.getPath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(data);
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (!tmp.renameTo(file)) {
            // Windows (tests) does not rename over an existing file
            if (!file.delete() || !tmp.renameTo(file))
                throw new IOException("cannot replace " + file.getName());
        }
    }

    private static String read(File f) throws IOException {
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
