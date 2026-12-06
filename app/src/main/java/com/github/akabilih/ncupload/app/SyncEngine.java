package com.github.akabilih.ncupload.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.config.ConfigJson;
import com.github.akabilih.ncupload.config.ConfigStore;
import com.github.akabilih.ncupload.config.SyncConfig;
import com.github.akabilih.ncupload.ledger.Ledger;
import com.github.akabilih.ncupload.ledger.Vetoes;
import com.github.akabilih.ncupload.config.InternalFullException;
import com.github.akabilih.ncupload.config.PrivateSpace;
import com.github.akabilih.ncupload.media.ThumbCache;
import com.github.akabilih.ncupload.media.MediaIndex;
import com.github.akabilih.ncupload.media.MediaScanner;
import com.github.akabilih.ncupload.net.CertificateValidationException;
import com.github.akabilih.ncupload.net.TrustStore;
import com.github.akabilih.ncupload.speed.SpeedTest;
import com.github.akabilih.ncupload.status.StatusTracker;
import com.github.akabilih.ncupload.status.SyncStatus;
import com.github.akabilih.ncupload.sync.Review;
import com.github.akabilih.ncupload.sync.UploadPlan;
import com.github.akabilih.ncupload.sync.UploadRunner;
import com.github.akabilih.ncupload.web.Api;
import com.github.akabilih.ncupload.web.ApiServer;
import com.github.akabilih.ncupload.webdav.WebDavClient;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything the app does, without the screen: settings, card scan, plan, uploads, Wi-Fi on demand, battery, the
 * phone server. The camera screen and the phone web UI both drive it and both read {@link #tracker} snapshots.
 * <p>
 * Energy: Wi-Fi is switched on only for an upload or while the phone page is open, and switched off (if we turned
 * it on) as soon as neither needs it; the phone page closes itself after {@link #PHONE_IDLE_MS} without requests or
 * key presses. Nothing polls: Wi-Fi and battery changes arrive as broadcasts.
 */
final class SyncEngine implements Api {
    static final long WIFI_WAIT_MS = 60000;
    static final long PHONE_IDLE_MS = 120000;
    /** Below this the upload asks for confirmation; below CRITICAL it refuses. */
    static final int BATTERY_LOW = 10;
    static final int BATTERY_WARN = 20;
    static final int BATTERY_CRITICAL = 5;

    /** What the camera screen wants to hear about besides status changes. */
    interface Ui {
        void phoneClosed(String why);

        /** Internal memory below 50 KB at start (0.8.3). */
        void internalLow(long freeBytes);

        void wifiFailed(String why);
    }

    private static SyncEngine instance;

    /** True if the engine was made before (the activity is being made again in the same process). */
    static synchronized boolean exists() {
        return instance != null;
    }

    final Context ctx;
    final StatusTracker tracker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Ui ui;

    private volatile AppConfig config = AppConfig.empty();
    private File configFile;
    private File keyFile;
    private File card;
    private List<MediaScanner.Item> items;
    private Ledger ledger;
    private String ledgerProblem;
    private UploadPlan plan;
    private boolean scanning;
    /** Photos the user said must never go up; private storage, all profiles. */
    private Vetoes vetoes = Vetoes.inMemory();
    private ThumbCache thumbs = new ThumbCache(null);
    private Review review;
    private UploadPlan reviewOf;

    private volatile UploadRunner runner;
    private volatile boolean running;
    private boolean pendingUpload;
    private boolean pendingPhone;
    private TrustStore trust;

    private ApiServer server;
    private long lastKeyNs = System.nanoTime();
    boolean inWifiSettings;

    private int battery = -1;
    private volatile String batteryRaw = "";
    private boolean plugged;
    /** ACTION_POWER_CONNECTED seen (and no DISCONNECTED since): one more sign of external power. */
    private boolean powerConnected;
    private final SonyPower sonyPower = new SonyPower();

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent.getAction();
            log("Power event: " + a + " {" + PowerProbe.extras(intent) + "}");
            if (Intent.ACTION_POWER_CONNECTED.equals(a))
                powerConnected = true;
            else if (Intent.ACTION_POWER_DISCONNECTED.equals(a))
                powerConnected = false;
            pollPower();
        }
    };

    /** Held during an upload, so the camera does not let Wi-Fi or the CPU sleep (0.7.5: Wi-Fi dropped mid-upload). */
    private WifiManager.WifiLock wifiLock;
    private android.os.PowerManager.WakeLock wakeLock;

    private final BroadcastReceiver networkReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            NetworkInfo info = intent.getParcelableExtra(WifiManager.EXTRA_NETWORK_INFO);
            if (info != null)
                onNetwork(info.getDetailedState());
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            onBattery(intent);
        }
    };

    private final Runnable wifiTimeout = new Runnable() {
        @Override
        public void run() {
            boolean failed;
            synchronized (SyncEngine.this) {
                failed = pendingUpload || pendingPhone;
                if (pendingUpload) {
                    pendingUpload = false;
                    tracker.setState(readyState(), "No Wi-Fi connection");
                    tracker.setError("No Wi-Fi connection after " + WIFI_WAIT_MS / 1000 + " s");
                }
                pendingPhone = false;
            }
            if (failed) {
                Ui u = ui;
                if (u != null)
                    u.wifiFailed("No Wi-Fi connection after " + WIFI_WAIT_MS / 1000 + " s");
                releaseWifiIfIdle();
            }
        }
    };

    private final Runnable idleCheck = new Runnable() {
        @Override
        public void run() {
            ApiServer s = server;
            if (s == null || !s.running())
                return;
            long keyIdle = (System.nanoTime() - lastKeyNs) / 1000000L;
            if (s.idleMillis() > PHONE_IDLE_MS && keyIdle > PHONE_IDLE_MS && !running) {
                log("Phone page idle for " + PHONE_IDLE_MS / 60000 + " min: closing it (saves battery)");
                stopPhone("idle");
                Ui u = ui;
                if (u != null)
                    u.phoneClosed("idle");
                return;
            }
            main.postDelayed(this, 10000);
        }
    };

    static synchronized SyncEngine get(Context c) {
        if (instance == null)
            instance = new SyncEngine(c.getApplicationContext());
        return instance;
    }

    private SyncEngine(Context ctx) {
        this.ctx = ctx;
        tracker = new StatusTracker(BuildConfig.VERSION_NAME, null);
        tracker.setStamper(new StatusTracker.Stamper() {
            @Override
            public String stamp() {
                return CameraClock.format(CameraClock.now(), "HH:mm:ss");
            }
        });
    }

    void setUi(Ui u) {
        ui = u;
    }

    /** The app came to the front: listen for Wi-Fi and battery, load settings, scan the card. */
    void start() {
        ctx.registerReceiver(networkReceiver, new IntentFilter(WifiManager.NETWORK_STATE_CHANGED_ACTION));
        Intent b = ctx.registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null)
            onBattery(b);
        IntentFilter pf = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
        pf.addAction(Intent.ACTION_POWER_DISCONNECTED);
        pf.addAction("android.hardware.usb.action.USB_STATE");
        ctx.registerReceiver(powerReceiver, pf);
        log("Power sources: " + PowerProbe.describe(ctx));
        sonyPower.start();
        tracker.setWifi(isWifiConnected(), null, null);
        checkStorage();
        loadConfig();
        rescan();
    }

    /** The app leaves: stop everything, release receivers and Wi-Fi (blocks up to 5 s). */
    void shutdown() {
        UploadRunner r = runner;
        if (r != null) {
            log("Leaving the app: cancelling the upload");
            r.cancel();
        }
        stopPhoneServerOnly("leaving the app");
        main.removeCallbacks(wifiTimeout);
        main.removeCallbacks(idleCheck);
        synchronized (this) {
            pendingUpload = pendingPhone = false;
        }
        try {
            ctx.unregisterReceiver(networkReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        try {
            ctx.unregisterReceiver(batteryReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        try {
            ctx.unregisterReceiver(powerReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        sonyPower.stop();
    }

    void keyPressed() {
        lastKeyNs = System.nanoTime();
    }

    // --- settings ------------------------------------------------------------------------------------------

    private void loadConfig() {
        configFile = new File(ctx.getFilesDir(), "config.json");
        keyFile = new File(ctx.getFilesDir(), "KEY.BIN");
        vetoes = Vetoes.load(new File(ctx.getFilesDir(), "vetoes.json"));
        List<String> msgs = new ArrayList<String>();
        // Says whether internal memory was kept since the last start (a new key = the app's data was wiped)
        msgs.add("encryption key " + (keyFile.isFile() ? "kept" : "NEW (no saved settings can be opened)"));
        // 0.8.2 could leave the settings on the card (sealed passwords): never read again, deleted (0.8.4)
        File oldCard = new File(Logger.dir(), "CONFIG.JSN");
        if (oldCard.isFile() && oldCard.delete())
            msgs.add("old card copy " + oldCard.getName() + " deleted (settings live only in internal memory)");
        try {
            config = ConfigStore.load(configFile, keyFile, msgs);
        } catch (Throwable e) {
            config = AppConfig.empty();
            msgs.add("Settings crashed: " + e.getClass().getSimpleName());
        }
        log("== Settings");
        log("  " + ConfigStore.summary(configFile, config));
        for (String m : msgs)
            log("  " + m);
        for (String l : config.describe())
            log("  " + l);
        for (String p : config.problems())
            log("  Not ready: " + p);
    }

    @Override
    public AppConfig config() {
        return config;
    }

    /**
     * Saves the settings in internal memory, never anywhere else (0.8.3). If that fails: delete temp files left by
     * failed saves and try once more; then the old settings stay as they were (the save writes a temp file first)
     * and {@link InternalFullException} says so.
     */
    private void storeConfig(AppConfig c) throws IOException {
        log("Saving settings; internal " + Storage.describe(ctx.getFilesDir()));
        try {
            ConfigStore.save(configFile, c);
            return;
        } catch (IOException e) {
            log("Cannot save the settings in internal memory: " + e.getMessage());
        }
        long freed = freeInternal();
        try {
            ConfigStore.save(configFile, c);
            log("Settings saved after giving back " + PrivateSpace.human(freed));
        } catch (IOException e) {
            long free = Math.max(0, Storage.free(ctx.getFilesDir()));
            log("Still cannot save (" + e.getMessage() + "): internal " + Storage.describe(ctx.getFilesDir())
                    + "; the previous settings are kept");
            throw new InternalFullException("internal memory full (" + PrivateSpace.human(free) + " free): not saved");
        }
    }

    /** Deletes temp files left by failed saves (files and cache folders); returns the bytes given back. */
    private long freeInternal() {
        long freed = PrivateSpace.deleteTemps(ctx.getFilesDir());
        freed += PrivateSpace.deleteTemps(ctx.getCacheDir());
        return freed;
    }

    /** Internal memory below this at start: a warning on the camera (0.8.3; /data is ~0.9 MB and holds the APK). */
    private static final long LOW_INTERNAL = 50L * 1024;

    /** Logs free space inside and on the card and what the app keeps inside; gives space back when it is low. */
    private void checkStorage() {
        // On the card since 0.8.3, never in /data; no cache at all if the card cannot be written
        boolean card = !Logger.dir().getAbsolutePath().startsWith(ctx.getFilesDir().getParentFile().getAbsolutePath());
        thumbs = new ThumbCache(card ? new File(Logger.dir(), "CACHE") : null);
        try {
            File appDir = ctx.getFilesDir().getParentFile();
            File apk = new File(ctx.getApplicationInfo().sourceDir);
            log("== Storage: internal (/data) " + Storage.describe(ctx.getFilesDir()) + "; card "
                    + Storage.describe(Environment.getExternalStorageDirectory()));
            log("  same file system? app package folder " + Storage.describe(apk.getParentFile()) + "; /data/dalvik-cache "
                    + Storage.describe(new File("/data/dalvik-cache")) + "; /cache " + Storage.describe(new File("/cache")));
            File oldThumbs = new File(ctx.getCacheDir(), "thumbs"); // 0.8.2 and before kept previews in /data
            if (oldThumbs.isDirectory()) {
                long b = new ThumbCache(oldThumbs).clear();
                oldThumbs.delete();
                log("  old preview cache in internal memory deleted (" + PrivateSpace.human(b) + ")");
            }
            for (String l : PrivateSpace.describe(appDir))
                log("  " + l);
            log("  app package " + apk.getPath() + " " + PrivateSpace.human(apk.length()));
            if (!Logger.dir().getAbsolutePath().startsWith(ctx.getFilesDir().getAbsolutePath())) {
                // The card works: logs and reports an early version wrote inside (when the card failed) are old copies
                long old = PrivateSpace.deleteOldReports(ctx.getFilesDir());
                if (old > 0)
                    log("  deleted old logs and reports kept inside by an early version: " + PrivateSpace.human(old));
            }
            long temps = PrivateSpace.deleteTemps(ctx.getFilesDir()) + PrivateSpace.deleteTemps(ctx.getCacheDir());
            if (temps > 0)
                log("  deleted temp files left by failed saves: " + PrivateSpace.human(temps));
            final long free = Storage.free(ctx.getFilesDir());
            if (free >= 0 && free < LOW_INTERNAL) {
                log("  WARNING: internal memory almost full (" + PrivateSpace.human(free) + " free): settings may not save");
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        Ui u = ui;
                        if (u != null)
                            u.internalLow(free);
                    }
                }, 1500);
            }
        } catch (Throwable e) {
            log("Storage check failed: " + e);
        }
    }

    @Override
    public void saveConfig(AppConfig c) throws IOException {
        AppConfig before;
        synchronized (this) {
            if (running)
                throw new IllegalStateException("an upload is running: stop it first");
            storeConfig(c);
            before = config;
            config = c;
        }
        for (String ch : ConfigJson.changes(before, c))
            log("  Phone: " + ch);
        log("Settings saved from the phone: " + c.servers.size() + " servers; " + ConfigStore.summary(configFile, c));
        for (String p : c.problems())
            log("  Not ready: " + p);
        main.post(new Runnable() {
            @Override
            public void run() {
                rebuildPlan();
            }
        });
    }

    // --- scan and plan ---------------------------------------------------------------------------------------

    /** Read-only: lists folders, reads headers of new photos (INDEX.JSN), loads the ledger, builds the plan. */
    void rescan() {
        synchronized (this) {
            if (scanning || running)
                return;
            scanning = true;
        }
        tracker.setState(SyncStatus.State.STARTING, "Reading the card");
        card = Environment.getExternalStorageDirectory();
        final File cardRoot = card;
        final String state = Environment.getExternalStorageState();
        final int offset = CameraClock.offsetMinutes();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<String> fileLines = new ArrayList<String>();
                List<MediaScanner.Item> found = null;
                Ledger loaded = null;
                String ledgerError = null;
                try {
                    log("== Card scan (read-only)");
                    if (!Environment.MEDIA_MOUNTED.equals(state) && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
                        log("No memory card (" + state + ")");
                        return;
                    }
                    String problem = Logger.ensureDir();
                    if (problem != null)
                        log(problem);
                    MediaIndex index = MediaIndex.load(new File(Logger.dir(), "INDEX.JSN"));
                    MediaScanner.Result r = new MediaScanner(offset).scan(cardRoot, index);
                    try {
                        index.save();
                    } catch (IOException e) {
                        log("Could not save INDEX.JSN: " + e.getMessage());
                    }
                    long bytes = 0;
                    for (MediaScanner.Item it : r.items) {
                        bytes += it.size;
                        fileLines.add((it.captured == null ? "unknown            " : it.captured) + "  " + it.kind
                                + "  " + MediaScanner.mb(it.size) + "  " + it.dateSource + "  " + it.file.getPath());
                    }
                    log("Found " + r.items.size() + " files, " + MediaScanner.mb(bytes) + " in " + r.millis + " ms ("
                            + index.hits() + " dates from INDEX.JSN, " + index.misses() + " read)");
                    found = r.items;
                    File ledgerFile = new File(Logger.dir(), "LEDGER.JSN");
                    try {
                        loaded = Ledger.load(ledgerFile);
                        log("Ledger: " + loaded.size() + " files uploaded before");
                    } catch (IOException e) {
                        ledgerError = "Ledger " + ledgerFile + " unreadable (" + e.getMessage()
                                + "): uploads blocked so nothing goes up twice";
                        log(ledgerError);
                    }
                } catch (Throwable e) {
                    log("Scan crashed: " + e);
                    Logger.error("Scan crashed: " + e);
                } finally {
                    writeReport("STAGE1.TXT", fileLines);
                    final List<MediaScanner.Item> fItems = found;
                    final Ledger fLedger = loaded;
                    final String fError = ledgerError;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (SyncEngine.this) {
                                scanning = false;
                                items = fItems;
                                ledger = fLedger;
                                ledgerProblem = fError;
                            }
                            rebuildPlan();
                        }
                    });
                }
            }
        }).start();
    }

    /** Recomputes what is pending (main thread). */
    synchronized void rebuildPlan() {
        plan = null;
        if (items != null && ledger != null) {
            List<UploadPlan.Candidate> cands = new ArrayList<UploadPlan.Candidate>();
            String root = card.getAbsolutePath();
            for (MediaScanner.Item it : items) {
                String path = it.file.getAbsolutePath();
                String rel = path.startsWith(root + "/") ? path.substring(root.length() + 1) : path;
                cands.add(new UploadPlan.Candidate(it.file, rel, it.size, it.file.lastModified(),
                        it.captured == null ? null : it.day(), it.kind.name()));
            }
            plan = UploadPlan.build(cands, config, ledger, vetoes);
        }
        tracker.setPlan(plan, config);
        if (!running && !pendingUpload)
            showReady();
    }

    private synchronized void showReady() {
        SyncStatus.State st = readyState();
        String msg;
        switch (st) {
            case NOT_CONFIGURED:
                msg = ledgerProblem != null ? ledgerProblem : config.problems().isEmpty() ? "No memory card"
                        : config.problems().get(0);
                break;
            case NOTHING_TO_DO:
                msg = "Nothing to upload";
                break;
            default:
                msg = "Ready to upload";
        }
        SyncStatus last = tracker.snapshot();
        // Keep the result of the last run on screen until something new happens.
        if (last.state == SyncStatus.State.DONE || last.state == SyncStatus.State.STOPPED
                || last.state == SyncStatus.State.ERROR)
            return;
        tracker.setState(st, msg);
    }

    private synchronized SyncStatus.State readyState() {
        if (!config.problems().isEmpty() || ledgerProblem != null || plan == null)
            return SyncStatus.State.NOT_CONFIGURED;
        return plan.uploads.isEmpty() ? SyncStatus.State.NOTHING_TO_DO : SyncStatus.State.READY;
    }

    /** Back to the idle state after the user saw the result of a run. */
    void acknowledge() {
        if (running || pendingUpload)
            return;
        tracker.setState(readyState(), "Ready");
        showReady();
    }

    // --- upload --------------------------------------------------------------------------------------------

    @Override
    public SyncStatus status() {
        return tracker.snapshot();
    }

    @Override
    public synchronized Refusal startUpload(boolean force) {
        if (running || pendingUpload)
            return new Refusal("busy", "an upload is already running");
        if (scanning)
            return new Refusal("busy", "still reading the card");
        if (ledgerProblem != null)
            return new Refusal("not_configured", ledgerProblem);
        if (!config.problems().isEmpty())
            return new Refusal("not_configured", config.problems().get(0));
        if (plan == null)
            return new Refusal("no_card", "no memory card");
        if (plan.uploads.isEmpty())
            return new Refusal("nothing_to_do", "nothing to upload");
        if (CameraClock.now().getTime() < BuildConfig.BUILD_TIME - 24L * 3600 * 1000)
            return new Refusal("clock_wrong", "camera clock says " + CameraClock.describe()
                    + ", before this app was built: set the date in the camera menu");
        if (battery >= 0 && !externalPower()) {
            if (battery < BATTERY_CRITICAL)
                return new Refusal("battery_critical", "battery at " + battery + " %: charge the camera first");
            if (battery < BATTERY_LOW && !force)
                return new Refusal("battery_low", "battery at " + battery + " %: start anyway?");
        }
        pendingUpload = true;
        if (isWifiConnected()) {
            WifiRestore.ensureOn(ctx); // marks Wi-Fi as used
            beginRun();
        } else {
            tracker.setState(SyncStatus.State.WAITING_WIFI, "Turning on Wi-Fi");
            WifiRestore.ensureOn(ctx);
            main.removeCallbacks(wifiTimeout);
            main.postDelayed(wifiTimeout, WIFI_WAIT_MS);
        }
        return null;
    }

    private synchronized void beginRun() {
        if (!pendingUpload || running)
            return;
        pendingUpload = false;
        running = true;
        main.removeCallbacks(wifiTimeout);
        final AppConfig cfg = config;
        final List<UploadPlan.Upload> uploads = UploadPlan.ordered(plan.uploads, cfg.uploadOrder);
        final Ledger led = ledger;
        tracker.runStarted(uploads);
        final List<String> report = java.util.Collections.synchronizedList(new ArrayList<String>());
        final UploadRunner.Listener lines = new UploadRunner.Listener() {
            @Override
            public void line(String s) {
                report.add(s);
                Logger.info(s);
            }
        };
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<DavClients> davs = new ArrayList<DavClients>();
                long t0 = System.nanoTime();
                int batteryStart = battery;
                String rawStart = batteryRaw;
                long bytes = 0;
                for (UploadPlan.Upload u : uploads)
                    bytes += u.source.size;
                UploadRunner.Summary s = null;
                try {
                    int parallel = Math.max(1, Math.min(cfg.parallel, uploads.size()));
                    log("== Upload " + uploads.size() + " files, " + UploadRunner.mb(bytes) + "; battery "
                            + batteryText() + ", TLS " + cfg.tlsMode + ", order " + cfg.uploadOrder + ", "
                            + parallel + " at a time", report);
                    TrustStore ts = trust();
                    List<UploadRunner.Clients> workers = new ArrayList<UploadRunner.Clients>();
                    for (int w = 0; w < parallel; w++) { // each worker its own connections
                        DavClients d = new DavClients(cfg, ts, new DavClients.Log() {
                            @Override
                            public void line(String l) {
                                log(l, report);
                            }
                        });
                        davs.add(d);
                        workers.add(d);
                    }
                    UploadRunner r = new UploadRunner(workers, led, tracker.runnerListener(lines));
                    r.setNetwork(network);
                    stopRequestedNs = 0; // a Stop of an earlier run must not be timed again
                    hold("upload", true);
                    runner = r;
                    s = r.run(uploads, CameraClock.format(CameraClock.now(), "yyyy-MM-dd HH:mm:ss"));
                    log("== Done: " + s.uploaded + " uploaded, " + s.alreadyOnServer + " already on the server, "
                            + s.conflicts + " not overwritten, " + s.failed + " failed"
                            + (s.locked > 0 ? ", " + s.locked + " locked in Nextcloud (next upload)" : ""), report);
                    log("Sent " + UploadRunner.mb(s.bytesSent) + " at " + s.mbPerSecond() + " (sending only); "
                            + (s.totalMs / 1000) + " s in all = " + UploadRunner.mbps(s.bytesSent, s.totalMs) + " overall (wall clock, "
                            + workers.size() + " at a time), " + connections(davs) + " TLS connections", report);
                    if (s.stoppedBecause != null)
                        log("STOPPED: " + s.stoppedBecause, report);
                    long stopNs = stopRequestedNs;
                    if (stopNs != 0)
                        log("Stopped " + (System.nanoTime() - stopNs) / 1000000L + " ms after Stop", report);
                } catch (Throwable e) {
                    log("Upload crashed: " + e, report);
                    Logger.error("Upload crashed: " + e);
                    s = new UploadRunner.Summary();
                    s.stoppedBecause = "the upload crashed (" + e.getClass().getSimpleName() + "): see LOG.TXT";
                } finally {
                    hold("upload", false);
                    for (DavClients d : davs)
                        d.closeAll();
                    runner = null;
                    // Energy measurement: battery used per 100 MB sent
                    long secs = (System.nanoTime() - t0) / 1000000000L;
                    int batteryEnd = battery;
                    String per = "";
                    if (batteryStart >= 0 && batteryEnd >= 0 && s != null && s.bytesSent > 0 && !externalPower())
                        per = String.format(java.util.Locale.US, ", %.1f %%/100 MB",
                                (batteryStart - batteryEnd) * 100.0 * 1048576.0 / s.bytesSent);
                    log("Energy: battery " + batteryStart + " % -> " + batteryEnd + " % in " + secs + " s" + per
                            + " (raw " + rawStart + " -> " + batteryRaw + ")", report);
                    writeReport("STAGE2.TXT", report);
                    final UploadRunner.Summary fs = s;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (SyncEngine.this) {
                                running = false;
                            }
                            tracker.runEnded(fs);
                            rebuildPlan();
                            releaseWifiIfIdle();
                        }
                    });
                }
            }
        }).start();
    }

    @Override
    public void stopUpload() {
        boolean wasPending;
        synchronized (this) {
            wasPending = pendingUpload;
            pendingUpload = false;
        }
        if (wasPending) {
            main.removeCallbacks(wifiTimeout);
            tracker.setState(readyState(), "Ready");
            releaseWifiIfIdle();
        }
        UploadRunner r = runner;
        if (r != null) {
            stopRequestedNs = System.nanoTime();
            log("Stop requested");
            r.pause(false);
            r.cancel();
        }
    }

    /**
     * Options on the camera: how uploads are encrypted (device.tlsMode): "auto" (the camera's own TLS 1.2, faster
     * native code; BouncyCastle only if it cannot connect; since 0.8.0), "native" (the camera's TLS only) or "chacha"
     * (BouncyCastle only). Every mode checks the certificate the same way. False while an upload runs.
     */
    /** When Stop was pressed during the current run (System.nanoTime), 0 if not: to log how long stopping took. */
    private volatile long stopRequestedNs;

    /** Options on the camera: upload order (device.uploadOrder), "date" or "jpgFirst". False while an upload runs. */
    boolean setUploadOrder(String order) {
        synchronized (this) {
            if (running)
                return false;
            config.uploadOrder = order;
            try {
                storeConfig(config);
            } catch (IOException e) {
                log("Cannot save the upload order: " + e.getMessage());
            }
        }
        log("Option: upload order = " + order);
        return true;
    }

    boolean setTlsMode(String mode) {
        synchronized (this) {
            if (running)
                return false;
            config.tlsMode = mode;
            try {
                storeConfig(config);
            } catch (IOException e) {
                log("Cannot save the encryption setting: " + e.getMessage());
            }
        }
        log("Option: upload encryption = " + mode);
        return true;
    }

    /** Options on the camera: switch the screen output off during long uploads (device.panelOff). */
    void setPanelOff(boolean on) {
        synchronized (this) {
            config.panelOff = on;
            try {
                storeConfig(config);
            } catch (IOException e) {
                log("Cannot save the screen setting: " + e.getMessage());
            }
        }
        log("Option: switch the screen off while uploading = " + (on ? "yes" : "no"));
    }

    @Override
    public Refusal setActiveProfile(String id) {
        AppConfig.Profile p;
        synchronized (this) {
            if (running || pendingUpload)
                return new Refusal("busy", "an upload is running: stop it first");
            p = config.profile(id);
            if (p == null)
                return new Refusal("unknown_profile", "no such profile");
            AppConfig.Profile was = config.activeProfile();
            if (was == p)
                return null;
            config.activeProfile = p.id;
            try {
                storeConfig(config);
            } catch (IOException e) {
                log("Cannot save the active profile: " + e.getMessage());
            }
        }
        log("Profile: " + config.profileName(p) + " (" + config.activeRules().size() + " rules)");
        main.post(new Runnable() {
            @Override
            public void run() {
                rebuildPlan();
            }
        });
        return null;
    }

    // --- review and vetoes ----------------------------------------------------------------------------------

    @Override
    public synchronized Review review() {
        if (plan == null)
            return null;
        if (reviewOf != plan) {
            review = Review.of(plan);
            reviewOf = plan;
        }
        return review;
    }

    @Override
    public byte[] thumbnail(String shotId) {
        UploadPlan.Candidate c;
        synchronized (this) {
            Review r = review();
            Review.Shot s = r == null ? null : r.shot(shotId);
            c = s == null ? null : s.thumbSource();
        }
        return c == null ? null : thumbs.get(c.file, c.cardPath, c.size, c.mtimeMs);
    }

    @Override
    public Refusal setVeto(List<String> shotIds, boolean veto) {
        int changed;
        synchronized (this) {
            if (running || pendingUpload)
                return new Refusal("busy", "an upload is running: stop it first");
            Review r = review();
            if (r == null)
                return new Refusal("busy", "still reading the card");
            changed = r.setVeto(vetoes, shotIds, veto);
            // the grid shows the change at once; the plan follows on the main thread
            for (String id : shotIds) {
                Review.Shot s = r.shot(id);
                if (s != null)
                    s.vetoed = veto;
            }
            if (changed > 0)
                try {
                    vetoes.save();
                } catch (IOException e) {
                    log("Cannot save the vetoed photos: " + e.getMessage());
                }
        }
        if (changed > 0) {
            log((veto ? "Vetoed " : "Allowed again ") + shotIds.size() + " photos (" + changed + " files); "
                    + vetoes.size() + " vetoed in all");
            main.post(new Runnable() {
                @Override
                public void run() {
                    rebuildPlan();
                }
            });
        }
        return null;
    }

    @Override
    public Refusal pauseUpload(boolean pause) {
        UploadRunner r = runner;
        if (r == null)
            return new Refusal("not_running", "no upload is running");
        r.pause(pause);
        if (pause)
            tracker.setPausing(true);
        log(pause ? "Pause requested (after the current file)" : "Resume requested");
        return null;
    }

    boolean busy() {
        return running || pendingUpload;
    }

    boolean paused() {
        UploadRunner r = runner;
        return r != null && r.isPaused();
    }

    // --- Wi-Fi ---------------------------------------------------------------------------------------------

    boolean isWifiConnected() {
        NetworkInfo n = ((ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE))
                .getNetworkInfo(ConnectivityManager.TYPE_WIFI);
        return n != null && n.isConnected();
    }

    private void onNetwork(NetworkInfo.DetailedState state) {
        switch (state) {
            case CONNECTED:
                WifiManager w = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = w.getConnectionInfo();
                String ip = Formatter.formatIpAddress(info.getIpAddress());
                tracker.setWifi(true, info.getSSID(), ip);
                log("Wi-Fi connected to " + info.getSSID() + " (" + ip + ")");
                boolean phone;
                synchronized (this) {
                    phone = pendingPhone;
                    pendingPhone = false;
                }
                if (phone)
                    startPhoneServer();
                beginRun();
                if (!pendingUpload && !pendingPhone)
                    main.removeCallbacks(wifiTimeout);
                break;
            case DISCONNECTED:
            case FAILED:
                if (tracker.snapshot().wifiConnected) {
                    tracker.setWifi(false, null, null);
                    log("Wi-Fi " + state.name().toLowerCase(java.util.Locale.US) + (running ? " during the upload" : "")
                            + ": " + wifiDetail());
                }
                break;
            default:
                ApiServer s = server;
                if (s != null && s.running()) // the phone page drops after a while (0.8.2): see what Wi-Fi does
                    log("Wi-Fi " + state.name().toLowerCase(java.util.Locale.US) + " (phone page open): " + wifiDetail());
                break;
        }
    }

    /** Switches Wi-Fi off (if we turned it on) when no upload, phone page or Wi-Fi settings need it. */
    void releaseWifiIfIdle() {
        synchronized (this) {
            if (running || pendingUpload || pendingPhone || inWifiSettings || (server != null && server.running()))
                return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                WifiRestore.restore(ctx, 5000);
            }
        }).start();
    }

    // --- phone page ----------------------------------------------------------------------------------------

    /** Opens the phone page: Wi-Fi on, then the server on port 8080. */
    void startPhone() {
        lastKeyNs = System.nanoTime();
        if (server != null && server.running())
            return;
        if (isWifiConnected()) {
            WifiRestore.ensureOn(ctx);
            startPhoneServer();
        } else {
            synchronized (this) {
                pendingPhone = true;
            }
            WifiRestore.ensureOn(ctx);
            main.removeCallbacks(wifiTimeout);
            main.postDelayed(wifiTimeout, WIFI_WAIT_MS);
        }
    }

    private void startPhoneServer() {
        if (server == null) {
            server = new ApiServer(this, new ApiServer.Assets() {
                @Override
                public byte[] get(String path) throws IOException {
                    return asset("web/" + path);
                }
            }, null);
        } else {
            server.newPin();
        }
        try {
            server.start(ApiServer.PORT);
            log("Phone page on http://" + tracker.snapshot().wifiIp + ":" + ApiServer.PORT + "/");
            hold("phone", true);
            main.removeCallbacks(idleCheck);
            main.postDelayed(idleCheck, 10000);
        } catch (IOException e) {
            log("Cannot start the phone page: " + e.getMessage());
            Ui u = ui;
            if (u != null)
                u.phoneClosed("error: " + e.getMessage());
        }
    }

    /** Closes the phone page and lets Wi-Fi go if nothing else needs it; why goes to the log (0.8.2). */
    void stopPhone(String why) {
        synchronized (this) {
            pendingPhone = false;
        }
        stopPhoneServerOnly(why);
        releaseWifiIfIdle();
    }

    private void stopPhoneServerOnly(String why) {
        main.removeCallbacks(idleCheck);
        ApiServer s = server;
        if (s != null && s.running()) {
            s.stop();
            log("Phone page closed (" + why + ")");
        }
        hold("phone", false);
    }

    ApiServer phoneServer() {
        return server;
    }

    boolean phoneWaiting() {
        return pendingPhone;
    }

    private byte[] asset(String path) throws IOException {
        InputStream in;
        try {
            in = ctx.getAssets().open(path);
        } catch (IOException e) {
            return null;
        }
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0)
                b.write(buf, 0, n);
            return b.toByteArray();
        } finally {
            in.close();
        }
    }

    // --- test connection -----------------------------------------------------------------------------------

    @Override
    public Map<String, Object> testConnection(SyncConfig conn) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        if (!isWifiConnected()) {
            m.put("ok", false);
            m.put("code", "no_wifi");
            m.put("error", "the camera is not on Wi-Fi");
            return m;
        }
        final String[] tls = {null};
        long t0 = System.nanoTime();
        WebDavClient dav = null;
        try {
            dav = DavClients.create(conn, trust(), DavClients.modeOf(config.tlsMode), new DavClients.Log() {
                @Override
                public void line(String s) {
                    tls[0] = s;
                }
            });
            dav.size("");
            m.put("ok", true);
            m.put("tls", tls[0] == null ? "" : tls[0].substring(tls[0].indexOf(": ") + 2));
            m.put("ms", (System.nanoTime() - t0) / 1000000L);
            log("Connection test to " + conn.hostHeader() + " as " + conn.user + ": OK");
        } catch (WebDavClient.WebDavException e) {
            m.put("ok", false);
            m.put("code", e.status == 401 ? "auth" : "http");
            m.put("status", (long) e.status);
            m.put("error", e.status == 401 ? "Nextcloud refused the user or app password" : e.getMessage());
            log("Connection test to " + conn.hostHeader() + ": HTTP " + e.status);
        } catch (CertificateValidationException e) {
            m.put("ok", false);
            m.put("code", "certificate");
            m.put("error", "certificate rejected: " + e.getMessage());
            log("Connection test to " + conn.hostHeader() + ": certificate rejected: " + e.getMessage());
        } catch (Exception e) {
            m.put("ok", false);
            m.put("code", "network");
            m.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            log("Connection test to " + conn.hostHeader() + ": " + e);
        } finally {
            if (dav != null)
                dav.close();
            if (!running)
                tracker.setWifi(isWifiConnected(), tracker.snapshot().wifiSsid, tracker.snapshot().wifiIp);
        }
        return m;
    }

    private synchronized TrustStore trust() throws IOException {
        if (trust == null)
            trust = TrustStore.bundled();
        return trust;
    }

    // --- battery -------------------------------------------------------------------------------------------

    private void onBattery(Intent i) {
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int p = level < 0 || scale <= 0 ? -1 : level * 100 / scale;
        int src = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        // External power: plugged in (AC/USB), or the battery says it is charging or full (we do not know yet
        // which of the two the RX100 V reports on a USB supply: both are logged)
        boolean kernel = PowerProbe.sysfsOnline();
        // The kernel's value is only logged until a LOG.TXT shows it is right on the RX100 V
        boolean pl = src != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL || powerConnected;
        // Raw values for energy measurements: % is coarse, the voltage moves sooner.
        batteryRaw = level + "/" + scale + ", " + i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) + " mV";
        boolean was;
        synchronized (this) {
            battery = p;
            was = plugged;
            plugged = pl;
        }
        if (!powerLogged || was != pl) {
            powerLogged = true;
            log("Power: " + (pl ? "external" : "battery") + " (plugged=" + src + " " + plugName(src) + ", status=" + status
                    + " " + statusName(status) + ", kernel online " + kernel + ", power connected event " + powerConnected
                    + ", " + batteryRaw + ")"
                    + (pl ? ": no dimming, no battery limits, the camera stays on while the app is open" : ""));
        }
        tracker.setBattery(p, pl || manualPower);
    }

    private boolean powerLogged;

    /** Reads the battery broadcast and the kernel again (heartbeat, power events): the broadcast may not come. */
    void pollPower() {
        try {
            Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null)
                onBattery(b);
        } catch (Throwable e) {
            log("Power: cannot read the battery (" + e + ")");
        }
    }

    private String lastPowerKey;

    /**
     * For the heartbeat: Wi-Fi link and the power sources; the full power dump only when something in it changed
     * other than voltage, current and temperature (0.8.2: shorter lines, LOG.TXT grew fast).
     */
    String heartbeatDetail() {
        String dump = PowerProbe.describe(ctx);
        String key = dump.replaceAll("(voltage|voltage_now|current_now|temperature)=-?\\d+", "");
        boolean changed = !key.equals(lastPowerKey);
        lastPowerKey = key;
        return "wifi " + wifiDetail() + "; power " + (plugged ? "external" : manualPower ? "plugged in (option)" : "battery")
                + (changed ? " [" + dump + "]" : " (sources unchanged)");
    }

    /** {rssi dBm, link Mbps} while connected, else null (upload screen). */
    int[] wifiSignal() {
        try {
            if (!isWifiConnected())
                return null;
            WifiInfo i = ((WifiManager) ctx.getSystemService(Context.WIFI_SERVICE)).getConnectionInfo();
            return i == null ? null : new int[]{i.getRssi(), i.getLinkSpeed()};
        } catch (Throwable e) {
            return null;
        }
    }

    /** "connected 'Casa' rssi -61 dBm 65 Mbps supplicant COMPLETED" or "off". */
    String wifiDetail() {
        try {
            WifiManager w = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (!w.isWifiEnabled())
                return "off";
            WifiInfo i = w.getConnectionInfo();
            return (isWifiConnected() ? "connected" : "not connected") + (i == null ? "" : " " + i.getSSID() + " rssi "
                    + i.getRssi() + " dBm " + i.getLinkSpeed() + " Mbps supplicant " + i.getSupplicantState())
                    + (wifiLock != null && wifiLock.isHeld() ? " (locked)" : "");
        } catch (Throwable e) {
            return "unknown (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** Who needs the locks now: "upload", "phone" (0.8.2: the phone page dropped after a while without them). */
    private final java.util.Set<String> holders = new java.util.TreeSet<String>();

    private synchronized void hold(String who, boolean on) {
        if (on == holders.contains(who))
            return; // nothing changes (e.g. the phone page closed that never opened)
        boolean before = !holders.isEmpty();
        if (on)
            holders.add(who);
        else
            holders.remove(who);
        boolean after = !holders.isEmpty();
        if (before != after)
            holdLocks(after, who);
        else
            log("Locks: " + who + (on ? " also needs them" : " done, still held for " + holders));
    }

    private synchronized void holdLocks(boolean hold, String who) {
        try {
            if (hold) {
                if (wifiLock == null) {
                    wifiLock = ((WifiManager) ctx.getSystemService(Context.WIFI_SERVICE))
                            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ncsync-upload");
                    wifiLock.setReferenceCounted(false);
                    wakeLock = ((android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE))
                            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "ncsync-upload");
                    wakeLock.setReferenceCounted(false);
                }
                wifiLock.acquire();
                wakeLock.acquire();
                log("Wi-Fi lock (high performance) and wake lock held (" + who + ")");
            } else if (wifiLock != null) {
                wifiLock.release();
                wakeLock.release();
                log("Wi-Fi lock and wake lock released (" + who + " done)");
            }
        } catch (Throwable e) {
            log("Cannot " + (hold ? "hold" : "release") + " the Wi-Fi / wake lock (" + e + ")");
        }
    }

    /** After a network error mid-upload: wait for Wi-Fi, asking it to reconnect every 10 s. */
    private final UploadRunner.Network network = new UploadRunner.Network() {
        @Override
        public boolean isDown() {
            return !isWifiConnected();
        }

        @Override
        public boolean awaitBack(long maxMs, UploadRunner runner) throws InterruptedException {
            long t0 = System.nanoTime();
            long nextKick = 0;
            log("Network lost during the upload: " + wifiDetail());
            while ((System.nanoTime() - t0) / 1000000L < maxMs) {
                if (runner.isCancelled())
                    return false;
                long ms = (System.nanoTime() - t0) / 1000000L;
                if (isWifiConnected()) {
                    Thread.sleep(2000); // let DHCP and DNS settle
                    if (isWifiConnected()) {
                        log("Network back after " + (ms + 2000) / 1000 + " s: " + wifiDetail());
                        return true;
                    }
                }
                if (ms >= nextKick) {
                    nextKick = ms + 10000;
                    WifiManager w = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
                    if (!w.isWifiEnabled())
                        WifiRestore.ensureOn(ctx);
                    else
                        w.reconnect();
                    log("Network: asking Wi-Fi to reconnect (" + ms / 1000 + " s): " + wifiDetail());
                }
                Thread.sleep(1000);
            }
            log("Network not back after " + maxMs / 1000 + " s: " + wifiDetail());
            return false;
        }
    };

    private static String plugName(int src) {
        switch (src) {
            case 0: return "none";
            case BatteryManager.BATTERY_PLUGGED_AC: return "AC";
            case BatteryManager.BATTERY_PLUGGED_USB: return "USB";
            case 4: return "wireless";
            default: return "?";
        }
    }

    private static String statusName(int s) {
        switch (s) {
            case BatteryManager.BATTERY_STATUS_CHARGING: return "charging";
            case BatteryManager.BATTERY_STATUS_DISCHARGING: return "discharging";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: return "not charging";
            case BatteryManager.BATTERY_STATUS_FULL: return "full";
            default: return "unknown";
        }
    }

    private static int connections(List<DavClients> davs) {
        int n = 0;
        for (DavClients d : davs)
            n += d.connectionsOpened();
        return n;
    }

    /**
     * Options > "Plugged in" (0.8.1): the camera does not tell the app about a USB supply (Android, kernel and
     * Sony's status all stay the same: Biel's test, 0.7.9), so Biel says it. Not saved: off again at the next start.
     */
    private volatile boolean manualPower;

    void setManualPower(boolean on) {
        manualPower = on;
        log("Option: plugged in = " + (on ? "yes (no dimming, no battery limits)" : "no"));
        tracker.setBattery(battery, externalPower());
    }

    boolean manualPower() {
        return manualPower;
    }

    /** Options on the camera: files sent at the same time (device.parallel), 1 or 2. False while an upload runs. */
    boolean setParallel(int n) {
        synchronized (this) {
            if (running)
                return false;
            config.parallel = n;
            try {
                storeConfig(config);
            } catch (IOException e) {
                log("Cannot save the parallel setting: " + e.getMessage());
            }
        }
        log("Option: uploads at a time = " + n);
        return true;
    }

    /** On a charger or USB supply: the battery-saving measures are off (Biel, 0.7.4). */
    boolean externalPower() {
        return plugged || manualPower;
    }

    String batteryText() {
        return battery < 0 ? "unknown" : battery + " %" + (plugged ? " (charging)" : manualPower ? " (plugged in, option)" : "");
    }

    int battery() {
        return battery;
    }

    boolean batteryWarning() {
        return battery >= 0 && battery < BATTERY_WARN && !externalPower();
    }

    // --- diagnostics: speed test (0.2.1, measurement only) -----------------------------------------------------

    /** Card read, crypto and the same JPG uploaded three ways into <folder>/_speedtest/ (each deleted after). */
    synchronized boolean startSpeedTest() {
        if (running || pendingUpload || scanning || items == null)
            return false;
        running = true;
        final List<MediaScanner.Item> all = items;
        final AppConfig cfg = config;
        final List<String> lines = new ArrayList<String>();
        tracker.setState(SyncStatus.State.CONNECTING, "Speed test");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    speed(lines, "== Speed test " + BuildConfig.VERSION_NAME + " (nothing on the card changes)");
                    speed(lines, SpeedTest.heap());
                    speed(lines, "1/3 reading the card...");
                    MediaScanner.Item big = null;
                    for (MediaScanner.Item it : all)
                        if (big == null || it.size > big.size)
                            big = it;
                    if (big != null)
                        speed(lines, SpeedTest.cardRead(big.file));
                    writeSpeed(lines);
                    speed(lines, "2/3 encryption, 8 MB per cipher (up to a minute)...");
                    // each cipher's line is shown and saved as soon as it is measured
                    List<String> c = new ArrayList<String>() {
                        @Override
                        public boolean add(String l) {
                            speed(lines, "crypto 8 MB, " + l);
                            writeSpeed(lines);
                            return super.add(l);
                        }
                    };
                    SpeedTest.crypto(8 * 1024 * 1024, c);
                    speedNetwork(all, cfg, lines);
                    speed(lines, "Speed test done: see NCSYNC/SPEED.TXT");
                } catch (Throwable e) {
                    speed(lines, "Speed test interrupted: " + e);
                } finally {
                    writeSpeed(lines);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (SyncEngine.this) {
                                running = false;
                            }
                            tracker.setState(readyState(), "Speed test done: NCSYNC/SPEED.TXT");
                            releaseWifiIfIdle();
                        }
                    });
                }
            }
        }).start();
        return true;
    }

    /** SPEED.TXT with what is measured so far: written after each step, so leaving early keeps the results. */
    private void writeSpeed(List<String> lines) {
        try {
            Logger.ensureDir();
            PrintWriter w = new PrintWriter(new FileWriter(new File(Logger.dir(), "SPEED.TXT")));
            w.println("Speed test, " + BuildConfig.VERSION_NAME + ", camera time " + CameraClock.describe());
            synchronized (lines) {
                for (String l : lines)
                    w.println(l);
            }
            w.close();
        } catch (IOException e) {
            log("Could not write SPEED.TXT: " + e);
        }
    }

    private void speedNetwork(List<MediaScanner.Item> all, AppConfig cfg, List<String> lines) throws Exception {
        AppConfig.Rule rule = null;
        for (AppConfig.Rule r : cfg.activeRules())
            if (r.enabled && rule == null)
                rule = r;
        SyncConfig conn = rule == null ? null : cfg.connection(rule.accountId);
        if (conn == null || !cfg.problems().isEmpty()) {
            speed(lines, "network: skipped, settings not ready");
            return;
        }
        MediaScanner.Item pick = null;
        for (MediaScanner.Item it : all)
            if (it.kind == MediaScanner.Kind.JPG && it.size > 0
                    && (pick == null || Math.abs(it.size - 4000000L) < Math.abs(pick.size - 4000000L)))
                pick = it;
        if (pick == null) {
            speed(lines, "network: no JPG on the card to send");
            return;
        }
        if (!isWifiConnected()) {
            WifiRestore.ensureOn(ctx);
            long t0 = System.nanoTime();
            while (!isWifiConnected() && System.nanoTime() - t0 < WIFI_WAIT_MS * 1000000L)
                Thread.sleep(500);
            if (!isWifiConnected()) {
                speed(lines, "network: no Wi-Fi connection, skipped");
                return;
            }
        } else {
            WifiRestore.ensureOn(ctx);
        }
        String top = AppConfig.expand(rule.folderTemplate, "2000-01-01", "JPG").split("/")[0];
        String folder = (rule.folderTemplate.replace("/", "").startsWith("{") ? "NCSYNC" : top) + "/_speedtest";
        TrustStore ts = trust();
        String[] labels = {"BC AES-GCM", "BC ChaCha20", "native TLS 1.2"};
        String[] tags = {"BCGCM", "BCCHACHA", "NATIVE"};
        DavClients.Mode[] modes = {DavClients.Mode.BC_AES_GCM, DavClients.Mode.BC_CHACHA, DavClients.Mode.NATIVE};
        speed(lines, "3/3 network: " + UploadRunner.mb(pick.size) + " sent 3 ways; Wi-Fi " + wifiDetail());
        for (int v = 0; v < 3; v++) {
            final String label = labels[v];
            speed(lines, "sending with " + label + " (" + (v + 1) + "/3)...");
            final List<String> fl = lines;
            WebDavClient dav = DavClients.create(conn, ts, modes[v], new DavClients.Log() {
                @Override
                public void line(String s) {
                    speed(fl, label + ": " + s);
                }
            });
            try {
                speed(lines, SpeedTest.upload(label, dav, pick.file, folder, folder + "/" + tags[v] + "_" + pick.file.getName()));
            } finally {
                dav.close();
            }
            writeSpeed(lines);
        }
        speed(lines, SpeedTest.heap());
    }

    private void speed(List<String> lines, String l) {
        synchronized (lines) {
            lines.add(l);
        }
        log(l);
    }

    // --- log and reports -----------------------------------------------------------------------------------

    void log(String line) {
        Logger.info(line);
        if (line.length() > 0)
            tracker.log(line);
    }

    private void log(String line, List<String> report) {
        synchronized (report) {
            report.add(line);
        }
        log(line);
    }

    @Override
    public List<String> log(int lines) {
        return tracker.logTail(lines);
    }

    @Override
    public void note(String line) {
        log(line);
    }

    @Override
    public File reportFile(String name) {
        return name.equals("LOG.TXT") ? Logger.file() : new File(Logger.dir(), name);
    }

    private void writeReport(String name, List<String> lines) {
        try {
            String problem = Logger.ensureDir();
            if (problem != null)
                Logger.info(problem);
            PrintWriter w = new PrintWriter(new FileWriter(new File(Logger.dir(), name)));
            w.println(name + ", " + BuildConfig.VERSION_NAME + ", camera time " + CameraClock.describe());
            synchronized (lines) {
                for (String l : lines)
                    w.println(l);
            }
            w.close();
        } catch (IOException e) {
            Logger.error("Could not write " + name + ": " + e);
        }
    }
}
