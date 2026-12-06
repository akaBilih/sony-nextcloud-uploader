package com.github.akabilih.ncupload.config;

import com.github.akabilih.ncupload.json.Json;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ConfigStoreTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** Biel's settings as 0.8.2/0.8.3 write them: two accounts, one rule, a1 active. */
    private static final String CURRENT = "{\"version\":2,\"servers\":[{\"id\":\"s1\",\"name\":\"Casa\",\"url\":\"https://drive.example.org\"}],"
            + "\"accounts\":[{\"id\":\"a1\",\"serverId\":\"s1\",\"user\":\"alex\",\"apppass\":\"x\"},"
            + "{\"id\":\"a2\",\"serverId\":\"s1\",\"user\":\"sam\",\"name\":\"Sam\",\"apppass\":\"y\"}],"
            + "\"rules\":[{\"id\":\"r1\",\"name\":\"Todo\",\"enabled\":true,\"dateFrom\":\"\",\"dateTo\":\"\",\"kinds\":[\"JPG\"],"
            + "\"accountId\":\"a1\",\"folder\":\"/F\",\"profileId\":\"a1\"}],"
            + "\"device\":{\"tlsMode\":\"auto\",\"uploadOrder\":\"date\",\"parallel\":2,\"dimAfterSeconds\":20,"
            + "\"screenOff\":false,\"activeProfile\":\"a1\",\"someFutureKey\":1}}";

    /** Upgrading the app: a file in the current format is read as it is and never rewritten on load. */
    @Test
    public void currentFileLoadsUnchanged() throws Exception {
        File saved = tmp.newFile("config.json");
        ConfigStore.write(saved, CURRENT);
        List<String> msgs = new ArrayList<String>();
        AppConfig c = ConfigStore.load(saved, msgs);
        assertTrue(msgs.toString(), msgs.isEmpty());
        assertEquals(CURRENT, ConfigStore.read(saved)); // load wrote nothing
        assertEquals(2, c.profiles.size());
        assertEquals("a1", c.activeProfile().id);
        assertEquals("Sam", c.profileName(c.profile("a2")));
        // What it saves reads back the same
        ConfigStore.save(saved, c);
        String text = ConfigStore.read(saved);
        assertEquals(text, ConfigStore.load(saved, msgs).toJson());
        assertEquals(text, c.toJson());
    }

    /** 0.8.4: the account label set from the phone is still there after a restart (it once came back as the user name). */
    @Test
    @SuppressWarnings("unchecked")
    public void labelSetFromThePhoneSurvivesARestart() throws Exception {
        File saved = tmp.newFile("config.json");
        ConfigStore.write(saved, CURRENT);
        List<String> msgs = new ArrayList<String>();
        AppConfig cur = ConfigStore.load(saved, msgs);
        // What the page sends: GET /api/config, the label changed, PUT
        Map<String, Object> body = (Map<String, Object>) Json.parse(ConfigJson.toPublicJson(cur));
        ((Map<String, Object>) ((List<Object>) body.get("accounts")).get(0)).put("name", "Biel");
        AppConfig next = ConfigJson.apply(cur, Json.write(body));
        assertEquals("[account changed (name): alex [a1]]", ConfigJson.changes(cur, next).toString());
        ConfigStore.save(saved, next);

        AppConfig back = ConfigStore.load(saved, msgs);
        assertEquals("Biel", back.account("a1").name);
        assertEquals("Biel", back.profileName(back.profile("a1")));
        assertEquals("Biel", back.profileName(back.activeProfile()));
        assertEquals("Sam", back.profileName(back.profile("a2")));
        assertTrue(ConfigStore.summary(saved, back).contains("Biel [a1] (1 rule, active)"));
        // Loaded twice more: still Biel, and the file is not touched
        String text = ConfigStore.read(saved);
        assertEquals("Biel", ConfigStore.load(saved, msgs).account("a1").displayName());
        assertEquals(text, ConfigStore.read(saved));
        assertTrue(msgs.toString(), msgs.isEmpty());
    }

    /** 0.8.4: an account switched off from the phone stays off, keeps its password and rules, and is not offered. */
    @Test
    @SuppressWarnings("unchecked")
    public void accountSwitchedOffFromThePhone() throws Exception {
        File saved = tmp.newFile("config.json");
        ConfigStore.write(saved, CURRENT);
        List<String> msgs = new ArrayList<String>();
        AppConfig cur = ConfigStore.load(saved, msgs);
        Map<String, Object> body = (Map<String, Object>) Json.parse(ConfigJson.toPublicJson(cur));
        Map<String, Object> a1 = (Map<String, Object>) ((List<Object>) body.get("accounts")).get(0);
        assertEquals(Boolean.TRUE, a1.get("enabled"));
        a1.put("enabled", false);
        AppConfig next = ConfigJson.apply(cur, Json.write(body));
        assertEquals("[account disabled: alex [a1]]", ConfigJson.changes(cur, next).toString());
        ConfigStore.save(saved, next);

        AppConfig back = ConfigStore.load(saved, msgs);
        assertFalse(back.account("a1").enabled);
        assertEquals("x", back.account("a1").appPassword); // kept
        assertEquals(1, back.rules.size()); // kept
        assertEquals(1, back.profiles.size()); // only Sam is offered
        assertEquals("a2", back.activeProfile().id); // the active one was switched off: the first one left
        assertNull(back.ruleFor("2026-12-05", "JPG")); // a1's rule does not run
        assertTrue(back.describe().toString(), back.describe().toString().contains("(switched off)"));
        // The phone page still lists it (to switch it on again)
        Map<String, Object> pub = (Map<String, Object>) Json.parse(ConfigJson.toPublicJson(back));
        assertEquals(2, ((List<Object>) pub.get("accounts")).size());
        assertEquals(1, ((List<Object>) pub.get("profiles")).size());
    }
}
