package com.github.akabilih.ncupload.sync;

import com.github.akabilih.ncupload.ledger.Ledger;
import com.github.akabilih.ncupload.net.CertificateValidationException;
import com.github.akabilih.ncupload.webdav.WebDavClient;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.Locale;

/**
 * Uploads a plan file by file: create the folders, check the server does not already have the file, stream it
 * up (PUT with a fixed length, read from the card as it goes), check the size the server reports, and record it in
 * the ledger, which is saved after every file so a cut run never uploads the same file twice.
 * <p>
 * A file already on the server with the same size is only recorded; one with a different size is left alone and
 * reported: nothing on the server is overwritten. Wrong password (401), full quota (507), a rejected certificate, a
 * ledger that cannot be saved, a cancel or three failures in a row stop the run; any other error skips the file.
 * A network error (Wi-Fi dropped, host unresolved...) is not a file failure: with a {@link Network} the run waits for
 * the network to come back and sends the same file again; it stops ("Wi-Fi lost") only if it does not come back.
 * Times use System.nanoTime() (the camera's wall clock jumps).
 */
public final class UploadRunner {
    /** What the runner reports; override what you need. Called on the upload thread. */
    public abstract static class Listener {
        /** One line for the screen and the log. */
        public void line(String s) {
        }

        /** A file is about to be checked and sent. */
        public void fileStarted(int index, int count, UploadPlan.Upload u) {
        }

        /** Progress of the current file, at most every {@link #PROGRESS_EVERY_MS}. */
        public void progress(int index, int count, UploadPlan.Upload u, long sent, long elapsedMs, long doneBytes, long totalBytes) {
        }

        /** A file is finished: {@link Outcome}. */
        public void fileDone(int index, UploadPlan.Upload u, Outcome outcome) {
        }

        /** A file locked in Nextcloud goes to the end of the queue: it is no longer being sent. */
        public void fileDeferred(int index, UploadPlan.Upload u) {
        }

        /** The run is waiting before the next file (true) or goes on (false). */
        public void paused(boolean waiting) {
        }
    }

    public enum Outcome {UPLOADED, ALREADY_ON_SERVER, CONFLICT, FAILED}

    /** The device's network, to wait for it after a network error. */
    public interface Network {
        /**
         * Waits (up to maxMs, reconnecting if it can) until the network is usable again; returns false if it did
         * not come back or the run was cancelled ({@link UploadRunner#isCancelled()}).
         */
        boolean awaitBack(long maxMs, UploadRunner runner) throws InterruptedException;

        /** True when the device has no network now: then any I/O error is taken as the network's. */
        boolean isDown();
    }

    /** How long a run waits for the network after it dropped. */
    public static final long NETWORK_WAIT_MS = 60000;
    /** Network errors on one file before it counts as a failed file (the network keeps coming back but not working). */
    static final int NETWORK_TRIES_PER_FILE = 3;
    /** A file locked on the server (423) goes to the end of the queue this many times before it is left for later. */
    static final int LOCKED_TRIES = 3;
    private volatile long lockWaitMs = 60000;

    /** How long a locked file waits before it is tried again (tests make it short). */
    public void setLockWaitMs(long ms) {
        lockWaitMs = ms;
    }

    private final java.util.Random rnd = new java.util.Random();

    /** The WebDAV client for an account (one kept-alive connection each); the caller closes them. */
    public interface Clients {
        WebDavClient get(String accountId) throws IOException;
    }

    /** Thrown when {@link #cancel()} was called. An InterruptedIOException, so WebDavClient does not retry it. */
    public static final class CancelledException extends InterruptedIOException {
        CancelledException() {
            super("Cancelled");
        }
    }

    public static final class Summary {
        public int uploaded;
        public int alreadyOnServer;
        public int conflicts;
        public int failed;
        /** Still locked in Nextcloud after the retries: not uploaded, not failed; the next run tries them again. */
        public int locked;
        public long bytesSent;
        public long sendMs;
        public long totalMs;
        /** Why the run stopped early, or null if every file was tried. */
        public String stoppedBecause;

        public String mbPerSecond() {
            return UploadRunner.mbps(bytesSent, sendMs);
        }
    }

    static final long PROGRESS_EVERY_MS = 500;
    static final int MAX_FAILURES_IN_A_ROW = 3;

    /** One {@link Clients} per worker (each with its own connections). */
    private final List<Clients> workers;
    private final Ledger ledger;
    private final Listener listener;
    private volatile boolean cancelled;
    private volatile boolean paused;
    private final Object pauseLock = new Object();
    private volatile Network network;

    /** Null (default): a network error is an ordinary file failure. */
    public void setNetwork(Network n) {
        network = n;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    /** Errors that mean the network, not the file or the server: worth waiting for and trying the file again. */
    public static boolean isNetworkError(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause())
            if (t instanceof java.net.UnknownHostException || t instanceof java.net.SocketException
                    || t instanceof java.net.SocketTimeoutException)
                return true; // ConnectException and NoRouteToHostException are SocketExceptions
        return false;
    }

    public UploadRunner(Clients clients, Ledger ledger, Listener listener) {
        this(java.util.Collections.singletonList(clients), ledger, listener);
    }

    /** Several workers, each with its own clients and connections (0.8.1, parallel uploads). */
    public UploadRunner(List<Clients> workers, Ledger ledger, Listener listener) {
        if (workers.isEmpty())
            throw new IllegalArgumentException("no workers");
        this.workers = new java.util.ArrayList<Clients>(workers);
        this.ledger = ledger;
        this.listener = listener != null ? listener : new Listener() {
        };
    }

    /** One account only (tests, speed checks). */
    public UploadRunner(final WebDavClient dav, Ledger ledger, Listener listener) {
        this(new Clients() {
            public WebDavClient get(String accountId) {
                return dav;
            }
        }, ledger, listener);
    }

    /** The clients the workers have used in this run, cut by {@link #cancel()}. */
    private final java.util.Set<WebDavClient> inUse =
            java.util.Collections.synchronizedSet(new java.util.HashSet<WebDavClient>());

    /**
     * Stops at once (0.7.9): the connection of the file being sent is cut on a background thread, so a blocked
     * write or a wait for the server's reply ends straight away. Safe from any thread, the UI one included.
     */
    public void cancel() {
        synchronized (pauseLock) {
            cancelled = true;
            pauseLock.notifyAll();
        }
        final List<WebDavClient> cut;
        synchronized (inUse) {
            cut = new java.util.ArrayList<WebDavClient>(inUse);
        }
        if (!cut.isEmpty()) {
            Thread t = new Thread(new Runnable() {
                public void run() {
                    for (WebDavClient c : cut)
                        c.abort();
                }
            }, "upload-abort");
            t.setDaemon(true);
            t.start();
        }
    }

    /**
     * Pauses before the next file (the current one finishes: a socket left idle mid-PUT would be dropped by the
     * server). Safe from any thread; {@link Listener#paused} tells when the run is really waiting.
     */
    public void pause(boolean p) {
        synchronized (pauseLock) {
            paused = p;
            pauseLock.notifyAll();
        }
    }

    public boolean isPaused() {
        return paused;
    }

    private void waitWhilePaused() throws CancelledException {
        boolean waited = false;
        synchronized (pauseLock) {
            while (paused && !cancelled) {
                if (!waited) {
                    waited = true;
                    listener.paused(true);
                }
                try {
                    pauseLock.wait();
                } catch (InterruptedException e) {
                    cancelled = true;
                }
            }
        }
        if (waited)
            listener.paused(false);
        if (cancelled)
            throw new CancelledException();
    }

    /** State shared by the workers of one run; guarded by itself. */
    private final class Run {
        final List<UploadPlan.Upload> queue;
        final String uploadedAt;
        final Summary s = new Summary();
        final long totalBytes;
        long doneBytes;
        int next;
        int inARow;
        final java.util.Map<UploadPlan.Upload, Integer> lockTries = new java.util.HashMap<UploadPlan.Upload, Integer>();
        final java.util.Map<UploadPlan.Upload, Long> lockedAt = new java.util.HashMap<UploadPlan.Upload, Long>();
        /** Folders already tidied in this run (account key | folder). */
        final java.util.Set<String> cleaned = new java.util.HashSet<String>();
        /** Temporary names this run uses: never deleted as leftovers of an earlier run. */
        final java.util.Set<String> ourTemps = new java.util.HashSet<String>();

        Run(List<UploadPlan.Upload> uploads, String uploadedAt) {
            queue = new java.util.ArrayList<UploadPlan.Upload>(uploads); // locked files go to the end
            this.uploadedAt = uploadedAt;
            long t = 0;
            for (UploadPlan.Upload u : uploads)
                t += u.source.size;
            totalBytes = t;
        }

        /** The first reason wins; the other workers finish their file and take no new one. */
        synchronized void stop(String why) {
            if (s.stoppedBecause == null)
                s.stoppedBecause = why;
        }

        /** 1-based position and count, for the log lines. */
        synchronized String pos(int i) {
            return (i + 1) + "/" + queue.size();
        }
    }

    /** Serialises the waits for the network: one worker waits, the others then find it back. */
    private final Object netLock = new Object();

    /**
     * Uploads the files, with as many workers as {@link Clients} were given (0.8.1: two by default, each with its own
     * connection, so one file is sent while Nextcloud is still answering for the other). The files are taken in the
     * list's order; the counters, the ledger and the stop reasons are shared.
     */
    public Summary run(List<UploadPlan.Upload> uploads, String uploadedAt) {
        final Run r = new Run(uploads, uploadedAt);
        long t0 = ms();
        int n = Math.max(1, Math.min(workers.size(), uploads.size()));
        Thread[] others = new Thread[n - 1];
        for (int w = 1; w < n; w++) {
            final Clients c = workers.get(w);
            others[w - 1] = new Thread(new Runnable() {
                public void run() {
                    work(r, c);
                }
            }, "upload-" + w);
            others[w - 1].start();
        }
        work(r, workers.get(0));
        for (Thread t : others) {
            try {
                t.join();
            } catch (InterruptedException e) {
                cancel();
                Thread.currentThread().interrupt();
            }
        }
        synchronized (this) {
            if (unsaved > 0) {
                try {
                    ledger.save();
                    unsaved = 0;
                } catch (IOException e) {
                    listener.line("Cannot save the ledger: " + e.getMessage()
                            + " (the files are on the server: the next upload finds them and records them)");
                }
            }
        }
        if (cancelled)
            r.stop("cancelled");
        r.s.totalMs = ms() - t0;
        return r.s;
    }

    /** One worker: takes the next file until the queue is empty or the run stops. */
    private void work(Run r, Clients clients) {
        String leftover = null; // a temporary upload of the current file that may be on the server
        String leftoverAccount = null;
        while (true) {
            int i;
            UploadPlan.Upload u;
            synchronized (r) {
                if (r.s.stoppedBecause != null || r.next >= r.queue.size())
                    break;
                i = r.next++;
                u = r.queue.get(i);
            }
            Long since;
            synchronized (r) {
                since = r.lockedAt.get(u);
            }
            try {
                if (since != null)
                    waitMs(lockWaitMs - (ms() - since));
                waitWhilePaused();
            } catch (CancelledException e) {
                r.stop("cancelled");
                break;
            }
            String name = u.source.file.getName();
            listener.fileStarted(i, r.queue.size(), u);
            int netTries = 0;
            boolean again = true;
            while (again) { // the same file again after the network came back
                again = false;
                Outcome outcome = Outcome.FAILED;
                try {
                    if (cancelled)
                        throw new CancelledException();
                    WebDavClient dav = clients.get(u.accountId);
                    inUse.add(dav);
                    if (cancelled)
                        throw new CancelledException();
                    long pre0 = ms();
                    if (leftover != null) {
                        try {
                            clients.get(leftoverAccount).delete(leftover); // a try that uploaded it but lost the rename
                        } catch (WebDavClient.WebDavException ignored) {
                        }
                        leftover = null;
                    }
                    dav.mkdirs(u.remoteFolder());
                    boolean tidy;
                    synchronized (r) {
                        tidy = r.cleaned.add(u.accountKey + "|" + u.remoteFolder());
                    }
                    if (tidy)
                        tidy(r, dav, u.remoteFolder());
                    long remote = dav.size(u.remote);
                    if (remote == u.source.size) {
                        record(u, r.uploadedAt);
                        synchronized (r) {
                            r.s.alreadyOnServer++;
                        }
                        outcome = Outcome.ALREADY_ON_SERVER;
                        listener.line(r.pos(i) + " " + name + ": already on the server, recorded");
                    } else if (remote >= 0) {
                        synchronized (r) {
                            r.s.conflicts++;
                        }
                        outcome = Outcome.CONFLICT;
                        listener.line(r.pos(i) + " " + name + ": " + u.remote + " already exists with "
                                + remote + " bytes (card: " + u.source.size + "); NOT overwritten");
                    } else {
                        int retriesBefore = dav.retries();
                        long doneBefore;
                        synchronized (r) {
                            doneBefore = r.doneBytes;
                        }
                        Counting body = new Counting(u, i, r.queue.size(), doneBefore, r.totalBytes);
                        long f0 = ms();
                        long preMs = f0 - pre0;
                        String temp;
                        synchronized (r) {
                            temp = WebDavClient.tempName(u.remote, rnd);
                            r.ourTemps.add(temp.substring(temp.lastIndexOf('/') + 1));
                        }
                        leftover = temp;
                        leftoverAccount = u.accountId;
                        dav.putViaTemp(u.remote, temp, body, u.source.mtimeMs / 1000);
                        leftover = null;
                        long total = ms() - f0;
                        long send = body.lastByteMs > 0 ? body.lastByteMs - f0 : total;
                        long l0 = ms();
                        record(u, r.uploadedAt);
                        long ledgerMs = ms() - l0;
                        synchronized (r) {
                            r.s.uploaded++;
                            r.s.bytesSent += u.source.size;
                            r.s.sendMs += send;
                        }
                        outcome = Outcome.UPLOADED;
                        listener.line(r.pos(i) + " " + name + ": " + mb(u.source.size) + " sent in "
                                + secs(send) + " = " + mbps(u.source.size, send) + "; with server reply and size check "
                                + secs(total) + (dav.retries() > retriesBefore ? " (sent again on a new connection)" : ""));
                        // Where the time goes (0.7.9): the requests before the PUT, the wait for its reply, the size
                        // check, the rename, the ledger; and inside the sending, reading the card vs the network.
                        long reply = body.lastByteMs > 0 ? dav.lastPutEndMs - body.lastByteMs : -1;
                        listener.line("   times: before " + secs(preMs) + ", reply " + (reply >= 0 ? secs(reply) : "?")
                                + ", size check " + (dav.lastCheckMs >= 0 ? secs(dav.lastCheckMs) : "skipped")
                                + ", rename " + secs(dav.lastMoveMs) + ", ledger " + secs(ledgerMs)
                                + "; sending: card read " + secs(body.readNs / 1000000L) + ", network "
                                + secs(Math.max(0, send - body.readNs / 1000000L)));
                    }
                    synchronized (r) {
                        r.inARow = 0;
                        r.doneBytes += u.source.size;
                    }
                    listener.fileDone(i, u, outcome);
                } catch (CancelledException e) {
                    r.stop("cancelled");
                } catch (WebDavClient.WebDavException e) {
                    if (e.status == 423) {
                        boolean later;
                        synchronized (r) {
                            int tries = r.lockTries.containsKey(u) ? r.lockTries.get(u) + 1 : 1;
                            r.lockTries.put(u, tries);
                            later = tries < LOCKED_TRIES;
                            if (later) {
                                r.lockedAt.put(u, ms());
                                r.queue.add(u);
                            } else {
                                r.s.locked++;
                            }
                        }
                        listener.fileDeferred(i, u);
                        listener.line(r.pos(i) + " " + name + (later ? ": locked in Nextcloud (423, an earlier upload "
                                + "that was cut may still hold it): tried again after the others, in " + lockWaitMs / 1000
                                + " s or more" : ": still locked in Nextcloud (423): left for the next upload"));
                    } else if (e.status == 401 || e.status == 507) {
                        r.stop(e.status == 401
                                ? "Nextcloud refused the user or app password (401): check the account in Phone setup"
                                : "Nextcloud quota is full (507)");
                    } else {
                        failed(r, i, u, name + ": FAILED: " + e.getMessage(), "");
                    }
                } catch (CertificateValidationException e) {
                    r.stop("the server's certificate was rejected: " + e.getMessage());
                } catch (LedgerException e) {
                    r.stop("cannot save the ledger (" + e.getMessage() + "): stopped so nothing is uploaded twice");
                } catch (IOException e) {
                    if (cancelled) { // the connection was cut by cancel()
                        r.stop("cancelled");
                        break;
                    }
                    Network net = network;
                    if (net != null && (isNetworkError(e) || net.isDown()) && netTries < NETWORK_TRIES_PER_FILE) {
                        netTries++;
                        listener.line(r.pos(i) + " " + name + ": network lost (" + e
                                + "): waiting up to " + NETWORK_WAIT_MS / 1000 + " s for Wi-Fi");
                        boolean back;
                        try {
                            synchronized (netLock) {
                                back = !cancelled && net.awaitBack(NETWORK_WAIT_MS, this);
                            }
                        } catch (InterruptedException ie) {
                            back = false;
                            cancelled = true;
                        }
                        if (cancelled) {
                            r.stop("cancelled");
                        } else if (!back) {
                            r.stop("Wi-Fi lost: not back within " + NETWORK_WAIT_MS / 1000 + " s");
                        } else {
                            listener.line(r.pos(i) + " " + name + ": network back, sending it again");
                            again = true; // not a failure
                        }
                    } else {
                        failed(r, i, u, name + ": FAILED: " + e, " (" + e.getMessage() + ")");
                    }
                }
            }
        }
        if (leftover != null && !cancelled) {
            try {
                clients.get(leftoverAccount).delete(leftover);
            } catch (Exception ignored) {
                // a hidden leftover: removed at the next run's first upload to that folder
            }
        }
    }

    /** A file failed: counted, and three in a row (over all workers) stop the run. */
    private void failed(Run r, int i, UploadPlan.Upload u, String line, String why) {
        boolean stop;
        synchronized (r) {
            r.s.failed++;
            r.doneBytes += u.source.size;
            stop = ++r.inARow >= MAX_FAILURES_IN_A_ROW;
        }
        listener.line(r.pos(i) + " " + line);
        listener.fileDone(i, u, Outcome.FAILED);
        if (stop)
            r.stop(MAX_FAILURES_IN_A_ROW + " files failed in a row" + why);
    }

    /** Deletes what a stopped or cut earlier run left in the folder, never this run's own temporary files. */
    private void tidy(final Run r, WebDavClient dav, String folder) throws IOException, CertificateValidationException {
        try {
            java.util.List<String> gone = dav.deleteLeftovers(folder, new WebDavClient.NameFilter() {
                public boolean keep(String name) {
                    synchronized (r) {
                        return r.ourTemps.contains(name);
                    }
                }
            });
            if (!gone.isEmpty())
                listener.line("Removed " + gone.size() + " unfinished upload(s) left in " + folder
                        + " by an earlier run: " + gone);
        } catch (WebDavClient.WebDavException e) {
            listener.line("Could not tidy " + folder + " (" + e.getMessage() + "); carrying on");
        }
    }

    /** Waits (if ms > 0), ending early on cancel. */
    private void waitMs(long ms) throws CancelledException {
        long end = ms() + ms;
        synchronized (pauseLock) {
            while (!cancelled && ms() < end) {
                try {
                    pauseLock.wait(Math.max(1, end - ms()));
                } catch (InterruptedException e) {
                    cancelled = true;
                }
            }
        }
        if (cancelled)
            throw new CancelledException();
    }

    /** Ledger entries added since the last save, and when it was saved (ms()). */
    private int unsaved;
    private long savedAt = ms();
    static final int LEDGER_SAVE_EVERY = 5;
    static final long LEDGER_SAVE_MS = 30000;

    /**
     * Adds the file to the ledger and saves it every {@link #LEDGER_SAVE_EVERY} files or 30 s, and at the end of the
     * run (0.7.9; each save syncs the card). A file sent but not yet saved is not sent twice: the next run finds it
     * on the server with the right size and records it.
     */
    private synchronized void record(UploadPlan.Upload u, String uploadedAt) throws LedgerException {
        ledger.add(new Ledger.Entry(u.source.cardPath, u.source.size, u.source.mtimeMs, u.accountKey, u.remote, uploadedAt));
        unsaved++;
        if (unsaved < LEDGER_SAVE_EVERY && ms() - savedAt < LEDGER_SAVE_MS)
            return;
        try {
            ledger.save();
            unsaved = 0;
            savedAt = ms();
        } catch (IOException e) {
            throw new LedgerException(e.getMessage());
        }
    }

    private static final class LedgerException extends Exception {
        LedgerException(String msg) {
            super(msg);
        }
    }

    /** The file as a request body that counts what has been read, reports progress and honours cancel(). */
    private final class Counting implements WebDavClient.Body {
        final UploadPlan.Upload u;
        final int index, count;
        final long doneBefore, totalBytes;
        long lastByteMs;
        /** Time spent reading the card, in ns. */
        long readNs;

        Counting(UploadPlan.Upload u, int index, int count, long doneBefore, long totalBytes) {
            this.u = u;
            this.index = index;
            this.count = count;
            this.doneBefore = doneBefore;
            this.totalBytes = totalBytes;
        }

        public long length() {
            return u.source.size;
        }

        public InputStream open() throws IOException {
            final InputStream in = WebDavClient.file(u.source.file).open();
            final long start = ms();
            return new FilterInputStream(in) {
                long sent;
                long lastReport = start;

                @Override
                public int read() throws IOException {
                    byte[] one = new byte[1];
                    return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    if (cancelled)
                        throw new CancelledException();
                    long r0 = System.nanoTime();
                    int n = super.read(b, off, len);
                    readNs += System.nanoTime() - r0;
                    if (n > 0) {
                        sent += n;
                        long now = ms();
                        if (sent >= u.source.size)
                            lastByteMs = now;
                        if (now - lastReport >= PROGRESS_EVERY_MS || sent >= u.source.size) {
                            lastReport = now;
                            listener.progress(index, count, u, sent, now - start, doneBefore + sent, totalBytes);
                        }
                    }
                    return n;
                }
            };
        }
    }

    static long ms() {
        return System.nanoTime() / 1000000L;
    }

    public static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    static String secs(long ms) {
        return String.format(Locale.US, "%.1f s", ms / 1000.0);
    }

    public static String mbps(long bytes, long ms) {
        if (ms <= 0)
            return "- MB/s";
        return String.format(Locale.US, "%.2f MB/s", bytes / 1048576.0 / (ms / 1000.0));
    }
}
