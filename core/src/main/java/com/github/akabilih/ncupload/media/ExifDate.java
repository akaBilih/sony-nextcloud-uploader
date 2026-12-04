package com.github.akabilih.ncupload.media;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Reads the capture date from a JPEG or a TIFF-based raw file (Sony ARW) without any library:
 * EXIF DateTimeOriginal (0x9003) from the Exif IFD, or else DateTime (0x0132) from IFD0.
 * Read-only: opens the file with mode "r" and reads only the headers it needs.
 */
public final class ExifDate {
    private static final int TAG_DATETIME = 0x0132;
    private static final int TAG_EXIF_IFD = 0x8769;
    private static final int TAG_DATETIME_ORIGINAL = 0x9003;
    private static final int MAX_JPEG_SCAN = 256 * 1024;

    /** Where the date came from. */
    public enum Source {DATETIME_ORIGINAL, DATETIME, NONE}

    public static final class Result {
        /** "yyyy:MM:dd HH:mm:ss" as written by the camera (its local time), or null. */
        public final String value;
        public final Source source;

        Result(String value, Source source) {
            this.value = value;
            this.source = source;
        }
    }

    private static final Result NONE = new Result(null, Source.NONE);

    private ExifDate() {
    }

    public static Result read(File f) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            return read(raf);
        } catch (IOException e) {
            return NONE;
        } catch (RuntimeException e) {
            return NONE; // corrupt file: never let one photo stop the scan
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }
    }

    static Result read(RandomAccessFile raf) throws IOException {
        raf.seek(0);
        int b0 = raf.read(), b1 = raf.read();
        if (b0 == 0xFF && b1 == 0xD8)
            return readJpeg(raf);
        if ((b0 == 'I' && b1 == 'I') || (b0 == 'M' && b1 == 'M'))
            return readTiff(raf, 0);
        return NONE;
    }

    /** Walks the JPEG markers up to the APP1 "Exif" segment. */
    private static Result readJpeg(RandomAccessFile raf) throws IOException {
        long pos = 2;
        while (pos < MAX_JPEG_SCAN && pos + 4 <= raf.length()) {
            raf.seek(pos);
            int ff = raf.read(), marker = raf.read();
            if (ff != 0xFF)
                return NONE;
            if (marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7) || marker == 0x01) {
                pos += 2;
                continue;
            }
            if (marker == 0xDA || marker == 0xD9)
                return NONE; // image data starts: no EXIF before it
            int len = (raf.read() << 8) | raf.read();
            if (len < 2)
                return NONE;
            if (marker == 0xE1 && len >= 8) {
                byte[] id = new byte[6];
                raf.readFully(id);
                if (id[0] == 'E' && id[1] == 'x' && id[2] == 'i' && id[3] == 'f' && id[4] == 0 && id[5] == 0)
                    return readTiff(raf, pos + 10);
            }
            pos += 2 + len;
        }
        return NONE;
    }

    private static Result readTiff(RandomAccessFile raf, long base) throws IOException {
        raf.seek(base);
        int a = raf.read(), b = raf.read();
        boolean le;
        if (a == 'I' && b == 'I')
            le = true;
        else if (a == 'M' && b == 'M')
            le = false;
        else
            return NONE;
        if (u16(raf, le) != 42)
            return NONE;
        long ifd0 = u32(raf, le);

        String dateTime = null;
        long exifIfd = -1;
        int n = entries(raf, base, ifd0, le);
        for (int i = 0; i < n; i++) {
            long entry = base + ifd0 + 2 + 12L * i;
            raf.seek(entry);
            int tag = u16(raf, le);
            if (tag == TAG_EXIF_IFD) {
                raf.seek(entry + 8);
                exifIfd = u32(raf, le);
            } else if (tag == TAG_DATETIME) {
                dateTime = ascii(raf, base, entry, le);
            }
        }
        if (exifIfd > 0) {
            int m = entries(raf, base, exifIfd, le);
            for (int i = 0; i < m; i++) {
                long entry = base + exifIfd + 2 + 12L * i;
                raf.seek(entry);
                if (u16(raf, le) == TAG_DATETIME_ORIGINAL) {
                    String v = ascii(raf, base, entry, le);
                    if (valid(v))
                        return new Result(v, Source.DATETIME_ORIGINAL);
                }
            }
        }
        return valid(dateTime) ? new Result(dateTime, Source.DATETIME) : NONE;
    }

    private static int entries(RandomAccessFile raf, long base, long ifd, boolean le) throws IOException {
        if (ifd <= 0 || base + ifd + 2 > raf.length())
            return 0;
        raf.seek(base + ifd);
        int n = u16(raf, le);
        return n > 1000 ? 0 : n;
    }

    /** An ASCII value (type 2): inline if 4 bytes or less, else at the offset. */
    private static String ascii(RandomAccessFile raf, long base, long entry, boolean le) throws IOException {
        raf.seek(entry + 2);
        if (u16(raf, le) != 2)
            return null;
        long count = u32(raf, le);
        if (count <= 0 || count > 64)
            return null;
        long at = count <= 4 ? entry + 8 : base + u32(raf, le);
        if (at + count > raf.length())
            return null;
        raf.seek(at);
        byte[] buf = new byte[(int) count];
        raf.readFully(buf);
        int len = 0;
        while (len < buf.length && buf[len] != 0)
            len++;
        return new String(buf, 0, len, "US-ASCII").trim();
    }

    /** "yyyy:MM:dd HH:mm:ss", not the all-zero placeholder some cameras write. */
    static boolean valid(String v) {
        if (v == null || v.length() < 19)
            return false;
        if (v.startsWith("0000"))
            return false;
        for (int i = 0; i < 19; i++) {
            char c = v.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            if (i == 4 || i == 7 || i == 13 || i == 16) {
                if (c != ':')
                    return false;
            } else if (i == 10) {
                if (c != ' ')
                    return false;
            } else if (!digit) {
                return false;
            }
        }
        return true;
    }

    private static int u16(RandomAccessFile raf, boolean le) throws IOException {
        int a = raf.read(), b = raf.read();
        if ((a | b) < 0)
            throw new EOFException();
        return le ? (a | (b << 8)) : ((a << 8) | b);
    }

    private static long u32(RandomAccessFile raf, boolean le) throws IOException {
        long a = raf.read(), b = raf.read(), c = raf.read(), d = raf.read();
        if ((a | b | c | d) < 0)
            throw new EOFException();
        return le ? (a | (b << 8) | (c << 16) | (d << 24)) : ((a << 24) | (b << 16) | (c << 8) | d);
    }
}
