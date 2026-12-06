package com.github.akabilih.ncupload.ledger;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VetoesTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void vetoesSurviveARestartAndAreKeyedBySizeAndTime() throws Exception {
        File f = new File(tmp.getRoot(), "app/vetoes.json");
        Vetoes v = Vetoes.load(f);
        assertEquals(0, v.size());
        assertTrue(v.set("DCIM/100MSDCF/DSC00001.JPG", 5, 7, true));
        assertFalse(v.set("DCIM/100MSDCF/DSC00001.JPG", 5, 7, true)); // already
        v.set("DCIM/100MSDCF/DSC00002.JPG", 6, 8, true);
        v.save();
        v.save(); // over an existing file

        Vetoes again = Vetoes.load(f);
        assertEquals(2, again.size());
        assertTrue(again.contains("DCIM/100MSDCF/DSC00001.JPG", 5, 7));
        assertFalse(again.contains("DCIM/100MSDCF/DSC00001.JPG", 5, 9)); // another file with the same name
        assertTrue(again.set("DCIM/100MSDCF/DSC00001.JPG", 5, 7, false));
        again.save();
        assertEquals(1, Vetoes.load(f).size());
        assertFalse(new File(f.getPath() + ".tmp").exists());
    }

    @Test
    public void aDamagedListIsAnEmptyList() throws Exception {
        File f = tmp.newFile("vetoes.json");
        FileOutputStream out = new FileOutputStream(f);
        out.write("{\"vetoed\": [\"a|1|2\", ".getBytes("UTF-8"));
        out.close();
        assertEquals(0, Vetoes.load(f).size());
        Vetoes mem = Vetoes.inMemory();
        mem.set("a", 1, 2, true);
        mem.save(); // nowhere, no error
        assertEquals(1, mem.size());
    }
}
