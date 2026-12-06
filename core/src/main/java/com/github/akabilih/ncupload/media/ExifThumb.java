package com.github.akabilih.ncupload.media;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Reads the small JPEG preview (about 160x120) a camera stores inside a photo, without decoding the photo: EXIF
 * tags JPEGInterchangeFormat (0x0201) and its length (0x0202), in IFD1 of a JPEG's EXIF block, or in IFD0/IFD1 of a
 * TIFF-based raw file (Sony ARW). Read-only: opens the file with mode "r" and reads a few KB.
 */
public final class ExifThumb {
    private static final int TAG_THUMB_OFFSET = 0x0201;
    private static final int TAG_THUMB_LENGTH = 0x0202;
    private static final int MAX_JPEG_SCAN = 256 * 1024;
    /** A thumbnail bigger than this is not a thumbnail. */
    static final int MAX_THUMB = 256 * 1024;

    private ExifThumb() {
    }

    /** The embedded JPEG thumbnail, or null if there is none (or the file cannot be read). */
    public static byte[] read(File f) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            raf.seek(0);
            int b0 = raf.read(), b1 = raf.read();
            if (b0 == 0xFF && b1 == 0xD8)
                return fromJpeg(raf);
            if ((b0 == 'I' && b1 == 'I') || (b0 == 'M' && b1 == 'M'))
                return fromTiff(raf, 0);
            return null;
        } catch (IOException e) {
            return null;
        } catch (RuntimeException e) {
            return null; // corrupt file: no thumbnail, never a crash
        } finally {
            if (raf != null)
                try {
                    raf.close();
                } catch (IOException ignored) {
                }
        }
    }

    private static byte[] fromJpeg(RandomAccessFile raf) throws IOException {
        long pos = 2;
        while (pos < MAX_JPEG_SCAN && pos + 4 <= raf.length()) {
            raf.seek(pos);
            int ff = raf.read(), marker = raf.read();
            if (ff != 0xFF)
                return null;
            if (marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7) || marker == 0x01) {
                pos += 2;
                continue;
            }
            if (marker == 0xDA || marker == 0xD9)
                return null;
            int len = (raf.read() << 8) | raf.read();
            if (len < 2)
                return null;
            if (marker == 0xE1 && len >= 8) {
                byte[] id = new byte[6];
                raf.readFully(id);
                if (id[0] == 'E' && id[1] == 'x' && id[2] == 'i' && id[3] == 'f' && id[4] == 0 && id[5] == 0)
                    return fromTiff(raf, pos + 10);
            }
            pos += 2 + len;
        }
        return null;
    }

    /** Tries IFD0, then IFD1 (the EXIF "thumbnail IFD"). */
    private static byte[] fromTiff(RandomAccessFile raf, long base) throws IOException {
        raf.seek(base);
        int a = raf.read(), b = raf.read();
        boolean le;
        if (a == 'I' && b == 'I')
            le = true;
        else if (a == 'M' && b == 'M')
            le = false;
        else
            return null;
        if (u16(raf, le) != 42)
            return null;
        long ifd = u32(raf, le);
        for (int k = 0; k < 2 && ifd > 0; k++) {
            if (base + ifd + 2 > raf.length())
                return null;
            raf.seek(base + ifd);
            int n = u16(raf, le);
            if (n > 1000)
                return null;
            long off = -1, len = -1;
            for (int i = 0; i < n; i++) {
                raf.seek(base + ifd + 2 + 12L * i);
                int tag = u16(raf, le);
                if (tag != TAG_THUMB_OFFSET && tag != TAG_THUMB_LENGTH)
                    continue;
                int type = u16(raf, le);
                raf.seek(base + ifd + 2 + 12L * i + 8);
                long v = type == 3 ? u16(raf, le) : u32(raf, le); // SHORT or LONG
                if (tag == TAG_THUMB_OFFSET)
                    off = v;
                else
                    len = v;
            }
            if (off > 0 && len > 2 && len <= MAX_THUMB && base + off + len <= raf.length()) {
                byte[] out = new byte[(int) len];
                raf.seek(base + off);
                raf.readFully(out);
                if ((out[0] & 0xff) == 0xFF && (out[1] & 0xff) == 0xD8)
                    return out;
            }
            raf.seek(base + ifd + 2 + 12L * n);
            ifd = u32(raf, le); // next IFD
        }
        return null;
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
