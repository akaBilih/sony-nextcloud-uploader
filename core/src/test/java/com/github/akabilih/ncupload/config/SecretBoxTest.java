package com.github.akabilih.ncupload.config;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SecretBoxTest {
    private static final String PASS = "AbCdE-fGhIj-KlMnO-pQrSt-UvWxY";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void roundtripWithFreshNonceEachTime() throws Exception {
        SecretBox box = SecretBox.loadOrCreate(new File(tmp.getRoot(), "files/KEY.BIN"));
        String a = box.encrypt(PASS);
        String b = box.encrypt(PASS);
        assertTrue(a.startsWith("v1:"));
        assertNotEquals(a, b);
        assertFalse(a.contains(PASS));
        assertEquals(PASS, box.decrypt(a));
        assertEquals(PASS, box.decrypt(b));
        assertEquals("ñ €", box.decrypt(box.encrypt("ñ €")));
    }

    @Test
    public void keyFileIsReusedAnd32Bytes() throws Exception {
        File key = new File(tmp.getRoot(), "KEY.BIN");
        String sealed = SecretBox.loadOrCreate(key).encrypt(PASS);
        assertEquals(32, key.length());
        assertEquals(PASS, SecretBox.loadOrCreate(key).decrypt(sealed));
    }

    @Test
    public void tamperOrOtherKeyIsDetected() throws Exception {
        SecretBox box = SecretBox.loadOrCreate(new File(tmp.getRoot(), "K1"));
        String sealed = box.encrypt(PASS);
        char[] c = sealed.toCharArray();
        int i = 3 + 20; // inside the ciphertext
        c[i] = c[i] == 'A' ? 'B' : 'A';
        expectFail(box, new String(c));
        expectFail(box, sealed.substring(0, sealed.length() - 4));
        expectFail(box, "v1:AAAA");
        expectFail(box, "v1:***");
        expectFail(box, PASS);
        expectFail(SecretBox.loadOrCreate(new File(tmp.getRoot(), "K2")), sealed);
    }

    private static void expectFail(SecretBox box, String s) {
        try {
            box.decrypt(s);
            fail("accepted " + s);
        } catch (IOException expected) {
        }
    }

    @Test
    public void passwordsAreNeverWrittenInClear() throws Exception {
        File dir = tmp.newFolder("private");
        File saved = new File(dir, "config.json");
        File key = new File(dir, "KEY.BIN");
        List<String> msgs = new ArrayList<String>();
        AppConfig c = ConfigStore.load(saved, key, msgs); // nothing saved yet: empty, with a new key
        assertTrue(c.accounts.isEmpty());
        c.servers.add(new AppConfig.Server("s1", "Casa", "https://drive.example.org"));
        c.accounts.add(new AppConfig.Account("a1", "s1", "biel", ""));
        c.setPassword(c.account("a1"), PASS); // as the web UI does: sealed at once
        assertTrue(c.account("a1").appPassword.startsWith("v1:"));
        ConfigStore.save(saved, c);
        String text = ConfigStore.read(saved);
        assertFalse(text.contains(PASS));
        assertTrue(text, text.replace(" ", "").contains("\"apppass\":\"v1:"));

        // Next start: readable with the same key, file untouched
        AppConfig again = ConfigStore.load(saved, key, msgs);
        assertEquals(PASS, again.connection("a1").appPassword);
        assertEquals(text, ConfigStore.read(saved));
        assertFalse(msgs.toString().contains(PASS));
    }

    @Test
    public void lostKeyIsAProblemNotACrash() throws Exception {
        File dir = tmp.newFolder("private");
        File saved = new File(dir, "config.json");
        File key = new File(dir, "KEY.BIN");
        AppConfig c = new AppConfig();
        c.servers.add(new AppConfig.Server("s1", "Casa", "https://drive.example.org"));
        c.accounts.add(new AppConfig.Account("a1", "s1", "biel", PASS));
        c.box = SecretBox.loadOrCreate(key);
        ConfigStore.save(saved, c);
        assertTrue(key.delete());
        AppConfig after = ConfigStore.load(saved, key, new ArrayList<String>());
        assertEquals("", after.connection("a1").appPassword);
        assertTrue(after.problems().toString(), after.problems().toString().contains("cannot be read"));
    }
}
