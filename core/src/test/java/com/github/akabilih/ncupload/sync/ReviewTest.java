package com.github.akabilih.ncupload.sync;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.ledger.Vetoes;
import com.github.akabilih.ncupload.status.StatusTracker;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ReviewTest {
    private static AppConfig config() {
        AppConfig c = new AppConfig();
        c.servers.add(new AppConfig.Server("s1", "Casa", "https://drive.example.org"));
        c.accounts.add(new AppConfig.Account("a1", "s1", "biel", ""));
        c.rules.add(new AppConfig.Rule("r1", "Todo", "2026-01-01", "", "a1", "/Fotos/{yyyy}"));
        c.normalizeProfiles();
        return c;
    }

    private static UploadPlan.Candidate c(String path, long size, String day, String kind) {
        return new UploadPlan.Candidate(new File("/card/" + path), path, size, 1000, day, kind);
    }

    private static List<UploadPlan.Candidate> card() {
        List<UploadPlan.Candidate> l = new ArrayList<UploadPlan.Candidate>();
        l.add(c("DCIM/100MSDCF/DSC00002.ARW", 20, "2026-12-02", "ARW"));
        l.add(c("DCIM/100MSDCF/DSC00001.ARW", 20, "2026-12-01", "ARW"));
        l.add(c("DCIM/100MSDCF/DSC00001.JPG", 5, "2026-12-01", "JPG"));
        l.add(c("DCIM/100MSDCF/DSC00003.JPG", 6, "2026-12-02", "JPG"));
        l.add(c("PRIVATE/M4ROOT/CLIP/C0001.MP4", 90, "2026-12-02", "VIDEO"));
        return l;
    }

    @Test
    public void aRawAndJpegPairIsOneShotWithTheJpegPreview() {
        Review r = Review.of(UploadPlan.build(card(), config(), null, Vetoes.inMemory()));
        assertEquals(4, r.shots.size());
        Review.Shot pair = r.shots.get(0);
        assertEquals("DCIM/100MSDCF/DSC00001", pair.id);
        assertEquals("DSC00001", pair.name);
        assertEquals("2026-12-01", pair.day);
        assertEquals("JPG+ARW", pair.kinds());
        assertEquals(25, pair.bytes);
        assertEquals("JPG", pair.thumbSource().kind);
        assertEquals("ARW", r.shot("DCIM/100MSDCF/DSC00002").thumbSource().kind); // RAW only: the RAW's preview
        assertTrue(r.shot("PRIVATE/M4ROOT/CLIP/C0001").isVideo());
        assertNull(r.shot("PRIVATE/M4ROOT/CLIP/C0001").thumbSource());
        assertEquals(Arrays.asList("2026-12-01", "2026-12-02"), new ArrayList<String>(r.days().keySet()));
        assertEquals(3, r.days().get("2026-12-02")[0]);
    }

    @Test
    public void vetoedFilesAreNotPlannedButStayReviewable() {
        AppConfig config = config();
        Vetoes v = Vetoes.inMemory();
        Review r = Review.of(UploadPlan.build(card(), config, null, v));
        assertEquals(2, r.setVeto(v, Collections.singletonList("DCIM/100MSDCF/DSC00001"), true));

        UploadPlan p = UploadPlan.build(card(), config, null, v);
        assertEquals(3, p.uploads.size());
        assertEquals(2, p.vetoed.size());
        assertEquals(1, p.vetoedShots());
        assertEquals(20 + 6 + 90, p.bytes);
        assertFalse(p.byDay.containsKey("2026-12-01"));
        for (UploadPlan.Upload u : p.uploads)
            assertFalse(u.source.cardPath.contains("DSC00001"));

        Review again = Review.of(p);
        assertEquals(4, again.shots.size());
        assertTrue(again.shot("DCIM/100MSDCF/DSC00001").vetoed);
        assertEquals(1, again.vetoedCount());
        assertEquals(1, again.days().get("2026-12-01")[1]);

        StatusTracker t = new StatusTracker("9.9", null);
        t.setPlan(p, config);
        assertEquals(1, t.snapshot().vetoed);
        assertEquals(3, t.snapshot().pendingFiles);

        // allowed again: back in the plan
        again.setVeto(v, Collections.singletonList("DCIM/100MSDCF/DSC00001"), false);
        assertEquals(5, UploadPlan.build(card(), config, null, v).uploads.size());
        assertEquals(0, v.size());
    }

    @Test
    public void halfAVetoedPairIsNotShownAsVetoed() {
        Vetoes v = Vetoes.inMemory();
        v.set("DCIM/100MSDCF/DSC00001.ARW", 20, 1000, true);
        Review r = Review.of(UploadPlan.build(card(), config(), null, v));
        assertFalse(r.shot("DCIM/100MSDCF/DSC00001").vetoed);
        // vetoing the shot covers the JPEG too
        assertEquals(1, r.setVeto(v, Collections.singletonList("DCIM/100MSDCF/DSC00001"), true));
        assertEquals(2, v.size());
    }

    @Test
    public void aRenamedOrChangedFileIsNoLongerVetoed() {
        Vetoes v = Vetoes.inMemory();
        v.set("DCIM/100MSDCF/DSC00003.JPG", 6, 999, true); // other modification time
        assertEquals(0, UploadPlan.build(card(), config(), null, v).vetoed.size());
    }
}
