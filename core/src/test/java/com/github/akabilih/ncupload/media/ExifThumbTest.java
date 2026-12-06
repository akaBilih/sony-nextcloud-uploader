package com.github.akabilih.ncupload.media;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ExifThumbTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final byte[] THUMB = {(byte) 0xFF, (byte) 0xD8, 9, 8, 7, 6, 5, (byte) 0xFF, (byte) 0xD9};

    /** A JPEG with an EXIF block: IFD0 with one dummy entry, IFD1 pointing at {@link #THUMB}. Little-endian. */
    static byte[] jpegWithThumb(boolean shortTypes) throws IOException {
        ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        // header
        tiff.write(new byte[]{'I', 'I', 42, 0, 8, 0, 0, 0});
        // IFD0 at 8: 1 entry (Orientation), next IFD at 8+2+12+4 = 26
        le16(tiff, 1);
        le16(tiff, 0x0112); le16(tiff, 3); le32(tiff, 1); le32(tiff, 1);
        le32(tiff, 26);
        // IFD1 at 26: 2 entries, next 0; thumb at 26+2+24+4 = 56
        le16(tiff, 2);
        int type = shortTypes ? 3 : 4;
        le16(tiff, 0x0201); le16(tiff, 4); le32(tiff, 1); le32(tiff, 56);
        le16(tiff, 0x0202); le16(tiff, type); le32(tiff, 1); le32(tiff, THUMB.length);
        le32(tiff, 0);
        tiff.write(THUMB);
        byte[] t = tiff.toByteArray();

        ByteArrayOutputStream j = new ByteArrayOutputStream();
        j.write(new byte[]{(byte) 0xFF, (byte) 0xD8});
        // an APP0 first, as many cameras write
        j.write(new byte[]{(byte) 0xFF, (byte) 0xE0, 0, 4, 1, 2});
        int len = 2 + 6 + t.length;
        j.write(new byte[]{(byte) 0xFF, (byte) 0xE1, (byte) (len >> 8), (byte) len, 'E', 'x', 'i', 'f', 0, 0});
        j.write(t);
        j.write(new byte[]{(byte) 0xFF, (byte) 0xDA, 0, 2});
        j.write(new byte[100]);
        return j.toByteArray();
    }

    private static void le16(ByteArrayOutputStream o, int v) {
        o.write(v);
        o.write(v >> 8);
    }

    private static void le32(ByteArrayOutputStream o, int v) {
        le16(o, v);
        le16(o, v >> 16);
    }

    private File write(String name, byte[] b) throws IOException {
        File f = new File(tmp.getRoot(), name);
        FileOutputStream out = new FileOutputStream(f);
        out.write(b);
        out.close();
        return f;
    }

    @Test
    public void readsTheThumbnailOfIfd1() throws IOException {
        assertArrayEquals(THUMB, ExifThumb.read(write("a.jpg", jpegWithThumb(false))));
        assertArrayEquals(THUMB, ExifThumb.read(write("b.jpg", jpegWithThumb(true))));
    }

    @Test
    public void noThumbnailNoCrash() throws IOException {
        byte[] good = jpegWithThumb(false);
        assertNull(ExifThumb.read(write("short.jpg", Arrays.copyOf(good, 40)))); // cut in the EXIF block
        assertNull(ExifThumb.read(write("text.txt", "hello".getBytes("UTF-8"))));
        assertNull(ExifThumb.read(new File(tmp.getRoot(), "missing.jpg")));
        byte[] bad = good.clone();
        bad[bad.length - 100 - 4 - THUMB.length] = 0; // the thumbnail no longer starts with FFD8
        assertNull(ExifThumb.read(write("bad.jpg", bad)));
    }

    @Test
    public void theCacheKeepsPreviewsAndRemembersNone() throws IOException {
        File photo = write("c.jpg", jpegWithThumb(false));
        File none = write("d.jpg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9});
        File dir = new File(tmp.getRoot(), "thumbs");
        ThumbCache cache = new ThumbCache(dir);
        long size = photo.length();
        assertArrayEquals(THUMB, cache.get(photo, "DCIM/c.jpg", size, 1));
        assertNull(cache.get(none, "DCIM/d.jpg", none.length(), 1));
        assertEquals(2, dir.listFiles().length);
        // served from the cache even when the card file is gone
        assertTrue(photo.delete());
        assertArrayEquals(THUMB, cache.get(photo, "DCIM/c.jpg", size, 1));
        assertNull(new ThumbCache(null).get(photo, "DCIM/c.jpg", 1, 1));
        // 8.3 names only (the card's file system), no temp file left
        for (File f : dir.listFiles())
            assertTrue(f.getName(), f.getName().matches("[0-9A-F]{8}\\.BIN"));
    }

    /** A file with the same 8.3 name but another photo's key is a miss: never the wrong preview (0.8.3). */
    @Test
    public void anotherPhotosEntryIsAMiss() throws IOException {
        File photo = write("e.jpg", jpegWithThumb(false));
        File dir = new File(tmp.getRoot(), "CACHE");
        ThumbCache cache = new ThumbCache(dir);
        String name = ThumbCache.name("DCIM/e.jpg|" + photo.length() + "|1");
        assertTrue(dir.mkdirs());
        java.io.FileOutputStream o = new java.io.FileOutputStream(new File(dir, name));
        byte[] k = "DCIM/other.jpg|5|5".getBytes("UTF-8");
        o.write(0);
        o.write(k.length);
        o.write(k);
        o.write(new byte[]{1, 2, 3});
        o.close();
        assertArrayEquals(THUMB, cache.get(photo, "DCIM/e.jpg", photo.length(), 1));
        assertArrayEquals(THUMB, cache.get(photo, "DCIM/e.jpg", photo.length(), 1)); // and now stored under its key
        assertEquals(1, dir.listFiles().length);
    }

    /** Real RX100 V files in samples/local/ (never committed); skipped when absent. */
    @Test
    public void realCameraSamplesHaveAPreview() throws IOException {
        File dir = new File(System.getProperty("user.dir"), "../samples/local");
        File jpg = new File(dir, "DSC00054.JPG");
        File arw = new File(dir, "DSC00054.ARW");
        Assume.assumeTrue("no samples/local/DSC00054.*", jpg.isFile() && arw.isFile());
        for (File f : new File[]{jpg, arw}) {
            byte[] t = ExifThumb.read(f);
            assertNotNull(f.getName(), t);
            assertTrue(f.getName() + " " + t.length, t.length > 1000 && t.length < 64 * 1024);
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(t));
            assertNotNull(f.getName(), img);
            System.out.println(f.getName() + " preview " + img.getWidth() + "x" + img.getHeight() + ", " + t.length + " bytes");
            assertTrue(f.getName() + " " + img.getWidth(), img.getWidth() <= 320);
        }
    }
}
