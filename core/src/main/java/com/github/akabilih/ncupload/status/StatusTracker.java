package com.github.akabilih.ncupload.status;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.sync.UploadPlan;
import com.github.akabilih.ncupload.sync.UploadRunner;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * The live state of the app, fed by the scan, the planner and the {@link UploadRunner}, read as immutable
 * {@link SyncStatus} snapshots by the camera screen and the web API (any thread). Every change bumps
 * {@link #revision()} and calls the {@link Observer}, so the UI can redraw (it should throttle itself).
 */
public final class StatusTracker {
    public interface Observer {
        /** Called on whatever thread made the change. */
        void changed();
    }

    /** Prefix for log lines ("18:07:31"), e.g. from the camera clock. */
    public interface Stamper {
        String stamp();
    }

    private volatile Stamper stamper;

    public void setStamper(Stamper s) {
        stamper = s;
    }

    /** Monotonic time source; replaceable in tests. */
    public interface Ticker {
        long nanos();
    }

    static final int LOG_LINES = 200;

    final String appVersion;
    private final Ticker ticker;
    private volatile Observer observer;
    private long revision;

    SyncStatus.State state = SyncStatus.State.STARTING;
    String message = "Starting";
    String error;
    String cameraTime = "";
    boolean wifiConnected;
    String wifiSsid;
    String wifiIp;
    int battery = -1;
    boolean charging;
    boolean pausing;
    private long pausedAtNs;

    int runFiles;
    long runBytes;
    int doneFiles;
    long doneBytes;
    int uploaded;
    int alreadyOnServer;
    int conflicts;
    int failed;
    int currentIndex;
    String currentName;
    String currentRemote;
    String currentAccountId;
    long currentSize;
    long currentSent;
    /** With two uploads at once (0.8.1): the other file being sent, and the bytes of every file in flight. */
    String otherName;
    long otherSize, otherSent, inFlightSent;
    /** Files being sent now, by index: the upload and its bytes sent. */
    private final java.util.TreeMap<Integer, Object[]> active = new java.util.TreeMap<Integer, Object[]>();

    /** current* is the first file in flight, other* the second; inFlightSent their bytes. Under the lock. */
    private void pickCurrent() {
        currentIndex = 0;
        currentName = currentRemote = currentAccountId = null;
        currentSize = currentSent = 0;
        otherName = null;
        otherSize = otherSent = inFlightSent = 0;
        int n = 0;
        for (java.util.Map.Entry<Integer, Object[]> e : active.entrySet()) {
            UploadPlan.Upload u = (UploadPlan.Upload) e.getValue()[0];
            long sent = (Long) e.getValue()[1];
            inFlightSent += sent;
            if (n == 0) {
                currentIndex = e.getKey() + 1;
                currentName = u.source.file.getName();
                currentRemote = u.remote;
                currentAccountId = u.accountId;
                currentSize = u.source.size;
                currentSent = sent;
            } else if (n == 1) {
                otherName = u.source.file.getName();
                otherSize = u.source.size;
                otherSent = sent;
            }
            n++;
        }
    }
    /** Bytes really sent (finished uploads + the current one) and when the first byte left. */
    private long transferred;
    private long firstByteNs;

    int pendingFiles;
    long pendingBytes;
    int alreadyUploaded;
    int noRule;
    int emptyFiles;
    int unknownDate;
    int vetoed;
    final List<SyncStatus.Count> pendingByRule = new ArrayList<SyncStatus.Count>();
    final List<SyncStatus.Count> pendingByDay = new ArrayList<SyncStatus.Count>();
    String profileId = "";
    String profileName = "";

    private final LinkedList<String> log = new LinkedList<String>();

    public StatusTracker(String appVersion, Ticker ticker) {
        this.appVersion = appVersion;
        this.ticker = ticker != null ? ticker : new Ticker() {
            public long nanos() {
                return System.nanoTime();
            }
        };
    }

    public void setObserver(Observer o) {
        observer = o;
    }

    public synchronized long revision() {
        return revision;
    }

    public synchronized SyncStatus snapshot() {
        return new SyncStatus(this, new ArrayList<String>(log));
    }

    // --- updates -------------------------------------------------------------------------------

    public void setState(SyncStatus.State s, String msg) {
        synchronized (this) {
            state = s;
            message = msg;
            if (s != SyncStatus.State.ERROR)
                error = null;
        }
        changed();
    }

    public void setError(String msg) {
        synchronized (this) {
            state = SyncStatus.State.ERROR;
            message = "Error";
            error = msg;
        }
        changed();
    }

    public void setCameraTime(String t) {
        synchronized (this) {
            cameraTime = t;
        }
    }

    public void setWifi(boolean connected, String ssid, String ip) {
        synchronized (this) {
            wifiConnected = connected;
            wifiSsid = ssid;
            wifiIp = ip;
        }
        changed();
    }

    /** Battery level 0..100 (-1 unknown); only notifies when it changes. */
    public void setBattery(int percent, boolean plugged) {
        synchronized (this) {
            if (battery == percent && charging == plugged)
                return;
            battery = percent;
            charging = plugged;
        }
        changed();
    }

    /** The user asked to pause: the current file finishes first. */
    public void setPausing(boolean p) {
        synchronized (this) {
            pausing = p && state != SyncStatus.State.PAUSED;
            if (pausing)
                message = "Pausing after this file";
        }
        changed();
    }

    /** What is pending on the card according to the latest plan. */
    public void setPlan(UploadPlan plan, AppConfig config) {
        synchronized (this) {
            pendingByRule.clear();
            pendingByDay.clear();
            AppConfig.Profile profile = config == null ? null : config.activeProfile();
            profileId = profile == null ? "" : profile.id;
            profileName = config == null ? "" : config.profileName(profile);
            if (plan == null) {
                pendingFiles = 0;
                pendingBytes = 0;
                alreadyUploaded = noRule = emptyFiles = unknownDate = vetoed = 0;
            } else {
                pendingFiles = plan.uploads.size();
                pendingBytes = plan.bytes;
                alreadyUploaded = plan.alreadyUploaded;
                noRule = plan.noRule;
                emptyFiles = plan.empty;
                unknownDate = plan.unknownDate;
                vetoed = plan.vetoedShots();
                for (AppConfig.Rule r : config.activeRules()) {
                    UploadPlan.Count c = plan.byRule.get(r.id);
                    pendingByRule.add(new SyncStatus.Count(r.id, r.name, c == null ? 0 : c.files, c == null ? 0 : c.bytes));
                }
                for (Map.Entry<String, UploadPlan.Count> e : plan.byDay.entrySet())
                    pendingByDay.add(new SyncStatus.Count(e.getKey(), e.getKey(), e.getValue().files, e.getValue().bytes));
            }
        }
        changed();
    }

    /** A run of {@code uploads} starts (counters reset). */
    public void runStarted(List<UploadPlan.Upload> uploads) {
        synchronized (this) {
            runFiles = uploads.size();
            runBytes = 0;
            for (UploadPlan.Upload u : uploads)
                runBytes += u.source.size;
            doneFiles = 0;
            doneBytes = 0;
            uploaded = alreadyOnServer = conflicts = failed = 0;
            active.clear();
            pickCurrent();
            transferred = 0;
            firstByteNs = 0;
            state = SyncStatus.State.CONNECTING;
            message = "Connecting";
            error = null;
        }
        changed();
    }

    /** The run ended: state DONE, STOPPED or ERROR with the reason. */
    public void runEnded(UploadRunner.Summary s) {
        synchronized (this) {
            pausing = false;
            active.clear();
            pickCurrent();
            if (s.stoppedBecause == null) {
                state = SyncStatus.State.DONE;
                message = s.failed > 0 ? s.failed + " files failed"
                        : s.locked > 0 ? s.locked + " files locked in Nextcloud: next upload" : "All done";
                error = null;
            } else if (s.stoppedBecause.equals("cancelled")) {
                state = SyncStatus.State.STOPPED;
                message = "Stopped";
                error = null;
            } else {
                state = SyncStatus.State.ERROR;
                message = "Stopped on an error";
                error = s.stoppedBecause;
            }
        }
        changed();
    }

    /** Feeds the tracker from an {@link UploadRunner}; {@code lines} also go to the log tail. */
    public UploadRunner.Listener runnerListener(final UploadRunner.Listener also) {
        return new UploadRunner.Listener() {
            @Override
            public void line(String s) {
                log(s);
                if (also != null)
                    also.line(s);
            }

            @Override
            public void fileStarted(int index, int count, UploadPlan.Upload u) {
                synchronized (StatusTracker.this) {
                    state = SyncStatus.State.UPLOADING;
                    if (!pausing)
                        message = "Uploading";
                    active.put(index, new Object[]{u, 0L});
                    pickCurrent();
                }
                changed();
                if (also != null)
                    also.fileStarted(index, count, u);
            }

            @Override
            public void progress(int index, int count, UploadPlan.Upload u, long sent, long elapsedMs, long done, long total) {
                synchronized (StatusTracker.this) {
                    if (firstByteNs == 0)
                        firstByteNs = ticker.nanos() - elapsedMs * 1000000L;
                    Object[] a = active.get(index);
                    if (a != null)
                        a[1] = sent;
                    pickCurrent();
                }
                changed();
                if (also != null)
                    also.progress(index, count, u, sent, elapsedMs, done, total);
            }

            @Override
            public void fileDeferred(int index, UploadPlan.Upload u) {
                synchronized (StatusTracker.this) {
                    active.remove(index);
                    pickCurrent();
                }
                changed();
                if (also != null)
                    also.fileDeferred(index, u);
            }

            @Override
            public void paused(boolean waiting) {
                synchronized (StatusTracker.this) {
                    pausing = false;
                    if (waiting) {
                        state = SyncStatus.State.PAUSED;
                        message = "Paused";
                        pausedAtNs = ticker.nanos();
                    } else {
                        state = SyncStatus.State.UPLOADING;
                        message = "Uploading";
                        // the pause does not count against the speed
                        if (firstByteNs != 0)
                            firstByteNs += ticker.nanos() - pausedAtNs;
                    }
                }
                changed();
                if (also != null)
                    also.paused(waiting);
            }

            @Override
            public void fileDone(int index, UploadPlan.Upload u, UploadRunner.Outcome outcome) {
                synchronized (StatusTracker.this) {
                    doneFiles++;
                    doneBytes += u.source.size;
                    switch (outcome) {
                        case UPLOADED:
                            uploaded++;
                            transferred += u.source.size;
                            break;
                        case ALREADY_ON_SERVER:
                            alreadyOnServer++;
                            break;
                        case CONFLICT:
                            conflicts++;
                            break;
                        default:
                            failed++;
                    }
                    active.remove(index);
                    pickCurrent();
                }
                changed();
                if (also != null)
                    also.fileDone(index, u, outcome);
            }
        };
    }

    public void log(String line) {
        Stamper st = stamper;
        if (st != null)
            line = st.stamp() + " " + line;
        synchronized (this) {
            log.add(line);
            while (log.size() > LOG_LINES)
                log.removeFirst();
        }
        changed();
    }

    /** The last {@code n} log lines. */
    public synchronized List<String> logTail(int n) {
        int from = Math.max(0, log.size() - n);
        return new ArrayList<String>(log.subList(from, log.size()));
    }

    synchronized long bytesPerSecond() {
        long sent = transferred + inFlightSent;
        if (firstByteNs == 0 || sent <= 0)
            return 0;
        long ns = ticker.nanos() - firstByteNs;
        return ns <= 0 ? 0 : (long) (sent / (ns / 1e9));
    }

    private void changed() {
        synchronized (this) {
            revision++;
        }
        Observer o = observer;
        if (o != null)
            o.changed();
    }
}
