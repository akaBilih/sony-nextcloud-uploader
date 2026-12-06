package com.github.akabilih.ncupload.status;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.json.Json;
import com.github.akabilih.ncupload.sync.UploadPlan;
import com.github.akabilih.ncupload.sync.UploadRunner;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class StatusTrackerTest {
    private final long[] now = {5000000000L};
    private final StatusTracker t = new StatusTracker("0.5.0", new StatusTracker.Ticker() {
        public long nanos() {
            return now[0];
        }
    });

    private static UploadPlan.Upload upload(String name, long size) {
        UploadPlan.Candidate c = new UploadPlan.Candidate(new File("/card/DCIM/100MSDCF/" + name),
                "DCIM/100MSDCF/" + name, size, 0, "2026-12-05", "JPG");
        return new UploadPlan.Upload(c, "r1", "a1", "biel@x", "Fotos/2026/" + name);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json() {
        return (Map<String, Object>) Json.parse(t.snapshot().toJson());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void runCountersSpeedEtaAndPause() {
        final int[] changes = {0};
        t.setObserver(new StatusTracker.Observer() {
            public void changed() {
                changes[0]++;
            }
        });
        List<UploadPlan.Upload> ups = new ArrayList<UploadPlan.Upload>();
        ups.add(upload("A.JPG", 1000000));
        ups.add(upload("B.JPG", 3000000));
        t.runStarted(ups);
        assertEquals(SyncStatus.State.CONNECTING, t.snapshot().state);
        assertTrue(t.snapshot().busy());

        UploadRunner.Listener l = t.runnerListener(null);
        l.fileStarted(0, 2, ups.get(0));
        now[0] += 1000000000L;
        l.progress(0, 2, ups.get(0), 500000, 1000, 500000, 4000000);
        SyncStatus s = t.snapshot();
        assertEquals(SyncStatus.State.UPLOADING, s.state);
        assertEquals(1, s.currentIndex);
        assertEquals(500000, s.bytesPerSecond);
        assertEquals(7, s.etaSeconds); // 3.5 MB left at 0.5 MB/s
        assertEquals(125, s.runPermille());
        assertEquals(500, s.filePermille());

        now[0] += 1000000000L;
        l.fileDone(0, ups.get(0), UploadRunner.Outcome.UPLOADED);
        t.setPausing(true);
        assertTrue(t.snapshot().pausing);
        l.paused(true);
        s = t.snapshot();
        assertEquals(SyncStatus.State.PAUSED, s.state);
        assertFalse(s.pausing);
        assertTrue(s.busy());
        assertEquals(-1, s.etaSeconds);
        now[0] += 60 * 1000000000L; // a minute paused does not lower the speed
        l.paused(false);
        assertEquals(500000, t.snapshot().bytesPerSecond);

        l.fileStarted(1, 2, ups.get(1));
        l.fileDone(1, ups.get(1), UploadRunner.Outcome.FAILED);
        UploadRunner.Summary sum = new UploadRunner.Summary();
        t.runEnded(sum);
        s = t.snapshot();
        assertEquals(SyncStatus.State.DONE, s.state);
        assertEquals(1, s.uploaded);
        assertEquals(1, s.failed);
        assertEquals(0, s.currentIndex);
        assertTrue(changes[0] >= 8);

        Map<String, Object> j = json();
        assertEquals("done", j.get("state"));
        Map<String, Object> run = (Map<String, Object>) j.get("run");
        assertNull(run.get("current"));
        assertEquals(2L, run.get("doneFiles"));
    }

    @Test
    public void cancelledAndErrorEnds() {
        UploadRunner.Summary s = new UploadRunner.Summary();
        s.stoppedBecause = "cancelled";
        t.runEnded(s);
        assertEquals(SyncStatus.State.STOPPED, t.snapshot().state);
        s.stoppedBecause = "Nextcloud quota is full (507)";
        t.runEnded(s);
        assertEquals(SyncStatus.State.ERROR, t.snapshot().state);
        assertEquals("Nextcloud quota is full (507)", t.snapshot().error);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void pendingByRuleListsEveryRuleAndJsonHasNoSecrets() {
        AppConfig c = new AppConfig();
        c.servers.add(new AppConfig.Server("s1", "Casa", "https://x.example.org"));
        c.accounts.add(new AppConfig.Account("a1", "s1", "biel", "SECRET-PASS"));
        c.rules.add(new AppConfig.Rule("r1", "Viaje", "2026-12-01", "2026-12-31", "a1", "/V"));
        c.rules.add(new AppConfig.Rule("r2", "Todo", "", "", "a1", "/T"));
        List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        files.add(upload("A.JPG", 10).source);
        t.setPlan(UploadPlan.build(files, c, null), c);
        t.setBattery(57, false);
        t.log("one");
        String text = t.snapshot().toJson();
        assertFalse(text.contains("SECRET"));
        Map<String, Object> j = json();
        Map<String, Object> p = (Map<String, Object>) j.get("pending");
        List<Object> byRule = (List<Object>) p.get("byRule");
        assertEquals(2, byRule.size());
        assertEquals(1L, ((Map<String, Object>) byRule.get(0)).get("files"));
        assertEquals(0L, ((Map<String, Object>) byRule.get(1)).get("files"));
        assertEquals(57L, ((Map<String, Object>) j.get("battery")).get("percent"));
        assertEquals("[one]", j.get("logTail").toString());
    }

    @Test
    public void logKeepsTheLast200Lines() {
        for (int i = 0; i < 250; i++)
            t.log("l" + i);
        assertEquals(StatusTracker.LOG_LINES, t.snapshot().logTail.size());
        assertEquals("[l248, l249]", t.logTail(2).toString());
    }
}
