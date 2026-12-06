package com.github.akabilih.ncupload.config;

import com.github.akabilih.ncupload.media.ThumbCache;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 0.8.2: "cannot save: ENOSPC" from the phone page. */
public class PrivateSpaceTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static File file(File dir, String name, int bytes) throws IOException {
        dir.mkdirs();
        File f = new File(dir, name);
        FileOutputStream o = new FileOutputStream(f);
        o.write(new byte[bytes]);
        o.close();
        return f;
    }

    @Test
    public void describesTheAppFolderAndItsBigFiles() throws Exception {
        File app = tmp.newFolder("pkg");
        file(new File(app, "files"), "config.json", 3000);
        file(new File(app, "cache/thumbs"), "a.jpg", 4000);
        file(new File(app, "cache/thumbs"), "b.jpg", 70 * 1024);
        file(new File(app, "lib"), "libx.so", 999999); // the app's native code: not counted
        List<String> l = PrivateSpace.describe(app);
        assertEquals("app folder 76 KB: cache 73 KB (2 files), files 2 KB (1 files)", l.get(0));
        assertEquals("  big: cache" + File.separator + "thumbs" + File.separator + "b.jpg 70 KB", l.get(1));
        assertEquals(2, l.size());
    }

    @Test
    public void oldLogsInsideGoSettingsAndLedgerStay() throws Exception {
        File files = tmp.newFolder("files");
        file(files, "LOG.TXT", 5000);
        file(files, "STAGE1.TXT", 100);
        file(files, "SHOT001.PNG", 900);
        file(files, "config.json", 10);
        file(files, "KEY.BIN", 32);
        file(files, "LEDGER.JSN", 40);
        file(files, "vetoes.json", 2);
        assertEquals(6000, PrivateSpace.deleteOldReports(files));
        List<String> left = new ArrayList<String>();
        for (File k : files.listFiles())
            left.add(k.getName());
        java.util.Collections.sort(left);
        assertEquals("[KEY.BIN, LEDGER.JSN, config.json, vetoes.json]", left.toString());
    }

    @Test
    public void deletesOnlyTempFiles() throws Exception {
        File files = tmp.newFolder("files");
        file(files, "config.json", 10);
        file(files, "config.json.tmp", 100);
        file(files, "config.TMP", 50);
        file(new File(files, "sub"), "x.jpg.tmp", 7);
        assertEquals(157, PrivateSpace.deleteTemps(files));
        assertTrue(new File(files, "config.json").isFile());
        assertEquals(1, files.listFiles().length - 1); // config.json and the empty sub folder
    }

    @Test
    public void humanSizes() {
        assertEquals("512 B", PrivateSpace.human(512));
        assertEquals("12 KB", PrivateSpace.human(12 * 1024 + 5));
        assertEquals("3.5 MB", PrivateSpace.human(3584L * 1024));
    }

    @Test
    public void previewCacheCanBeEmptied() throws Exception {
        File dir = tmp.newFolder("thumbs");
        file(dir, "a.jpg", 4000);
        file(dir, "b.jpg", 1000);
        ThumbCache c = new ThumbCache(dir);
        assertEquals(5000, c.usage()[0]);
        assertEquals(2, c.usage()[1]);
        assertEquals(5000, c.clear());
        assertEquals(0, dir.listFiles().length);
    }

    @Test
    public void aFailedSaveKeepsTheOldSettingsAndLeavesNoTempFile() throws Exception {
        File dir = tmp.newFolder("files");
        File saved = new File(dir, "config.json");
        ConfigStore.writeAtomic(saved, "{\"old\":1}");
        // the temp file cannot be written (a folder is in the way): like ENOSPC, the write fails
        File blocker = new File(dir, "config.TMP");
        assertTrue(blocker.mkdir());
        file(blocker, "x", 1);
        try {
            ConfigStore.writeAtomic(saved, "{\"new\":1}");
            assertTrue("should fail", false);
        } catch (IOException expected) {
            // ok
        }
        assertEquals("{\"old\":1}", ConfigStore.read(saved));
    }

    @Test
    public void replacesAnExistingFileWithoutTempOrBackupLeft() throws Exception {
        File dir = tmp.newFolder("card");
        File f = new File(dir, "CONFIG.JSN");
        ConfigStore.writeAtomic(f, "one");
        ConfigStore.writeAtomic(f, "two");
        assertEquals("two", ConfigStore.read(f));
        List<String> names = new ArrayList<String>();
        for (File k : dir.listFiles())
            names.add(k.getName());
        assertEquals("[CONFIG.JSN]", names.toString());
    }
}
