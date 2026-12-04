package com.github.akabilih.ncupload.net;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CertificateValidatorTest {
    @Test
    public void exactNames() {
        assertTrue(CertificateValidator.matches("cloud.example.org", "cloud.example.org"));
        assertTrue(CertificateValidator.matches("Cloud.Example.org.", "cloud.example.org"));
        assertFalse(CertificateValidator.matches("example.org", "cloud.example.org"));
    }

    @Test
    public void wildcards() {
        assertTrue(CertificateValidator.matches("*.example.org", "cloud.example.org"));
        assertFalse(CertificateValidator.matches("*.example.org", "a.b.example.org"));
        assertFalse(CertificateValidator.matches("*.example.org", "example.org"));
        assertFalse(CertificateValidator.matches("*.org", "example.org"));
        assertFalse(CertificateValidator.matches("c*.example.org", "cloud.example.org"));
    }

    @Test
    public void bundledRootsLoad() throws Exception {
        TrustStore ts = TrustStore.letsEncrypt();
        assertTrue(ts.getAnchors().size() == 2);
        assertTrue(TrustStore.bundled().getAnchors().size() == 4);
    }
}
