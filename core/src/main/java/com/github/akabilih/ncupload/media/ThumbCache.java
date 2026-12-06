package com.github.akabilih.ncupload.media;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Comparator;

/**
 * The embedded previews of card photos ({@link ExifThumb}), kept so that browsing the review grid again does not
 * parse the photos again. Since 0.8.3 the cache is on the card (NCSYNC/CACHE): the camera's /data partition is only
 * ~0.9 MB. The card's file system takes 8.3 names only, so a file is named by a 32-bit hash ("1A2B3C4D.BIN") and
 * holds its key (card path + size + modification time) before the preview: a file with another key is a miss, so a
 * hash collision can never show the wrong photo. A photo without a preview is remembered with no bytes after the key.
 * Holds at most {@link #MAX_FILES} previews (about 4 KB each on the RX100 V).
 */
public final class ThumbCache {
    static final int MAX_FILES = 600;
    private final File dir;
    private int writes;

    public ThumbCache(File dir) {
        this.dir = dir;
    }

    /** The preview of this card file, or null if it has none. Never throws. */
    public byte[] get(File file, String cardPath, long size, long mtimeMs) {
        String key = cardPath + "|" + size + "|" + mtimeMs;
        File cached = dir == null ? null : new File(dir, name(key));
        if (cached != null && cached.isFile()) {
            byte[] b = read(cached, key);
            if (b != null) {
                cached.setLastModified(System.currentTimeMillis());
                return b.length == 0 ? null : b;
            }
        }
        byte[] thumb = ExifThumb.read(file);
        if (cached != null)
            store(cached, key, thumb == null ? new byte[0] : thumb);
        return thumb;
    }

    /** "1A2B3C4D.BIN": 8.3, upper case. */
    static String name(String key) {
        long h = 1125899906842597L;
        for (int i = 0; i < key.length(); i++)
            h = 31 * h + key.charAt(i);
        int folded = (int) (h ^ (h >>> 32));
        String hex = Integer.toHexString(folded).toUpperCase(java.util.Locale.US);
        while (hex.length() < 8)
            hex = "0" + hex;
        return hex + ".BIN";
    }

    private synchronized void store(File f, String key, byte[] b) {
        String base = f.getName().substring(0, f.getName().length() - 4);
        File tmp = new File(dir, base + ".TMP");
        try {
            dir.mkdirs();
            byte[] k = key.getBytes("UTF-8");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(k.length >> 8);
                out.write(k.length & 0xFF);
                out.write(k);
                out.write(b);
            } finally {
                out.close();
            }
            f.delete(); // FAT: a rename does not replace
            if (!tmp.renameTo(f))
                tmp.delete();
            if (++writes % 50 == 0)
                prune();
        } catch (IOException ignored) {
            tmp.delete(); // no cache, no problem
        }
    }

    /** Deletes the least recently used previews above {@link #MAX_FILES}. */
    synchronized void prune() {
        File[] all = dir.listFiles();
        if (all == null || all.length <= MAX_FILES)
            return;
        Arrays.sort(all, new Comparator<File>() {
            public int compare(File a, File b) {
                long d = a.lastModified() - b.lastModified();
                return d < 0 ? -1 : d > 0 ? 1 : 0;
            }
        });
        for (int i = 0; i < all.length - MAX_FILES; i++)
            all[i].delete();
    }

    /** Deletes every cached preview; returns the bytes given back. */
    public synchronized long clear() {
        File[] all = dir == null ? null : dir.listFiles();
        if (all == null)
            return 0;
        long freed = 0;
        for (File f : all) {
            long s = f.length();
            if (f.delete())
                freed += s;
        }
        return freed;
    }

    /** Bytes and files held now. */
    public synchronized long[] usage() {
        File[] all = dir == null ? null : dir.listFiles();
        if (all == null)
            return new long[]{0, 0};
        long b = 0;
        for (File f : all)
            b += f.length();
        return new long[]{b, all.length};
    }

    /** The preview stored after {@code key}, empty if none was found, null if the file is for another key. */
    private static byte[] read(File f, String key) {
        try {
            InputStream raw = new FileInputStream(f);
            try {
                DataInputStream in = new DataInputStream(raw);
                byte[] k = new byte[in.readUnsignedShort()];
                in.readFully(k);
                if (!new String(k, "UTF-8").equals(key))
                    return null;
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0)
                    b.write(buf, 0, n);
                return b.toByteArray();
            } finally {
                raw.close();
            }
        } catch (IOException e) {
            return null;
        }
    }
}
