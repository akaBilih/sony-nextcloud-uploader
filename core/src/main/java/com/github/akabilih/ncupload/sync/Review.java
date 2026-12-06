package com.github.akabilih.ncupload.sync;

import com.github.akabilih.ncupload.ledger.Vetoes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The pending photos of the plan as the user reviews them: one {@link Shot} per capture, so a RAW+JPEG pair with the
 * same name is one tile and is vetoed or allowed together. Ordered by day, then card path.
 */
public final class Review {
    public static final class Shot {
        /** The card path without extension ({@link UploadPlan#shotId}). */
        public final String id;
        /** The file name without extension, e.g. "DSC00054". */
        public final String name;
        public final String day;
        /** The files of the shot: JPEG first, then RAW, then video. */
        public final List<UploadPlan.Candidate> files = new ArrayList<UploadPlan.Candidate>();
        public long bytes;
        /** True when every file of the shot is vetoed. */
        public boolean vetoed;

        Shot(String id, String day) {
            this.id = id;
            int slash = id.lastIndexOf('/');
            this.name = id.substring(slash + 1);
            this.day = day;
        }

        /** The file whose embedded preview to show: the JPEG if there is one, else the RAW; null for a video. */
        public UploadPlan.Candidate thumbSource() {
            for (UploadPlan.Candidate c : files)
                if (!c.kind.equals("VIDEO"))
                    return c;
            return null;
        }

        public boolean isVideo() {
            return thumbSource() == null;
        }

        /** "JPG", "ARW", "JPG+ARW", "VIDEO". */
        public String kinds() {
            StringBuilder b = new StringBuilder();
            for (UploadPlan.Candidate c : files) {
                if (b.length() > 0)
                    b.append('+');
                b.append(c.kind);
            }
            return b.toString();
        }
    }

    public final List<Shot> shots;

    private Review(List<Shot> shots) {
        this.shots = Collections.unmodifiableList(shots);
    }

    public static Review of(UploadPlan plan) {
        Map<String, Shot> byId = new LinkedHashMap<String, Shot>();
        Map<String, int[]> vetoedFiles = new LinkedHashMap<String, int[]>();
        add(byId, vetoedFiles, plan.uploads, false);
        add(byId, vetoedFiles, plan.vetoed, true);
        List<Shot> list = new ArrayList<Shot>(byId.values());
        for (Shot s : list) {
            int[] v = vetoedFiles.get(s.id);
            s.vetoed = v != null && v[0] == s.files.size();
            Collections.sort(s.files, new Comparator<UploadPlan.Candidate>() {
                public int compare(UploadPlan.Candidate a, UploadPlan.Candidate b) {
                    return rank(a.kind) - rank(b.kind);
                }
            });
        }
        Collections.sort(list, new Comparator<Shot>() {
            public int compare(Shot a, Shot b) {
                int d = a.day.compareTo(b.day);
                return d != 0 ? d : a.id.compareTo(b.id);
            }
        });
        return new Review(list);
    }

    private static void add(Map<String, Shot> byId, Map<String, int[]> vetoedFiles, List<UploadPlan.Upload> ups,
                            boolean vetoed) {
        for (UploadPlan.Upload u : ups) {
            String id = UploadPlan.shotId(u.source.cardPath);
            Shot s = byId.get(id);
            if (s == null)
                byId.put(id, s = new Shot(id, u.source.day));
            // the pair could straddle midnight in its dates: the shot keeps the earliest day
            else if (u.source.day.compareTo(s.day) < 0) {
                Shot n = new Shot(id, u.source.day);
                n.files.addAll(s.files);
                n.bytes = s.bytes;
                byId.put(id, s = n);
            }
            s.files.add(u.source);
            s.bytes += u.source.size;
            if (vetoed) {
                int[] v = vetoedFiles.get(id);
                if (v == null)
                    vetoedFiles.put(id, v = new int[1]);
                v[0]++;
            }
        }
    }

    private static int rank(String kind) {
        return kind.equals("JPG") ? 0 : kind.equals("VIDEO") ? 2 : 1;
    }

    public Shot shot(String id) {
        for (Shot s : shots)
            if (s.id.equals(id))
                return s;
        return null;
    }

    /** Number of shots per day, in day order (for the camera's day headers and the web day filter). */
    public Map<String, int[]> days() {
        Map<String, int[]> m = new LinkedHashMap<String, int[]>();
        for (Shot s : shots) {
            int[] c = m.get(s.day);
            if (c == null)
                m.put(s.day, c = new int[2]);
            c[0]++;
            if (s.vetoed)
                c[1]++;
        }
        return m;
    }

    /**
     * Vetoes or allows every file of the given shots.
     *
     * @return the number of files that changed
     */
    public int setVeto(Vetoes vetoes, List<String> shotIds, boolean veto) {
        int n = 0;
        for (String id : shotIds) {
            Shot s = shot(id);
            if (s == null)
                continue;
            for (UploadPlan.Candidate c : s.files)
                if (vetoes.set(c.cardPath, c.size, c.mtimeMs, veto))
                    n++;
        }
        return n;
    }

    public int vetoedCount() {
        int n = 0;
        for (Shot s : shots)
            if (s.vetoed)
                n++;
        return n;
    }

    /** JSON for GET /api/review: {@code {"days":[{"day","shots","vetoed"}],"shots":[{"id","name","day","kinds","bytes","vetoed","thumb"}]}}. */
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        List<Object> days = new ArrayList<Object>();
        for (Map.Entry<String, int[]> e : days().entrySet()) {
            Map<String, Object> d = new LinkedHashMap<String, Object>();
            d.put("day", e.getKey());
            d.put("shots", (long) e.getValue()[0]);
            d.put("vetoed", (long) e.getValue()[1]);
            days.add(d);
        }
        m.put("days", days);
        List<Object> list = new ArrayList<Object>();
        for (Shot s : shots) {
            Map<String, Object> o = new LinkedHashMap<String, Object>();
            o.put("id", s.id);
            o.put("name", s.name);
            o.put("day", s.day);
            o.put("kinds", s.kinds());
            o.put("bytes", s.bytes);
            o.put("vetoed", s.vetoed);
            o.put("thumb", !s.isVideo());
            list.add(o);
        }
        m.put("shots", list);
        return m;
    }
}
