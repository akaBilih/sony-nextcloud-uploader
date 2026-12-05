package com.github.akabilih.ncupload.ledger;

import com.github.akabilih.ncupload.json.Json;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class LedgerTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void savesAndLoads() throws IOException {
        File f = new File(tmp.getRoot(), "NextcloudSync/ledger.json");
        Ledger l = Ledger.load(f);
        assertEquals(0, l.size());
        l.add(new Ledger.Entry("DCIM/100MSDCF/DSC00001.ARW", 41000000, 1796400000000L, "biel@drive", "Camera/x.ARW", "2026-12-05 12:00:00"));
        l.save();
        l.add(new Ledger.Entry("DCIM/100MSDCF/DSC00001.JPG", 9000000, 1796400000000L, "biel@drive", "Camera/x.JPG", "2026-12-05 12:00:01"));
        l.save();
        assertFalse(new File(f.getPath() + ".tmp").exists());
        assertFalse(new File(f.getPath() + ".bak").exists());

        Ledger again = Ledger.load(f);
        assertEquals(2, again.size());
        assertTrue(again.contains("DCIM/100MSDCF/DSC00001.ARW", 41000000, 1796400000000L, "biel@drive"));
        assertFalse(again.contains("DCIM/100MSDCF/DSC00001.ARW", 41000000, 1796400000000L, "other@drive"));
        assertFalse(again.contains("DCIM/100MSDCF/DSC00001.ARW", 41000001, 1796400000000L, "biel@drive"));
    }

    @Test
    public void fallsBackToTheBackupAfterACrash() throws IOException {
        File f = new File(tmp.getRoot(), "ledger.json");
        Ledger l = Ledger.load(f);
        l.add(new Ledger.Entry("a", 1, 2, "acc", "r", "t"));
        l.save();
        // Crash between "move old to .bak" and "move new into place":
        assertTrue(f.renameTo(new File(f.getPath() + ".bak")));
        assertEquals(1, Ledger.load(f).size());
    }

    @Test
    public void refusesToStartOverOnACorruptLedger() throws IOException {
        File f = new File(tmp.getRoot(), "ledger.json");
        FileOutputStream out = new FileOutputStream(f);
        out.write("{\"entries\": [ {\"path\": ".getBytes("UTF-8"));
        out.close();
        try {
            Ledger.load(f);
            fail("a corrupt ledger must not silently become empty");
        } catch (IOException e) {
            // expected
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void jsonRoundTrip() {
        String text = "{\"a\": [1, 2.5, -3, true, false, null, \"x\\\"y\\\\z\\n\\u00f1\"], \"b\": {}, \"c\": []}";
        Map<String, Object> m = (Map<String, Object>) Json.parse(text);
        List<Object> a = (List<Object>) m.get("a");
        assertEquals(1L, a.get(0));
        assertEquals(2.5, a.get(1));
        assertEquals(-3L, a.get(2));
        assertEquals(Boolean.TRUE, a.get(3));
        assertEquals(null, a.get(5));
        assertEquals("x\"y\\z\nñ", a.get(6));
        assertEquals(m, Json.parse(Json.write(m)));
    }
}
