package com.github.akabilih.ncupload.config;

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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AppConfigTest {
    private static final String PASS = "AbCdE-fGhIj-KlMnO-pQrSt-UvWxY";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static AppConfig twoRules() {
        AppConfig c = new AppConfig();
        c.servers.add(new AppConfig.Server("s1", "Casa", "https://drive.example.org"));
        c.accounts.add(new AppConfig.Account("a1", "s1", "biel", PASS));
        c.accounts.add(new AppConfig.Account("a2", "s1", "family", PASS));
        // Holiday first (it wins where they overlap), then an open-ended catch-all
        c.rules.add(new AppConfig.Rule("r1", "Menorca", "2026-08-01", "2026-08-15", "a2", "/Vacaciones/Menorca {yyyy}", "JPG"));
        c.rules.add(new AppConfig.Rule("r2", "Todo", "2026-01-01", "", "a1", "/Fotos/{yyyy}/{yyyy-MM-dd}"));
        return c;
    }

    @Test
    public void datesAreInclusiveAndOpenEndKeepsMatching() {
        AppConfig.Rule r = new AppConfig.Rule("r", "x", "2026-12-01", "2026-12-05", "a", "/F");
        assertTrue(r.matches("2026-12-01", "JPG"));
        assertTrue(r.matches("2026-12-05", "ARW"));
        assertFalse(r.matches("2026-11-30", "JPG"));
        assertFalse(r.matches("2026-12-06", "JPG"));
        AppConfig.Rule open = new AppConfig.Rule("o", "x", "2026-12-01", "", "a", "/F");
        assertTrue(open.matches("2031-01-01", "VIDEO"));
        AppConfig.Rule all = new AppConfig.Rule("o", "x", "", "", "a", "/F");
        assertTrue(all.matches("1999-01-01", "JPG"));
        assertFalse(all.matches(null, "JPG"));
        all.enabled = false;
        assertFalse(all.matches("2026-12-01", "JPG"));
    }

    @Test
    public void firstMatchingRuleWinsAndKindsFilter() {
        AppConfig c = twoRules();
        assertEquals("r1", c.ruleFor("2026-08-10", "JPG").id);
        assertEquals("r2", c.ruleFor("2026-08-10", "ARW").id); // r1 is JPG only
        assertEquals("r2", c.ruleFor("2026-08-16", "JPG").id);
        assertNull(c.ruleFor("2025-12-31", "JPG"));
        assertEquals("family@drive.example.org", c.accountKey("a2"));
    }

    @Test
    public void templates() {
        assertEquals("Fotos/2026/2026-12-05", AppConfig.expand("/Fotos/{yyyy}/{yyyy-MM-dd}/", "2026-12-05", "JPG"));
        assertEquals("Vacaciones/Menorca 26/12/05/arw", AppConfig.expand("Vacaciones//Menorca {yy}/{MM}/{dd}/{kind}", "2026-12-05", "ARW"));
        assertNull(AppConfig.templateProblem("/Fotos/{yyyy}/{yyyy-MM-dd}"));
        assertNotNull(AppConfig.templateProblem("/Fotos/{year}"));
        assertNotNull(AppConfig.templateProblem("/Fotos/../x"));
        assertNotNull(AppConfig.templateProblem("/"));
        assertNotNull(AppConfig.templateProblem("/a:b"));
    }

    @Test
    public void problemsNeverShowPasswords() {
        AppConfig c = twoRules();
        assertTrue(c.problems().toString(), c.problems().isEmpty());
        assertFalse(c.describe().toString().contains(PASS));
        assertTrue(c.describe().toString().contains("app password set"));
        c.rules.add(new AppConfig.Rule("r3", "bad", "2026-12-05", "2026-12-01", "zz", "/{x}"));
        c.accounts.get(0).appPassword = "";
        String p = c.problems().toString();
        assertTrue(p, p.contains("start date is after the end date"));
        assertTrue(p, p.contains("its account is missing"));
        assertTrue(p, p.contains("unknown {token}"));
        assertTrue(p, p.contains("app password not set"));
        assertFalse(p.contains(PASS));
    }

    @Test
    public void jsonRoundTrip() {
        AppConfig c = twoRules();
        c.rules.get(0).enabled = false;
        c.normalizeProfiles();
        AppConfig back = AppConfig.fromJson(c.toJson());
        assertEquals(c.toJson(), back.toJson());
        assertEquals(PASS, back.account("a2").appPassword);
        assertEquals("[JPG]", back.rule("r1").kinds.toString());
        assertFalse(back.rule("r1").enabled);
    }

    private static AppConfig twoAccounts() {
        AppConfig c = twoRules();
        c.normalizeProfiles();
        return c;
    }

    /** 0.8.4: an account switched off is not offered, its rules do not run, nothing of it is deleted. */
    @Test
    public void switchedOffAccount() {
        AppConfig c = twoAccounts();
        assertEquals(2, c.profiles.size());
        assertEquals("a1", c.activeProfile().id);
        c.account("a1").enabled = false;
        c.normalizeProfiles();
        assertEquals(1, c.profiles.size());
        assertEquals("a2", c.activeProfile().id); // the active one was switched off: the first one left
        assertEquals("r1", c.ruleFor("2026-08-10", "JPG").id);
        assertNull(c.ruleFor("2026-08-16", "JPG")); // r2 belongs to a1: not used
        assertTrue(c.problems().toString(), c.problems().isEmpty());
        // Saved and read back: still off, with its password and rule
        AppConfig back = AppConfig.fromJson(c.toJson());
        assertFalse(back.account("a1").enabled);
        assertEquals(PASS, back.account("a1").appPassword);
        assertEquals(2, back.rules.size());
        assertEquals("a2", back.activeProfile().id);
        assertTrue(c.toJson().contains("\"enabled\": false") || c.toJson().contains("\"enabled\":false"));
        // Switched on again: offered again, the active account stays where it is
        back.account("a1").enabled = true;
        back.normalizeProfiles();
        assertEquals(2, back.profiles.size());
        assertEquals("a2", back.activeProfile().id);
    }

    @Test
    public void everyAccountSwitchedOff() {
        AppConfig c = twoAccounts();
        c.account("a1").enabled = false;
        c.account("a2").enabled = false;
        c.account("a2").appPassword = ""; // a problem of a switched-off account does not count
        c.normalizeProfiles();
        assertTrue(c.noAccountEnabled());
        assertNull(c.activeProfile());
        assertTrue(c.activeRules().isEmpty());
        assertNull(c.ruleFor("2026-08-10", "JPG"));
        assertEquals("[no account enabled]", c.problems().toString());
        assertEquals("", c.activeProfile);
    }

    @Test
    public void rulesBelongToTheirAccount() {
        // Rules without profileId: each belongs to its account
        String v05 = "{\"version\":2,\"servers\":[{\"id\":\"s1\",\"name\":\"Casa\",\"url\":\"https://drive.example.org\"}],"
                + "\"accounts\":[{\"id\":\"a1\",\"serverId\":\"s1\",\"user\":\"biel\",\"name\":\"Biel\",\"apppass\":\"x\"}],"
                + "\"rules\":[{\"id\":\"r1\",\"name\":\"Todo\",\"dateFrom\":\"\",\"dateTo\":\"\",\"kinds\":[\"JPG\"],\"accountId\":\"a1\",\"folder\":\"/F\"}]}";
        AppConfig c = AppConfig.fromJson(v05);
        assertEquals(1, c.profiles.size());
        assertEquals("a1", c.activeProfile().id);
        assertEquals("Biel", c.profileName(c.activeProfile()));
        assertEquals("a1", c.rules.get(0).profileId);
        assertEquals("r1", c.ruleFor("2026-12-05", "JPG").id);
        AppConfig back = AppConfig.fromJson(c.toJson());
        assertEquals("a1", back.activeProfile().id);
        // An empty install: no account, so nobody to choose yet
        AppConfig empty = AppConfig.fromJson("{\"version\":2}");
        assertEquals(0, empty.profiles.size());
        assertNull(empty.activeProfile());
        assertTrue(empty.problems().contains("no rule configured"));
    }

    @Test
    public void activeAccountIsADeviceOptionAndFallsBack() {
        AppConfig c = twoAccounts();
        c.activeProfile = "a2";
        c.normalizeProfiles();
        assertEquals("r1", c.ruleFor("2026-08-10", "JPG").id);
        c.activeProfile = "a1";
        assertEquals("r2", c.ruleFor("2026-08-10", "JPG").id);
        // Kept when the phone saves; a deleted one falls back to the first
        AppConfig other = new AppConfig();
        other.copyDeviceFrom(c);
        assertEquals("a1", other.activeProfile);
        c.accounts.remove(0);
        c.rules.remove(1);
        c.normalizeProfiles();
        assertEquals("a2", c.activeProfile().id);
    }

    @Test
    public void screenOffIsOffByDefault() {
        assertFalse(new AppConfig().panelOff);
        assertFalse(AppConfig.fromJson("{\"version\":2}").panelOff);
        AppConfig c = new AppConfig();
        c.panelOff = true;
        assertTrue(AppConfig.fromJson(c.toJson()).panelOff);
    }

    @Test
    public void twoUploadsAtATimeByDefaultOneOrTwoOnly() {
        assertEquals(2, new AppConfig().parallel);
        assertEquals(2, AppConfig.fromJson("{\"version\":2,\"device\":{\"parallel\":7}}").parallel);
        AppConfig c = new AppConfig();
        c.parallel = 1;
        assertEquals(1, AppConfig.fromJson(c.toJson()).parallel);
    }

    @Test
    public void uploadOrderIsByDateUnlessJpgFirstIsSaved() {
        assertEquals("date", new AppConfig().uploadOrder);
        assertEquals("date", AppConfig.fromJson("{\"version\":2,\"device\":{\"uploadOrder\":\"odd\"}}").uploadOrder);
        AppConfig c = new AppConfig();
        c.uploadOrder = AppConfig.ORDER_JPG_FIRST;
        assertEquals("jpgFirst", AppConfig.fromJson(c.toJson()).uploadOrder);
    }
}
