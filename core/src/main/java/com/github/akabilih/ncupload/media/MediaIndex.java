package com.github.akabilih.ncupload.media;

import com.github.akabilih.ncupload.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NCSYNC/INDEX.JSN: the EXIF capture date of each photo already seen, keyed by card path + size + mtime, so a
 * launch only opens the files that are new or changed (saves card reads, CPU and battery on a full card).
 * It is a cache: a missing, damaged or old-format file is simply rebuilt. Holds no secrets.
 * <pre>{"version":1,"files":{"DCIM/100MSDCF/DSC00001.JPG":[size,mtimeMs,"2026-12-05 10:11:12","exif"],...}}</pre>
 */
public final class MediaIndex {
    static final int VERSION = 1;

    static final class Entry {
        final long size;
        final long mtime;
        final String captured;
        final String source;

        Entry(long size, long mtime, String captured, String source) {
            this.size = size;
            this.mtime = mtime;
            this.captured = captured;
            this.source = source;
        }
    }

    private final File file;
    private final Map<String, Entry> old = new HashMap<String, Entry>();
    private final Map<String, Entry> seen = new LinkedHashMap<String, Entry>();
    int hits;
    int misses;

    private MediaIndex(File file) {
        this.file = file;
    }

    /** Reads the index; any problem gives an empty one. */
    @SuppressWarnings("unchecked")
    public static MediaIndex load(File file) {
        MediaIndex ix = new MediaIndex(file);
        if (file == null || !file.isFile())
            return ix;
        try {
            Object o = Json.parse(read(file));
            if (!(o instanceof Map))
                return ix;
            Map<String, Object> root = (Map<String, Object>) o;
            Object v = root.get("version");
            Object files = root.get("files");
            if (!(v instanceof Number) || ((Number) v).intValue() != VERSION || !(files instanceof Map))
                return ix;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) files).entrySet()) {
                if (!(e.getValue() instanceof List))
                    continue;
                List<Object> a = (List<Object>) e.getValue();
                if (a.size() != 4 || !(a.get(0) instanceof Number) || !(a.get(1) instanceof Number))
                    continue;
                ix.old.put(e.getKey(), new Entry(((Number) a.get(0)).longValue(), ((Number) a.get(1)).longValue(),
                        String.valueOf(a.get(2)), String.valueOf(a.get(3))));
            }
        } catch (Exception ignored) {
            ix.old.clear();
        }
        return ix;
    }

    /** The cached EXIF date of this file, if it has not changed since. */
    Entry get(String path, long size, long mtime) {
        Entry e = old.get(path);
        if (e != null && e.size == size && e.mtime == mtime) {
            seen.put(path, e);
            hits++;
            return e;
        }
        misses++;
        return null;
    }

    void put(String path, long size, long mtime, String captured, String source) {
        seen.put(path, new Entry(size, mtime, captured, source));
    }

    public int hits() {
        return hits;
    }

    public int misses() {
        return misses;
    }

    /** True when the files seen differ from what was loaded (so it is worth writing). */
    public boolean changed() {
        if (seen.size() != old.size())
            return true;
        for (Map.Entry<String, Entry> e : seen.entrySet()) {
            Entry o = old.get(e.getKey());
            if (o == null || o.size != e.getValue().size || o.mtime != e.getValue().mtime)
                return true;
        }
        return false;
    }

    /** Writes the files seen in the last scan (deleted ones drop out). Only when something changed. */
    public void save() throws IOException {
        if (file == null || !changed())
            return;
        Map<String, Object> files = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, Entry> e : seen.entrySet()) {
            List<Object> a = new ArrayList<Object>();
            a.add(e.getValue().size);
            a.add(e.getValue().mtime);
            a.add(e.getValue().captured);
            a.add(e.getValue().source);
            files.put(e.getKey(), a);
        }
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("version", (long) VERSION);
        root.put("files", files);
        File dir = file.getAbsoluteFile().getParentFile();
        if (dir != null && !dir.isDirectory())
            dir.mkdirs();
        // A cache: written in place (a torn write just means a rebuild next time).
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(Json.write(root).getBytes("UTF-8"));
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        old.clear();
        old.putAll(seen);
    }

    private static String read(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > 8 * 1024 * 1024)
                    throw new IOException("index too big");
            }
            return b.toString("UTF-8");
        } finally {
            in.close();
        }
    }
}
