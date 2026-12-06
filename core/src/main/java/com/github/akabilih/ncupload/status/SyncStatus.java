package com.github.akabilih.ncupload.status;

import com.github.akabilih.ncupload.json.Json;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One immutable picture of what the app is doing, for the camera screen and for GET /api/status. Built by
 * {@link StatusTracker#snapshot()}. Contains no secrets.
 */
public final class SyncStatus {
    public enum State {
        /** Starting: reading settings and the card. */
        STARTING,
        /** Settings incomplete: see {@link #message}. */
        NOT_CONFIGURED,
        /** Nothing pending. */
        NOTHING_TO_DO,
        /** Files pending; an upload can start. */
        READY,
        /** Turning Wi-Fi on / waiting for a connection. */
        WAITING_WIFI,
        /** Opening the TLS connection. */
        CONNECTING,
        UPLOADING,
        /** Paused by the user between two files (Wi-Fi stays on). */
        PAUSED,
        /** The last run finished (some files may have failed: see totals). */
        DONE,
        /** The last run was stopped by the user. */
        STOPPED,
        /** The last run, or the card scan, stopped on an error: see {@link #error}. */
        ERROR
    }

    public static final class Count {
        public final String id;
        public final String name;
        public final int files;
        public final long bytes;

        public Count(String id, String name, int files, long bytes) {
            this.id = id;
            this.name = name;
            this.files = files;
            this.bytes = bytes;
        }
    }

    public final String appVersion;
    public final State state;
    /** Short human text for the state (English). */
    public final String message;
    public final String error;
    public final String cameraTime;

    public final boolean wifiConnected;
    public final String wifiSsid;
    public final String wifiIp;
    /** Battery 0..100, -1 when unknown. */
    public final int battery;
    public final boolean charging;
    /** A pause was asked for and the current file is finishing. */
    public final boolean pausing;

    // Current or last run
    public final int runFiles;
    public final long runBytes;
    public final int doneFiles;
    public final long doneBytes;
    public final int uploaded;
    public final int alreadyOnServer;
    public final int conflicts;
    public final int failed;
    /** 1-based index of the file being sent, 0 when none. */
    public final int currentIndex;
    public final String currentName;
    public final String currentRemote;
    public final String currentAccountId;
    public final long currentSize;
    public final long currentSent;
    /** The second file being sent at the same time (two uploads at once), or null. */
    public final String otherName;
    public final long otherSize, otherSent;
    /** Bytes sent of every file in flight. */
    public final long inFlightSent;
    /** Average over the bytes actually sent in this run; 0 when unknown. */
    public final long bytesPerSecond;
    /** Seconds left at that speed; -1 when unknown. */
    public final long etaSeconds;

    // What the card holds that is not uploaded yet
    public final int pendingFiles;
    public final long pendingBytes;
    public final int alreadyUploaded;
    public final int noRule;
    public final int emptyFiles;
    public final int unknownDate;
    /** Shots the user vetoed that would otherwise go up (a RAW+JPEG pair is one). */
    public final int vetoed;
    public final List<Count> pendingByRule;
    public final List<Count> pendingByDay;
    /** The profile whose rules made the plan ("" before the first plan). */
    public final String profileId;
    public final String profileName;

    public final List<String> logTail;

    SyncStatus(StatusTracker t, List<String> logTail) {
        appVersion = t.appVersion;
        state = t.state;
        message = t.message;
        error = t.error;
        cameraTime = t.cameraTime;
        wifiConnected = t.wifiConnected;
        wifiSsid = t.wifiSsid;
        wifiIp = t.wifiIp;
        battery = t.battery;
        charging = t.charging;
        pausing = t.pausing;
        runFiles = t.runFiles;
        runBytes = t.runBytes;
        doneFiles = t.doneFiles;
        doneBytes = t.doneBytes;
        uploaded = t.uploaded;
        alreadyOnServer = t.alreadyOnServer;
        conflicts = t.conflicts;
        failed = t.failed;
        currentIndex = t.currentIndex;
        currentName = t.currentName;
        currentRemote = t.currentRemote;
        currentAccountId = t.currentAccountId;
        currentSize = t.currentSize;
        currentSent = t.currentSent;
        otherName = t.otherName;
        otherSize = t.otherSize;
        otherSent = t.otherSent;
        inFlightSent = t.inFlightSent;
        bytesPerSecond = t.bytesPerSecond();
        long left = runBytes - doneBytes - inFlightSent;
        etaSeconds = bytesPerSecond > 0 && t.state == State.UPLOADING ? Math.max(0, left) / bytesPerSecond : -1;
        pendingFiles = t.pendingFiles;
        pendingBytes = t.pendingBytes;
        alreadyUploaded = t.alreadyUploaded;
        noRule = t.noRule;
        emptyFiles = t.emptyFiles;
        unknownDate = t.unknownDate;
        vetoed = t.vetoed;
        pendingByRule = Collections.unmodifiableList(new ArrayList<Count>(t.pendingByRule));
        pendingByDay = Collections.unmodifiableList(new ArrayList<Count>(t.pendingByDay));
        profileId = t.profileId;
        profileName = t.profileName;
        this.logTail = Collections.unmodifiableList(logTail);
    }

    /** True while a run is going (the upload buttons should read "Stop"). */
    public boolean busy() {
        return state == State.WAITING_WIFI || state == State.CONNECTING || state == State.UPLOADING
                || state == State.PAUSED;
    }

    /** 0..1000 for the whole run. */
    public int runPermille() {
        return runBytes <= 0 ? 0 : (int) Math.min(1000, (doneBytes + inFlightSent) * 1000 / runBytes);
    }

    /** 0..1000 for the current file. */
    public int filePermille() {
        return currentSize <= 0 ? 0 : (int) Math.min(1000, currentSent * 1000 / currentSize);
    }

    /** The GET /api/status body. */
    public String toJson() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("version", appVersion);
        m.put("state", state.name().toLowerCase(java.util.Locale.US));
        m.put("busy", busy());
        m.put("message", message);
        m.put("error", error);
        m.put("cameraTime", cameraTime);

        Map<String, Object> w = new LinkedHashMap<String, Object>();
        w.put("connected", wifiConnected);
        w.put("ssid", wifiSsid);
        w.put("ip", wifiIp);
        m.put("wifi", w);
        Map<String, Object> b = new LinkedHashMap<String, Object>();
        b.put("percent", battery < 0 ? null : (Object) (long) battery);
        b.put("charging", charging);
        m.put("battery", b);

        Map<String, Object> run = new LinkedHashMap<String, Object>();
        run.put("files", (long) runFiles);
        run.put("bytes", runBytes);
        run.put("doneFiles", (long) doneFiles);
        run.put("doneBytes", doneBytes);
        run.put("uploaded", (long) uploaded);
        run.put("alreadyOnServer", (long) alreadyOnServer);
        run.put("conflicts", (long) conflicts);
        run.put("failed", (long) failed);
        run.put("bytesPerSecond", bytesPerSecond);
        run.put("etaSeconds", etaSeconds);
        run.put("pausing", pausing);
        if (currentIndex > 0) {
            Map<String, Object> c = new LinkedHashMap<String, Object>();
            c.put("index", (long) currentIndex);
            c.put("name", currentName);
            c.put("remote", currentRemote);
            c.put("accountId", currentAccountId);
            c.put("size", currentSize);
            c.put("sent", currentSent);
            if (otherName != null) {
                Map<String, Object> o = new LinkedHashMap<String, Object>();
                o.put("name", otherName);
                o.put("size", otherSize);
                o.put("sent", otherSent);
                run.put("other", o);
            }
            run.put("current", c);
        } else {
            run.put("current", null);
        }
        m.put("run", run);

        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("files", (long) pendingFiles);
        p.put("bytes", pendingBytes);
        p.put("alreadyUploaded", (long) alreadyUploaded);
        p.put("noRule", (long) noRule);
        p.put("empty", (long) emptyFiles);
        p.put("unknownDate", (long) unknownDate);
        p.put("vetoed", (long) vetoed);
        p.put("byRule", counts(pendingByRule, "id"));
        p.put("byDay", counts(pendingByDay, "day"));
        m.put("pending", p);
        Map<String, Object> pr = new LinkedHashMap<String, Object>();
        pr.put("id", profileId);
        pr.put("name", profileName);
        m.put("profile", pr);

        m.put("logTail", new ArrayList<Object>(logTail));
        return Json.write(m);
    }

    private static List<Object> counts(List<Count> list, String idKey) {
        List<Object> out = new ArrayList<Object>();
        for (Count c : list) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put(idKey, c.id);
            if (!idKey.equals("day"))
                m.put("name", c.name);
            m.put("files", (long) c.files);
            m.put("bytes", c.bytes);
            out.add(m);
        }
        return out;
    }
}
