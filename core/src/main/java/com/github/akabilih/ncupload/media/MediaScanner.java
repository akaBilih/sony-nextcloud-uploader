package com.github.akabilih.ncupload.media;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SimpleTimeZone;
import java.util.TreeMap;

/**
 * Stage 1: finds the photos and videos on the memory card by walking the file system (the Sony framework
 * cannot reach ARW or video files) and works out each one's capture date. Read-only: it lists folders and reads
 * file headers, and never writes, renames or deletes anything.
 */
public final class MediaScanner {
    /** Folders on the card that hold media, relative to its root. */
    public static final String[] ROOTS = {"DCIM", "PRIVATE/M4ROOT/CLIP", "PRIVATE/AVCHD/BDMV/STREAM", "MP_ROOT"};
    private static final int MAX_DEPTH = 6;

    public enum Kind {JPG, ARW, VIDEO}

    public static final class Item {
        public final File file;
        public final Kind kind;
        public final long size;
        /** Capture time in the camera's local time, "yyyy-MM-dd HH:mm:ss", or null if unknown. */
        public final String captured;
        /** "exif", "exif-datetime", "mtime" or "none". */
        public final String dateSource;

        Item(File file, Kind kind, long size, String captured, String dateSource) {
            this.file = file;
            this.kind = kind;
            this.size = size;
            this.captured = captured;
            this.dateSource = dateSource;
        }

        /** "yyyy-MM-dd", or "unknown". */
        public String day() {
            return captured == null ? "unknown" : captured.substring(0, 10);
        }
    }

    public static final class Result {
        public final List<Item> items = new ArrayList<Item>();
        /** Files that are not photos or videos we handle, by extension. */
        public final Map<String, Integer> skipped = new TreeMap<String, Integer>();
        public final List<String> rootsFound = new ArrayList<String>();
        public long millis;
    }

    private final int cameraOffsetMinutes;

    /**
     * @param cameraOffsetMinutes the camera's offset from UTC, used to show file modification times (videos) in
     *                            the camera's local time, like the EXIF dates.
     */
    public MediaScanner(int cameraOffsetMinutes) {
        this.cameraOffsetMinutes = cameraOffsetMinutes;
    }

    public Result scan(File card) {
        return scan(card, null);
    }

    /** Like {@link #scan(File)}, taking EXIF dates of unchanged photos from {@code index} (and updating it). */
    public Result scan(File card, MediaIndex index) {
        long start = System.nanoTime();
        Result r = new Result();
        String prefix = card.getPath() + File.separator;
        for (String root : ROOTS) {
            File dir = new File(card, root);
            if (dir.isDirectory()) {
                r.rootsFound.add(root);
                walk(dir, 0, r, index, prefix);
            }
        }
        r.millis = (System.nanoTime() - start) / 1000000L;
        return r;
    }

    private void walk(File dir, int depth, Result r, MediaIndex index, String prefix) {
        File[] files = dir.listFiles();
        if (files == null || depth > MAX_DEPTH)
            return;
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        for (File f : files) {
            if (f.isDirectory()) {
                walk(f, depth + 1, r, index, prefix);
                continue;
            }
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            String ext = dot >= 0 ? name.substring(dot + 1).toUpperCase(Locale.US) : "";
            Kind kind = kindOf(ext);
            if (kind == null) {
                Integer c = r.skipped.get(ext);
                r.skipped.put(ext, c == null ? 1 : c + 1);
                continue;
            }
            r.items.add(item(f, kind, index, prefix));
        }
    }

    static Kind kindOf(String ext) {
        if (ext.equals("JPG") || ext.equals("JPEG"))
            return Kind.JPG;
        if (ext.equals("ARW"))
            return Kind.ARW;
        if (ext.equals("MP4") || ext.equals("MTS") || ext.equals("M2TS"))
            return Kind.VIDEO;
        return null;
    }

    private Item item(File f, Kind kind, MediaIndex index, String prefix) {
        long size = f.length();
        long mtime = f.lastModified();
        if (kind != Kind.VIDEO) {
            String key = null;
            if (index != null) {
                String p = f.getPath();
                key = (p.startsWith(prefix) ? p.substring(prefix.length()) : p).replace(File.separatorChar, '/');
                MediaIndex.Entry e = index.get(key, size, mtime);
                if (e != null)
                    return new Item(f, kind, size, e.captured, e.source);
            }
            ExifDate.Result exif = ExifDate.read(f);
            if (exif.value != null) {
                // "yyyy:MM:dd HH:mm:ss" -> "yyyy-MM-dd HH:mm:ss"
                String v = exif.value.substring(0, 4) + "-" + exif.value.substring(5, 7) + "-" + exif.value.substring(8, 19);
                String src = exif.source == ExifDate.Source.DATETIME_ORIGINAL ? "exif" : "exif-datetime";
                if (index != null && size > 0)
                    index.put(key, size, mtime, v, src);
                return new Item(f, kind, size, v, src);
            }
        }
        if (mtime <= 0)
            return new Item(f, kind, size, null, "none");
        return new Item(f, kind, size, localTime(mtime), "mtime");
    }

    String localTime(long millis) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        fmt.setTimeZone(new SimpleTimeZone(cameraOffsetMinutes * 60000, "camera"));
        return fmt.format(new Date(millis));
    }

    /** One line per day: counts per kind and total size, oldest day first. */
    /** What would be uploaded, by day. Empty (0-byte) files are left out: they would be skipped, see {@link #emptyFiles}. */
    public static List<String> summaryByDay(List<Item> items) {
        Map<String, long[]> days = new TreeMap<String, long[]>(); // jpg, arw, video, bytes
        for (Item it : items) {
            if (it.size == 0)
                continue;
            long[] d = days.get(it.day());
            if (d == null)
                days.put(it.day(), d = new long[4]);
            d[it.kind.ordinal()]++;
            d[3] += it.size;
        }
        List<String> out = new ArrayList<String>();
        for (Map.Entry<String, long[]> e : days.entrySet()) {
            long[] d = e.getValue();
            out.add(e.getKey() + ": " + d[0] + " JPG, " + d[1] + " ARW, " + d[2] + " video, " + mb(d[3]));
        }
        return out;
    }

    /** Empty (0-byte) files, e.g. an interrupted copy: listed in the report as "empty, would skip". */
    public static List<Item> emptyFiles(List<Item> items) {
        List<Item> out = new ArrayList<Item>();
        for (Item it : items)
            if (it.size == 0)
                out.add(it);
        return out;
    }

    public static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
