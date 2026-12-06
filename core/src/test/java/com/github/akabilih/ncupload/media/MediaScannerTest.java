package com.github.akabilih.ncupload.media;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MediaScannerTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /**
     * A minimal TIFF: IFD0 with DateTime (0x0132) and an Exif IFD pointer (0x8769); the Exif IFD holds
     * DateTimeOriginal (0x9003). Values are 20-byte ASCII strings stored after the IFDs.
     */
    static byte[] tiff(boolean le, String dateTime, String original) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int ifd0 = 8;
        int ifd0Entries = original != null ? 2 : 1;
        int exifIfd = ifd0 + 2 + 12 * ifd0Entries + 4;
        int exifSize = original != null ? 2 + 12 + 4 : 0;
        int dtAt = exifIfd + exifSize;
        int origAt = dtAt + 20;

        o.write(le ? 'I' : 'M');
        o.write(le ? 'I' : 'M');
        u16(o, le, 42);
        u32(o, le, ifd0);
        u16(o, le, ifd0Entries);
        entry(o, le, 0x0132, 2, 20, dtAt);
        if (original != null)
            entry(o, le, 0x8769, 4, 1, exifIfd);
        u32(o, le, 0);
        if (original != null) {
            u16(o, le, 1);
            entry(o, le, 0x9003, 2, 20, origAt);
            u32(o, le, 0);
        }
        ascii20(o, dateTime);
        if (original != null)
            ascii20(o, original);
        return o.toByteArray();
    }

    /** A JPEG: SOI, an APP0 segment, then APP1 "Exif" holding the TIFF, then SOS. */
    static byte[] jpeg(byte[] tiff) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0xFF);
        o.write(0xD8);
        o.write(0xFF);
        o.write(0xE0);
        o.write(0);
        o.write(16);
        for (int i = 0; i < 14; i++)
            o.write(0);
        o.write(0xFF);
        o.write(0xE1);
        int len = 2 + 6 + tiff.length;
        o.write(len >> 8);
        o.write(len & 0xFF);
        o.write('E');
        o.write('x');
        o.write('i');
        o.write('f');
        o.write(0);
        o.write(0);
        o.write(tiff, 0, tiff.length);
        o.write(0xFF);
        o.write(0xDA);
        return o.toByteArray();
    }

    @Test
    public void tiffLittleEndianPrefersDateTimeOriginal() throws IOException {
        File f = write("DSC00001.ARW", tiff(true, "2026:12:01 10:00:00", "2026:11:30 23:59:58"));
        ExifDate.Result r = ExifDate.read(f);
        assertEquals("2026:11:30 23:59:58", r.value);
        assertEquals(ExifDate.Source.DATETIME_ORIGINAL, r.source);
    }

    @Test
    public void tiffBigEndianFallsBackToDateTime() throws IOException {
        File f = write("x.ARW", tiff(false, "2025:01:02 03:04:05", null));
        ExifDate.Result r = ExifDate.read(f);
        assertEquals("2025:01:02 03:04:05", r.value);
        assertEquals(ExifDate.Source.DATETIME, r.source);
    }

    @Test
    public void jpegWithExif() throws IOException {
        File f = write("DSC00002.JPG", jpeg(tiff(true, "2026:12:01 10:00:00", "2026:12:04 16:31:20")));
        assertEquals("2026:12:04 16:31:20", ExifDate.read(f).value);
    }

    @Test
    public void garbageAndPlaceholderGiveNothing() throws IOException {
        assertNull(ExifDate.read(write("bad.JPG", new byte[]{1, 2, 3, 4, 5})).value);
        assertNull(ExifDate.read(write("zero.ARW", tiff(true, "0000:00:00 00:00:00", null))).value);
        assertNull(ExifDate.read(write("cut.JPG", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0, 40})).value);
    }

    @Test
    public void scansCardLayoutAndGroupsByDay() throws IOException {
        File card = tmp.newFolder("card");
        write(new File(card, "DCIM/100MSDCF/DSC00001.JPG"), jpeg(tiff(true, "2026:12:01 10:00:00", "2026:12:01 09:00:00")));
        write(new File(card, "DCIM/100MSDCF/DSC00001.ARW"), tiff(true, "2026:12:01 10:00:00", "2026:12:01 09:00:00"));
        write(new File(card, "DCIM/100MSDCF/DSC00002.JPG"), jpeg(tiff(true, "2026:12:03 10:00:00", null)));
        File video = write(new File(card, "PRIVATE/M4ROOT/CLIP/C0001.MP4"), new byte[100]);
        video.setLastModified(1796400000000L); // 2026-12-04 16:00:00 UTC
        write(new File(card, "PRIVATE/M4ROOT/CLIP/C0001M01.XML"), new byte[10]);

        MediaScanner.Result r = new MediaScanner(60).scan(card);
        assertEquals(4, r.items.size());
        assertEquals(Integer.valueOf(1), r.skipped.get("XML"));
        assertTrue(r.rootsFound.contains("DCIM"));

        MediaScanner.Item v = r.items.get(r.items.size() - 1);
        assertEquals(MediaScanner.Kind.VIDEO, v.kind);
        assertEquals("mtime", v.dateSource);
        assertEquals("2026-12-04 17:00:00", v.captured); // UTC+1

        List<String> days = MediaScanner.summaryByDay(r.items);
        assertEquals(3, days.size());
        assertTrue(days.get(0), days.get(0).startsWith("2026-12-01: 1 JPG, 1 ARW, 0 video"));
        assertTrue(days.get(2), days.get(2).startsWith("2026-12-04: 0 JPG, 0 ARW, 1 video"));
    }

    @Test
    public void emptyFilesAreListedButNotCountedAsUploads() throws IOException {
        File card = tmp.newFolder("card2");
        write(new File(card, "DCIM/100MSDCF/DSC00001.JPG"), jpeg(tiff(true, "2026:12:01 10:00:00", "2026:12:01 09:00:00")));
        File empty = write(new File(card, "DCIM/100MSDCF/DSC00002.JPG"), new byte[0]);
        empty.setLastModified(1796400000000L); // 2026-12-04 UTC

        MediaScanner.Result r = new MediaScanner(60).scan(card);
        assertEquals(2, r.items.size());
        List<MediaScanner.Item> empties = MediaScanner.emptyFiles(r.items);
        assertEquals(1, empties.size());
        assertEquals("DSC00002.JPG", empties.get(0).file.getName());
        List<String> days = MediaScanner.summaryByDay(r.items);
        assertEquals(days.toString(), 1, days.size());
        assertTrue(days.get(0), days.get(0).startsWith("2026-12-01: 1 JPG"));
    }

    /** Checks a card made by tools/make-test-card.ps1 against its EXPECTED.txt (only with -PtestCard=...). */
    @Test
    public void generatedTestCardMatchesExpected() throws IOException {
        String dir = System.getProperty("ncupload.testcard", "");
        org.junit.Assume.assumeTrue("no -PtestCard given", dir.length() > 0);
        File card = new File(dir);
        java.util.List<String> expected = java.nio.file.Files.readAllLines(new File(card, "EXPECTED.txt").toPath(),
                java.nio.charset.StandardCharsets.UTF_8);
        int offsetMinutes = 60;
        MediaScanner.Result r = new MediaScanner(offsetMinutes).scan(card);
        List<String> days = MediaScanner.summaryByDay(r.items);
        int checked = 0;
        for (String line : expected) {
            if (line.matches("  \\d{4}-\\d{2}-\\d{2}: .*")) {
                assertTrue("missing day line '" + line.trim() + "' in " + days, days.contains(line.trim()));
                checked++;
            }
            if (line.startsWith("Ignored:")) {
                String total = line.replaceAll(".*Total media files: (\\d+)\\..*", "$1");
                assertEquals(Integer.parseInt(total), r.items.size());
            }
        }
        assertTrue(checked > 0);
        assertEquals(Integer.valueOf(1), r.skipped.get("TXT"));
    }

    /**
     * Real RX100 V files (DSC00054, RAW + JPG) kept only on the developer's PC in samples/local/, never committed.
     * Skipped when they are not there.
     */
    @Test
    public void realCameraSamplesGiveDateTimeOriginal() {
        File dir = new File(System.getProperty("user.dir"), "../samples/local");
        File jpg = new File(dir, "DSC00054.JPG");
        File arw = new File(dir, "DSC00054.ARW");
        org.junit.Assume.assumeTrue("no samples/local/DSC00054.*", jpg.isFile() && arw.isFile());
        for (File f : new File[]{jpg, arw}) {
            ExifDate.Result r = ExifDate.read(f);
            assertEquals(f.getName(), "2026:12:05 15:48:42", r.value);
            assertEquals(f.getName(), ExifDate.Source.DATETIME_ORIGINAL, r.source);
        }
    }

    @Test
    public void indexSkipsExifOfUnchangedPhotos() throws IOException {
        File card = tmp.newFolder("card");
        File a = write(new File(card, "DCIM/100MSDCF/DSC00001.JPG"), jpeg(tiff(true, "2026:12:01 10:00:00", "2026:12:01 09:00:00")));
        write(new File(card, "DCIM/100MSDCF/DSC00002.ARW"), tiff(false, "2026:12:02 10:00:00", null));
        File ixFile = new File(card, "NCSYNC/INDEX.JSN");

        MediaIndex ix = MediaIndex.load(ixFile);
        MediaScanner.Result r1 = new MediaScanner(60).scan(card, ix);
        assertEquals(2, ix.misses());
        assertTrue(ix.changed());
        ix.save();
        assertTrue(ixFile.isFile());

        ix = MediaIndex.load(ixFile);
        MediaScanner.Result r2 = new MediaScanner(60).scan(card, ix);
        assertEquals(2, ix.hits());
        assertEquals(0, ix.misses());
        assertEquals(r1.items.get(0).captured, r2.items.get(0).captured);
        assertEquals("exif", r2.items.get(0).dateSource);
        assertEquals("2026-12-02 10:00:00", r2.items.get(1).captured);
        assertTrue(!ix.changed());

        // A changed file is read again; a deleted one drops out
        write(a, jpeg(tiff(true, "2026:12:03 10:00:00", "2026:12:03 08:00:00")));
        assertTrue(a.setLastModified(a.lastModified() + 5000));
        assertTrue(new File(card, "DCIM/100MSDCF/DSC00002.ARW").delete());
        ix = MediaIndex.load(ixFile);
        MediaScanner.Result r3 = new MediaScanner(60).scan(card, ix);
        assertEquals(1, ix.misses());
        assertEquals("2026-12-03 08:00:00", r3.items.get(0).captured);
        ix.save();
        ix = MediaIndex.load(ixFile);
        new MediaScanner(60).scan(card, ix);
        assertEquals(1, ix.hits());

        // A damaged index is ignored
        write(ixFile, "{garbage".getBytes("UTF-8"));
        ix = MediaIndex.load(ixFile);
        new MediaScanner(60).scan(card, ix);
        assertEquals(1, ix.misses());
    }

    @Test
    public void missingCardGivesEmptyResult() {
        MediaScanner.Result r = new MediaScanner(0).scan(new File(tmp.getRoot(), "nope"));
        assertTrue(r.items.isEmpty());
        assertTrue(r.rootsFound.isEmpty());
    }

    private File write(String name, byte[] data) throws IOException {
        return write(new File(tmp.getRoot(), name), data);
    }

    private static File write(File f, byte[] data) throws IOException {
        f.getParentFile().mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(data);
        } finally {
            out.close();
        }
        return f;
    }

    private static void entry(ByteArrayOutputStream o, boolean le, int tag, int type, int count, int value) {
        u16(o, le, tag);
        u16(o, le, type);
        u32(o, le, count);
        u32(o, le, value);
    }

    private static void ascii20(ByteArrayOutputStream o, String s) {
        byte[] b = new byte[20];
        for (int i = 0; i < s.length() && i < 19; i++)
            b[i] = (byte) s.charAt(i);
        o.write(b, 0, 20);
    }

    private static void u16(ByteArrayOutputStream o, boolean le, int v) {
        if (le) {
            o.write(v & 0xFF);
            o.write((v >> 8) & 0xFF);
        } else {
            o.write((v >> 8) & 0xFF);
            o.write(v & 0xFF);
        }
    }

    private static void u32(ByteArrayOutputStream o, boolean le, int v) {
        if (le) {
            u16(o, true, v & 0xFFFF);
            u16(o, true, (v >>> 16) & 0xFFFF);
        } else {
            u16(o, false, (v >>> 16) & 0xFFFF);
            u16(o, false, v & 0xFFFF);
        }
    }
}
