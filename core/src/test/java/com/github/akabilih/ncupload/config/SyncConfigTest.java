package com.github.akabilih.ncupload.config;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class SyncConfigTest {
    private static final String PASS = "AbCdE-fGhIj-KlMnO-pQrSt-UvWxY";

    @Test
    public void problemsAndNoPasswordInText() {
        SyncConfig ok = new SyncConfig("https://h", "u", PASS, "/f", "");
        assertNull(ok.problem());
        assertFalse(ok.summary().contains(PASS));
        assertNotNull(new SyncConfig("http://h", "u", "p", "/f", "").problem());
        assertNotNull(new SyncConfig("https://h", "", "p", "/f", "").problem());
        assertNotNull(new SyncConfig("https://h", "u", "", "/f", "").problem());
        assertNotNull(new SyncConfig("https://h", "u", "p", "/", "").problem());
        assertNotNull(new SyncConfig("https://h", "u", "p", "/f", "5/12/2026").problem());
        // http stays http so it is refused, never silently upgraded or used
        assertEquals("http://h", SyncConfig.normalizeUrl("http://h/"));
    }

    @Test
    public void portAndBasePath() {
        SyncConfig c = new SyncConfig(SyncConfig.normalizeUrl("cloud.example.org:8443/nextcloud/index.php/apps/files"),
                "u", "p", "", "");
        assertEquals("https://cloud.example.org:8443/nextcloud", c.url);
        assertEquals("cloud.example.org", c.host());
        assertEquals(8443, c.port());
        assertEquals("cloud.example.org:8443", c.hostHeader());
        assertEquals("/nextcloud", c.basePath());
        assertEquals("https://drive.example.org", SyncConfig.normalizeUrl("drive.example.org/remote.php/dav/files/biel/"));
    }
}
