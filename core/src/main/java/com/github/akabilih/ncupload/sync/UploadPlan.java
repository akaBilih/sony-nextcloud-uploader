package com.github.akabilih.ncupload.sync;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.ledger.Ledger;
import com.github.akabilih.ncupload.ledger.Vetoes;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Decides which files of the card go up, and where: each file goes to the account and folder of the first
 * enabled rule that matches its capture day and kind ({@link AppConfig#ruleFor}). Files that are empty, have no
 * date, match no rule or are already in the ledger for that account and remote path are counted and skipped.
 * Files the user vetoed ({@link Vetoes}) are kept apart in {@link #vetoed}, so they can be allowed again.
 */
public final class UploadPlan {
    /** A photo or video on the card, as the scanner found it. */
    public static final class Candidate {
        public final File file;
        /** Path relative to the card root, e.g. "DCIM/100MSDCF/DSC00054.ARW" (part of the ledger key). */
        public final String cardPath;
        public final long size;
        public final long mtimeMs;
        /** "yyyy-MM-dd" capture day in camera local time, or null if unknown. */
        public final String day;
        /** "JPG", "ARW" or "VIDEO" ({@link AppConfig#KINDS}). */
        public final String kind;

        public Candidate(File file, String cardPath, long size, long mtimeMs, String day, String kind) {
            this.file = file;
            this.cardPath = cardPath;
            this.size = size;
            this.mtimeMs = mtimeMs;
            this.day = day;
            this.kind = kind;
        }
    }

    public static final class Upload {
        public final Candidate source;
        public final String ruleId;
        public final String accountId;
        /** Ledger account key, "user@host". */
        public final String accountKey;
        /** Relative to the account's files root, e.g. "Fotos/2026/2026-12-05/DSC00054.ARW". */
        public final String remote;

        public Upload(Candidate source, String ruleId, String accountId, String accountKey, String remote) {
            this.source = source;
            this.ruleId = ruleId;
            this.accountId = accountId;
            this.accountKey = accountKey;
            this.remote = remote;
        }

        public String remoteFolder() {
            int slash = remote.lastIndexOf('/');
            return slash < 0 ? "" : remote.substring(0, slash);
        }
    }

    /** Pending files and bytes for one rule or one day. */
    public static final class Count {
        public int files;
        public long bytes;

        void add(long size) {
            files++;
            bytes += size;
        }
    }

    public final List<Upload> uploads = new ArrayList<Upload>();
    /** What would go up but the user said no to ("No subir"), in card order. */
    public final List<Upload> vetoed = new ArrayList<Upload>();
    /** Pending per rule id, in rule order. */
    public final Map<String, Count> byRule = new LinkedHashMap<String, Count>();
    /** Pending per capture day, oldest first. */
    public final Map<String, Count> byDay = new TreeMap<String, Count>();
    public int noRule;
    public int alreadyUploaded;
    public int empty;
    public int unknownDate;
    public long bytes;

    /** Vetoed shots: a RAW+JPEG pair counts once. */
    public int vetoedShots() {
        Set<String> s = new HashSet<String>();
        for (Upload u : vetoed)
            s.add(shotId(u.source.cardPath));
        return s.size();
    }

    /** One shot: the card path without its extension, so "DSC00054.JPG" and "DSC00054.ARW" are the same shot. */
    public static String shotId(String cardPath) {
        int slash = cardPath.lastIndexOf('/');
        int dot = cardPath.lastIndexOf('.');
        return dot > slash ? cardPath.substring(0, dot) : cardPath;
    }

    /**
     * The order files are sent in (device.uploadOrder, 0.7.9): "date" keeps the card's date order; "jpgFirst" sends
     * every JPG first, then the ARW files, then the videos, each group still in date order.
     */
    public static List<Upload> ordered(List<Upload> uploads, String order) {
        List<Upload> out = new java.util.ArrayList<Upload>(uploads);
        if (AppConfig.ORDER_JPG_FIRST.equals(order))
            java.util.Collections.sort(out, new java.util.Comparator<Upload>() { // stable: keeps date order
                public int compare(Upload a, Upload b) {
                    return rank(a.source.kind) - rank(b.source.kind);
                }
            });
        return out;
    }

    private static int rank(String kind) {
        return "JPG".equals(kind) ? 0 : "ARW".equals(kind) ? 1 : 2;
    }

    public static UploadPlan build(List<Candidate> files, AppConfig config, Ledger ledger) {
        return build(files, config, ledger, null);
    }

    public static UploadPlan build(List<Candidate> files, AppConfig config, Ledger ledger, Vetoes vetoes) {
        UploadPlan p = new UploadPlan();
        for (AppConfig.Rule r : config.activeRules())
            p.byRule.put(r.id, new Count());
        Set<String> names = new HashSet<String>();
        for (Candidate c : files) {
            if (c.day == null) {
                p.unknownDate++;
                continue;
            }
            if (c.size <= 0) {
                p.empty++;
                continue;
            }
            AppConfig.Rule rule = config.ruleFor(c.day, c.kind);
            if (rule == null || config.account(rule.accountId) == null) {
                p.noRule++;
                continue;
            }
            String key = config.accountKey(rule.accountId);
            String base = AppConfig.expand(rule.folderTemplate, c.day, c.kind);
            String remote = base + "/" + c.file.getName();
            // Same name in two card folders going to one folder (the camera's counter went round): keep both.
            if (!names.add(key + "|" + remote.toLowerCase(Locale.US)) && c.file.getParentFile() != null) {
                remote = base + "/" + c.file.getParentFile().getName() + "_" + c.file.getName();
                names.add(key + "|" + remote.toLowerCase(Locale.US));
            }
            if (ledger != null && ledger.contains(c.cardPath, c.size, c.mtimeMs, key, remote)) {
                p.alreadyUploaded++;
                continue;
            }
            if (vetoes != null && vetoes.contains(c.cardPath, c.size, c.mtimeMs)) {
                p.vetoed.add(new Upload(c, rule.id, rule.accountId, key, remote));
                continue;
            }
            p.uploads.add(new Upload(c, rule.id, rule.accountId, key, remote));
            p.bytes += c.size;
            p.byRule.get(rule.id).add(c.size);
            Count d = p.byDay.get(c.day);
            if (d == null)
                p.byDay.put(c.day, d = new Count());
            d.add(c.size);
        }
        return p;
    }
}
