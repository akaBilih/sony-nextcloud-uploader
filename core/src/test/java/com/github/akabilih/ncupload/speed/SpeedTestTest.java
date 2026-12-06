package com.github.akabilih.ncupload.speed;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SpeedTestTest {
    /** Every BouncyCastle cipher the speed test uses runs; on a desktop JVM the platform ones exist too. */
    @Test
    public void cryptoBenchmarksRun() {
        List<String> out = new ArrayList<String>();
        SpeedTest.crypto(256 * 1024, out);
        for (String l : out)
            assertFalse(l, l.contains("FAILED"));
        assertTrue(out.toString(), out.get(0).startsWith("BC ChaCha20-Poly1305: ") && out.get(0).contains("MB/s"));
        assertTrue(out.size() >= 5);
    }

    @Test(expected = IllegalArgumentException.class)
    public void uploadOnlyIntoSpeedtestFolder() {
        SpeedTest.upload("x", null, new java.io.File("x"), "Photos", "Photos/x.jpg");
    }
}
