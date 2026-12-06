package com.github.akabilih.ncupload.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.animation.AlphaAnimation;
import android.text.TextUtils;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.status.StatusTracker;
import com.github.akabilih.ncupload.status.SyncStatus;
import com.github.akabilih.ncupload.sync.Review;
import com.github.akabilih.ncupload.web.Api;
import com.github.akabilih.ncupload.web.ApiServer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The camera screen (640x480, D-pad): Home (what is pending, by rule), Upload (progress), Phone setup (URL, QR and
 * PIN for the phone page) and Options. All the work is in {@link SyncEngine}; this class draws its snapshots at most
 * twice a second and maps the camera keys. Photos on the card are only read, never changed.
 */
public class MainActivity extends Activity implements SyncEngine.Ui {
    // Camera button scan codes (com.sony.scalar.sysutil.ScalarInput), copied so we need no Sony stubs.
    private static final int ISV_KEY_UP = 103;
    private static final int ISV_KEY_DOWN = 108;
    private static final int ISV_KEY_LEFT = 105;
    private static final int ISV_KEY_RIGHT = 106;
    private static final int ISV_KEY_ENTER = 232;
    private static final int ISV_KEY_SK1 = 229;
    private static final int ISV_KEY_MENU = 514;
    private static final int ISV_KEY_SK2 = 513;
    private static final int ISV_KEY_DELETE = 595;
    // Dials (OpenMemories-Framework ScalarInput stub): which one is the RX100 V rear wheel is not documented, so all
    // of them move the selection; clockwise = next / down
    private static final int[] DIAL_CW = {522, 525, 528, 635};
    private static final int[] DIAL_CCW = {523, 526, 529, 634};

    private static final long REDRAW_MS = 500;
    /** Until a run has measured the speed: 0.21 MB/s was measured on the camera (0.2.0). */
    private static final long DEFAULT_SPEED = 220000;

    enum Screen {HOME, UPLOAD, PHONE, OPTIONS, PROFILE, REVIEW}

    /** Options, in screen order. */
    private static final int OPT_PROFILE = 0, OPT_SIZE = 1, OPT_PANEL = 2, OPT_TLS = 3, OPT_ORDER = 4, OPT_PARALLEL = 5,
            OPT_PLUGGED = 6, OPT_WIFI = 7, OPT_RESCAN = 8, OPT_SPEED = 9, OPT_LOG = 10, OPT_ABOUT = 11, OPT_SHOT = 12,
            OPT_EXIT = 13;

    /** Options > upload encryption: config.json device.tlsMode values, in the order the option steps through. */
    private static final String[] TLS_MODES = {"auto", "native", "chacha"};
    private static final int[] TLS_LABELS = {R.string.tls_auto, R.string.tls_native, R.string.tls_bc};

    /** Profile colours by position (same list as the phone page, app.js PROFILE_COLORS). */
    static final int[] PROFILE_COLORS = {0xff0082c9, 0xffd9682b, 0xff2e9e6b, 0xffb5509c, 0xff7a66d9, 0xffb08a12};

    private final Handler handler = new Handler();
    private SyncEngine engine;
    private boolean started;
    /** "Who uploads?" was shown in this process (the camera kills the process when the app is left). */
    private static boolean whoAsked;
    private boolean exitRequested;
    /** Stop pressed on the upload screen: the upload ends, the app stays open (0.7.9). */
    private boolean stopping;
    private boolean exiting;
    private Screen screen = Screen.HOME;

    // header and shared parts
    private Icons wifiIcon;
    private Icons batteryIcon;
    private TextView wifiText;
    private TextView batteryText;
    private LinearLayout footer;
    private View overlay;
    private TextView overlayText;
    /** The overlay asks "upload with a low battery?": ENTER = yes. */
    private boolean confirmBattery;

    private View homeView;
    private View uploadView;
    private View phoneView;
    private View optionsView;
    private View profileView;
    private View reviewView;
    private View header;
    private TextView profileInitial;
    private TextView profileName;
    /** Profile list: the row under the cursor; chooser = the "Who are you?" screen at start. */
    private int profIndex;
    private boolean profChooser;

    private boolean showList;
    private int optIndex;
    private String optDetail = "";
    private boolean speedTest;
    private String qrUrl;

    // energy: dim (or switch off) the screen during long uploads
    private long lastKeyNs = System.nanoTime();
    private boolean dimmed;
    private boolean panelOff;
    private final SonyDisplay display = new SonyDisplay();

    private long lastRedrawNs;
    private boolean redrawPosted;
    private final Runnable redraw = new Runnable() {
        @Override
        public void run() {
            redrawPosted = false;
            if (panelOff)
                return; // nobody can see it: skip the work, undim() redraws
            lastRedrawNs = System.nanoTime();
            render();
        }
    };

    private final StatusTracker.Observer observer = new StatusTracker.Observer() {
        @Override
        public void changed() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    updateAutoPowerOff();
                    scheduleRedraw();
                }
            });
        }
    };

    private int ticks;

    /** Every 5 s: dim check, and the phone count (it changes with time, not with events). */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            checkDim();
            updateAutoPowerOff();
            if (screen == Screen.PHONE)
                scheduleRedraw();
            if (++ticks % 2 == 0) {
                engine.pollPower();
                Heartbeat.beat(MainActivity.this, screen + (engine.busy() ? " busy" : "") + (dimmed ? " dimmed" : "")
                        + (panelOff ? " panel-off" : "") + (apoBlocked == Boolean.TRUE ? " apo-held" : ""),
                        engine.batteryText(), engine.externalPower(), engine.heartbeatDetail());
            }
            handler.postDelayed(this, 5000);
        }
    };

    private final Runnable hideOverlay = new Runnable() {
        @Override
        public void run() {
            if (!confirmBattery && !exiting)
                overlay.setVisibility(View.GONE);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashLog();
        String metrics = applyScale();
        inflateViews();

        WifiRestore.record(this);
        CardProbe.Result probe = CardProbe.run(this);
        Logger.setDir(probe.chosen);
        if (!SyncEngine.exists())
            Heartbeat.start();
        Logger.info("Start " + BuildConfig.VERSION_NAME + " (camera up " + android.os.SystemClock.elapsedRealtime() / 1000
                + " s, app process up " + Logger.processAgeMs() / 1000 + " s)");
        Logger.info(metrics);
        Logger.info("Activity created" + (savedInstanceState != null ? " again (restored state)" : "") + " by "
                + getIntent() + (SyncEngine.exists() ? "; the app was already running" : ""));
        List<String> lines = new ArrayList<String>();
        DeviceReport.collect(this, lines);
        for (String l : lines)
            Logger.info(l);
        for (String l : probe.lines)
            Logger.info(l);

        engine = SyncEngine.get(this);
        engine.setUi(this);
        engine.tracker.setObserver(observer);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyScale(); // a configuration change (e.g. back from the camera's Wi-Fi settings) resets the metrics
        engine.inWifiSettings = false;
        notifyAppInfo();
        apoBlocked = null;
        updateAutoPowerOff();
        if (!started) {
            started = true;
            engine.start();
            // Several people use this camera: ask who it is, with the last one preselected (ENTER = one press).
            // Once per run of the app: a pause (a camera dialog, plugging in power...) must not ask again.
            if (!whoAsked && engine.config().profiles.size() > 1 && !engine.busy()) {
                whoAsked = true;
                openProfiles(true);
            }
        }
        lastKeyNs = System.nanoTime();
        handler.removeCallbacks(tick);
        handler.post(tick);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        Logger.info("Paused (finishing " + isFinishing() + ", camera Wi-Fi settings " + engine.inWifiSettings + ")");
        handler.removeCallbacks(tick);
        undim();
        // Keep everything while the camera's own Wi-Fi settings screen is in front.
        if (!engine.inWifiSettings) {
            engine.shutdown();
            started = false;
            WifiRestore.restore(this, 0);
        }
        apoBlocked = null;
        setAutoPowerOff(true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing())
            Heartbeat.stop();
        Logger.info("Destroyed (finishing " + isFinishing() + ", configuration change " + isChangingConfigurations() + ")");
        engine.tracker.setObserver(null);
        engine.setUi(null);
        display.release();
        thumbLoader.shutdownNow();
    }

    // --- engine callbacks (any thread) ---------------------------------------------------------------------

    @Override
    public void phoneClosed(final String why) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (screen == Screen.PHONE) {
                    show(Screen.HOME);
                    message(why.equals("idle") ? getString(R.string.ph_closed_idle) : why, 4000);
                }
            }
        });
    }

    @Override
    public void internalLow(final long freeBytes) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                message(getString(R.string.internal_low, Math.max(0, freeBytes / 1024)), 6000);
            }
        });
    }

    @Override
    public void wifiFailed(final String why) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (screen == Screen.UPLOAD) {
                    engine.acknowledge();
                    show(Screen.HOME);
                }
                if (screen != Screen.PHONE)
                    message(why, 4000);
                scheduleRedraw();
            }
        });
    }

    /** UI thread only. */
    private void scheduleRedraw() {
        if (redrawPosted)
            return;
        redrawPosted = true;
        long since = (System.nanoTime() - lastRedrawNs) / 1000000L;
        // Dimmed: the numbers barely matter, so redraw 10x less often (less CPU while uploading).
        handler.postDelayed(redraw, Math.max(0, (dimmed ? REDRAW_MS * 10 : REDRAW_MS) - since));
    }

    // --- drawing -----------------------------------------------------------------------------------------------

    private void show(Screen s) {
        if (screen == Screen.PHONE && s != Screen.PHONE)
            engine.stopPhone("left the phone screen for " + s + keyNote());
        screen = s;
        showList = false;
        // Profiles added or removed from the phone while it was connected: show them right away
        AppConfig cfg = engine.config();
        String key = profilesKey(cfg);
        if (s == Screen.HOME && seenProfiles != null && !key.equals(seenProfiles) && cfg.profiles.size() > 1
                && !engine.busy()) {
            seenProfiles = key;
            openProfiles(false);
            return;
        }
        seenProfiles = key;
        render();
    }

    /** The profile ids, to notice changes made from the phone. */
    private String seenProfiles;

    private static String profilesKey(AppConfig cfg) {
        StringBuilder b = new StringBuilder();
        for (AppConfig.Profile p : cfg.profiles)
            b.append(p.id).append(',');
        return b.toString();
    }

    // --- screen size ---------------------------------------------------------------------------------------

    /** The camera's own settings changed (screen flipped, language...): keep everything, just lay it out again. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        Logger.info("Configuration changed: " + c);
        applyScale();
        inflateViews();
        render();
    }

    /** A crash is written to LOG.TXT (thread, exception, stack) before Android ends the app. */
    private static void installCrashLog() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        if (prev instanceof CrashLog)
            return;
        Thread.setDefaultUncaughtExceptionHandler(new CrashLog(prev));
    }

    private static final class CrashLog implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler next;

        CrashLog(Thread.UncaughtExceptionHandler next) {
            this.next = next;
        }

        @Override
        public void uncaughtException(Thread t, Throwable e) {
            try {
                java.io.StringWriter w = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(w));
                Logger.error("CRASH in thread " + t.getName() + ": " + w);
                Logger.sync("(crash logged)");
            } catch (Throwable ignored) {
                // never hide the crash
            }
            if (next != null)
                next.uncaughtException(t, e);
        }
    }

    /** Builds the views for the current scale (at start, and again when Options > Screen size changes). */
    private void inflateViews() {
        setContentView(R.layout.main);
        ((ImageView) findViewById(R.id.logo)).setImageDrawable(new Icons(Icons.Kind.LOGO, color(R.color.accent_light)));
        wifiIcon = new Icons(Icons.Kind.WIFI, color(R.color.success));
        ((ImageView) findViewById(R.id.wifi_icon)).setImageDrawable(wifiIcon);
        batteryIcon = new Icons(Icons.Kind.BATTERY, color(R.color.text));
        ((ImageView) findViewById(R.id.battery_icon)).setImageDrawable(batteryIcon);
        wifiText = (TextView) findViewById(R.id.wifi_text);
        batteryText = (TextView) findViewById(R.id.battery_text);
        footer = (LinearLayout) findViewById(R.id.footer);
        overlay = findViewById(R.id.overlay);
        overlayText = (TextView) findViewById(R.id.overlay_text);
        homeView = findViewById(R.id.screen_home);
        uploadView = findViewById(R.id.screen_upload);
        phoneView = findViewById(R.id.screen_phone);
        optionsView = findViewById(R.id.screen_options);
        profileView = findViewById(R.id.screen_profile);
        reviewView = findViewById(R.id.screen_review);
        header = findViewById(R.id.header);
        profileInitial = (TextView) findViewById(R.id.profile_initial);
        profileName = (TextView) findViewById(R.id.profile_name);
        ((ImageView) findViewById(R.id.hero_icon)).setImageDrawable(new Icons(Icons.Kind.UP_ARROW, color(R.color.accent)));
        headerProfileKey = null;
    }

    /**
     * Options > Screen size, in % of a 640x480 design (1.0 was too small on the RX100 V; its own density, 1.33, too
     * big). The layouts must fit 640x480 / 1.35 = 474 x 356 dp: no larger step.
     */
    static final int[] SIZES = {100, 110, 115, 125, 135};
    static final int DEFAULT_SIZE = 125;

    /** The panel the scale is measured against. */
    private static final float DESIGN_W = 640f, DESIGN_H = 480f;

    private int uiSize() {
        int v = getSharedPreferences("ui", MODE_PRIVATE).getInt("size", DEFAULT_SIZE);
        for (int s : SIZES)
            if (s == v)
                return v;
        return DEFAULT_SIZE;
    }

    /** Left/right on the size row: the next step, saved, and the screens built again at once. */
    private void stepSize(int dir) {
        int at = 0;
        int cur = uiSize();
        for (int i = 0; i < SIZES.length; i++)
            if (SIZES[i] == cur)
                at = i;
        int next = SIZES[Math.max(0, Math.min(SIZES.length - 1, at + dir))];
        if (next == cur)
            return;
        getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("size", next).commit();
        Logger.info("Screen size " + next + " % (" + applyScale() + ")");
        inflateViews();
        render();
    }

    /**
     * Makes 1 dp (and 1 sp) one design pixel of a 640x480 screen scaled to the real panel, whatever density the
     * camera reports (it made everything about a third too big on the RX100 V), and ignores the font scale. Before
     * any layout is inflated. Returns a line for the log.
     */
    private String applyScale() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        String was = "Display: " + dm.widthPixels + "x" + dm.heightPixels + " px, density " + dm.density + " ("
                + dm.densityDpi + " dpi), scaledDensity " + dm.scaledDensity;
        int size = uiSize();
        float s = Math.min(dm.widthPixels / DESIGN_W, dm.heightPixels / DESIGN_H) * size / 100f;
        if (s <= 0.2f || s > 4f)
            return was + "; left as it is";
        dm.density = s;
        dm.scaledDensity = s;
        return was + "; screen size " + size + " %, UI scale " + s;
    }

    /** Saves what is on screen as NCSYNC/SHOTnnn.PNG (for reports); only the app's own folder is written. */
    private void screenshot() {
        View root = findViewById(R.id.root);
        if (root.getWidth() == 0)
            return;
        try {
            Bitmap bm = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            root.draw(new android.graphics.Canvas(bm));
            java.io.File dir = Logger.dir();
            java.io.File f = null;
            for (int i = 1; i < 1000; i++) {
                f = new java.io.File(dir, String.format(Locale.US, "SHOT%03d.PNG", i));
                if (!f.exists())
                    break;
            }
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            try {
                bm.compress(Bitmap.CompressFormat.PNG, 100, out);
            } finally {
                out.close();
            }
            bm.recycle();
            Logger.info("Screenshot " + f.getName());
            message(getString(R.string.shot_saved, "NCSYNC/" + f.getName()), 2500);
        } catch (Throwable e) {
            Logger.info("Screenshot failed: " + e);
        }
    }

    private void render() {
        if (exiting)
            return;
        SyncStatus st = engine.status();
        // An upload started (from here or from the phone) takes over the home screen.
        if ((screen == Screen.HOME || screen == Screen.REVIEW) && st.busy() && !speedTest)
            screen = Screen.UPLOAD;
        homeView.setVisibility(screen == Screen.HOME ? View.VISIBLE : View.GONE);
        uploadView.setVisibility(screen == Screen.UPLOAD ? View.VISIBLE : View.GONE);
        phoneView.setVisibility(screen == Screen.PHONE ? View.VISIBLE : View.GONE);
        optionsView.setVisibility(screen == Screen.OPTIONS ? View.VISIBLE : View.GONE);
        profileView.setVisibility(screen == Screen.PROFILE ? View.VISIBLE : View.GONE);
        reviewView.setVisibility(screen == Screen.REVIEW ? View.VISIBLE : View.GONE);
        // The profile picker is a screen of its own: none of the app's chrome around it
        boolean chrome = screen != Screen.PROFILE;
        header.setVisibility(chrome ? View.VISIBLE : View.GONE);
        footer.setVisibility(chrome ? View.VISIBLE : View.GONE);
        renderHeader(st);
        switch (screen) {
            case HOME:
                renderHome(st);
                break;
            case UPLOAD:
                renderUpload(st);
                break;
            case PHONE:
                renderPhone(st);
                break;
            case PROFILE:
                renderProfiles();
                break;
            case REVIEW:
                renderReview();
                break;
            default:
                renderOptions(st);
        }
    }

    private void renderHeader(SyncStatus st) {
        wifiIcon.active(st.wifiConnected);
        wifiText.setText(st.wifiConnected ? R.string.wifi_on : R.string.wifi_off);
        wifiText.setTextColor(color(st.wifiConnected ? R.color.success : R.color.text2));
        batteryIcon.level(st.battery);
        batteryText.setText((st.charging ? "⚡ " : "") + (st.battery < 0 ? "–" : getString(R.string.battery_pct, st.battery)));
        batteryText.setTextColor(color(lowBattery(st) ? R.color.warning : R.color.text));
        AppConfig cfg = engine.config();
        AppConfig.Profile p = cfg.activeProfile();
        // Only touch the views when the profile changed (this runs on every redraw)
        String key = p == null ? "" : p.id + "|" + shownName(cfg, p) + "|" + cfg.profiles.indexOf(p);
        if (key.equals(headerProfileKey))
            return;
        headerProfileKey = key;
        if (p == null) {
            profileInitial.setVisibility(View.GONE);
            profileName.setText("");
        } else {
            profileInitial.setVisibility(View.VISIBLE);
            avatar(profileInitial, cfg, p);
            profileName.setText(shownName(cfg, p));
        }
    }

    private String headerProfileKey;

    /** The profile's name, or a translated default while it has none (no account yet). */
    private String shownName(AppConfig cfg, AppConfig.Profile p) {
        String n = cfg.profileName(p);
        return n.length() > 0 || p == null ? n : getString(R.string.prof_default);
    }

    /** Sets the largest text size from {@code maxSp} down to {@code minSp} at which {@code s} fits in {@code widthPx}. */
    private static void fitText(TextView v, String s, int widthPx, int maxSp, int minSp) {
        int sp = maxSp;
        v.setTextSize(sp);
        while (sp > minSp && v.getPaint().measureText(s) > widthPx)
            v.setTextSize(--sp);
    }

    /** A small coloured rounded square with the profile's initial (the same shape as the picker's tiles). */
    private void avatar(TextView v, AppConfig cfg, AppConfig.Profile p) {
        String name = shownName(cfg, p);
        v.setText(name.length() == 0 ? "?" : name.substring(0, 1).toUpperCase(Locale.getDefault()));
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(6));
        d.setColor(PROFILE_COLORS[Math.max(0, cfg.profiles.indexOf(p)) % PROFILE_COLORS.length]);
        v.setBackgroundDrawable(d);
    }

    private static boolean lowBattery(SyncStatus st) {
        return st.battery >= 0 && st.battery < SyncEngine.BATTERY_WARN && !st.charging;
    }

    private void renderHome(SyncStatus st) {
        TextView label = (TextView) findViewById(R.id.hero_label);
        TextView big = (TextView) findViewById(R.id.hero_big);
        TextView small = (TextView) findViewById(R.id.hero_small);
        View icon = findViewById(R.id.hero_icon);
        View hero = findViewById(R.id.hero);
        hero.setBackgroundResource(R.drawable.card_hero);
        icon.setVisibility(View.GONE);
        label.setTextColor(color(R.color.accent_light));
        big.setTextSize(40);
        switch (st.state) {
            case STARTING:
                label.setText(R.string.home_reading);
                big.setText("…");
                small.setText("");
                break;
            case NOT_CONFIGURED:
                hero.setBackgroundResource(R.drawable.card_warning);
                label.setTextColor(color(R.color.warning));
                label.setText(R.string.home_setup);
                big.setTextSize(22);
                big.setText(shorten(Msg.local(st.message), 70));
                small.setText(R.string.home_setup_hint);
                break;
            case DONE:
            case STOPPED:
            case ERROR:
                if (st.state == SyncStatus.State.ERROR) {
                    hero.setBackgroundResource(R.drawable.card_warning);
                    label.setTextColor(color(R.color.warning));
                    label.setText(R.string.home_error);
                } else {
                    label.setText(R.string.home_done);
                }
                big.setText(getResources().getQuantityString(R.plurals.done_uploaded, st.uploaded, st.uploaded) + " · "
                        + getResources().getQuantityString(R.plurals.done_failed, st.failed + st.conflicts, st.failed + st.conflicts));
                small.setText(st.error != null ? shorten(Msg.local(st.error), 90) : pendingLine(st));
                break;
            default:
                if (st.pendingFiles == 0 && st.vetoed > 0) {
                    // Nothing left to send, but not because it all went up: some photos are held back
                    label.setText(R.string.home_nothing_vetoed);
                    big.setTextSize(26);
                    big.setText(getString(R.string.home_vetoed, st.vetoed));
                    small.setText("");
                } else if (st.pendingFiles == 0) {
                    label.setText(R.string.home_nothing);
                    big.setText(R.string.home_none);
                    small.setText("");
                } else {
                    label.setText(R.string.home_ready);
                    String who = shownName(engine.config(), engine.config().activeProfile());
                    // "Familia · 16 fotos · 187 MB" on one line, next to the arrow: shrink to fit (34 down to 22 sp)
                    String line = who.length() == 0 ? pendingLine(st) : who + " · " + pendingLine(st);
                    big.setText(line);
                    fitText(big, line, getResources().getDisplayMetrics().widthPixels - dp(16 + 16 + 16 + 16 + 92 + 12), 34, 22);
                    long speed = st.bytesPerSecond > 0 ? st.bytesPerSecond : DEFAULT_SPEED;
                    small.setText(getString(R.string.home_eta, duration(st.pendingBytes / speed)));
                    icon.setVisibility(View.VISIBLE);
                }
        }

        // Pending by rule
        LinearLayout rules = (LinearLayout) findViewById(R.id.home_rules);
        rules.removeAllViews();
        AppConfig cfg = engine.config();
        List<AppConfig.Rule> active = cfg.activeRules();
        if (active.isEmpty()) {
            rules.addView(text(getString(R.string.home_no_rules), 16, R.color.text2, false));
        } else {
            int shown = 0;
            for (AppConfig.Rule r : active) {
                if (shown == 4) {
                    rules.addView(text("…", 16, R.color.text2, false));
                    break;
                }
                int files = 0;
                for (SyncStatus.Count c : st.pendingByRule)
                    if (c.id.equals(r.id))
                        files = c.files;
                rules.addView(ruleRow(cfg, r, files));
                shown++;
            }
            if (st.noRule > 0 && shown < 4)
                rules.addView(text(getString(R.string.home_skipped, st.noRule), 14, R.color.text2, false));
            if (st.vetoed > 0)
                rules.addView(text(getString(R.string.home_vetoed, st.vetoed), 14, R.color.warning, false));
        }
        if (lowBattery(st))
            rules.addView(text(getString(R.string.battery_warn, st.battery), 15, R.color.warning, true));

        boolean reviewable = st.pendingFiles > 0 || st.vetoed > 0;
        if (st.state == SyncStatus.State.READY)
            chips(chip("ENTER", null, getString(R.string.act_upload), true),
                    chip(null, Icons.Kind.DOWN, getString(R.string.act_review), false),
                    chip("MENU", null, getString(R.string.act_options), false),
                    chip(null, Icons.Kind.RIGHT, getString(R.string.act_phone), false),
                    chip(null, Icons.Kind.TRASH, getString(R.string.act_exit), false));
        else if (reviewable && st.state == SyncStatus.State.NOTHING_TO_DO)
            chips(chip(null, Icons.Kind.DOWN, getString(R.string.act_review), false),
                    chip("MENU", null, getString(R.string.act_options), false),
                    chip(null, Icons.Kind.RIGHT, getString(R.string.act_phone), false),
                    chip(null, Icons.Kind.TRASH, getString(R.string.act_exit), false));
        else
            chips(chip("MENU", null, getString(R.string.act_options), false),
                    chip(null, Icons.Kind.RIGHT, getString(R.string.act_phone), st.state == SyncStatus.State.NOT_CONFIGURED),
                    chip(null, Icons.Kind.TRASH, getString(R.string.act_exit), false));
    }

    private String pendingLine(SyncStatus st) {
        return getResources().getQuantityString(R.plurals.home_photos, st.pendingFiles, st.pendingFiles, mb(st.pendingBytes));
    }

    private View ruleRow(AppConfig cfg, AppConfig.Rule r, int files) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.card);
        row.setPadding(dp(12), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.FILL_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView name = text(r.name + (r.enabled ? "" : " " + getString(R.string.rule_off)), 19, R.color.text, true);
        name.setSingleLine(true);
        col.addView(name);
        AppConfig.Account a = cfg.account(r.accountId);
        StringBuilder kinds = new StringBuilder();
        for (String k : r.kinds)
            kinds.append(kinds.length() > 0 ? " + " : "").append(k.equals("VIDEO") ? "Vídeo" : k);
        String range = r.dateFrom.length() == 0 && r.dateTo.length() == 0 ? getString(R.string.rule_any)
                : dm(r.dateFrom) + " → " + (r.dateTo.length() == 0 ? getString(R.string.rule_open) : dm(r.dateTo));
        TextView sub = text(range + " · " + kinds + " → " + (a == null ? "?" : a.displayName()), 15, R.color.text2, false);
        sub.setSingleLine(true);
        col.addView(sub);
        row.addView(col);
        TextView count = text(String.valueOf(files), 20, files == 0 ? R.color.success : R.color.text, true);
        count.setPadding(dp(12), 0, 0, 0);
        row.addView(count);
        return row;
    }

    private void renderUpload(SyncStatus st) {
        TextView count = (TextView) findViewById(R.id.up_count);
        TextView bytes = (TextView) findViewById(R.id.up_bytes);
        ProgressBar total = (ProgressBar) findViewById(R.id.up_total_bar);
        TextView speed = (TextView) findViewById(R.id.up_speed);
        TextView eta = (TextView) findViewById(R.id.up_eta);
        View card = findViewById(R.id.up_file_card);
        TextView list = (TextView) findViewById(R.id.up_list);

        int index = Math.max(st.doneFiles, st.currentIndex);
        count.setText(index + " / " + st.runFiles);
        long done = st.doneBytes + st.inFlightSent;
        bytes.setText(getString(R.string.up_of_mb, mbNumber(done, st.runBytes), mb(st.runBytes), st.runPermille() / 10));
        total.setProgress(st.runPermille());
        speed.setText(st.bytesPerSecond > 0 ? getString(R.string.up_speed, mb1(st.bytesPerSecond)) : "");
        // Wi-Fi signal: on Biel's camera uploads were slow at -83..-89 dBm and 1-5 Mbps (0.7.5)
        TextView signal = (TextView) findViewById(R.id.up_signal);
        int[] sig = engine.wifiSignal();
        if (sig == null || !st.busy()) {
            signal.setText("");
        } else {
            int r = sig[0];
            int bars = r >= -55 ? 4 : r >= -65 ? 3 : r >= -75 ? 2 : r >= -85 ? 1 : 0;
            StringBuilder dots = new StringBuilder();
            for (int b = 0; b < 4; b++)
                dots.append(b < bars ? '\u25CF' : '\u25CB');
            String text = getString(R.string.up_signal, dots, r, sig[1]);
            if (r < -80)
                text += "  ·  " + getString(R.string.up_signal_weak);
            signal.setText(text);
            signal.setTextColor(getResources().getColor(r < -80 ? R.color.warning : R.color.text3));
        }
        if (st.busy() && (exitRequested || stopping))
            eta.setText(R.string.up_stopping); // whatever the state (paused, waiting for Wi-Fi...)
        else
        switch (st.state) {
            case WAITING_WIFI:
                eta.setText(R.string.up_waiting_wifi);
                break;
            case CONNECTING:
                eta.setText(R.string.up_connecting);
                break;
            case PAUSED:
                eta.setText(R.string.up_paused);
                break;
            case DONE:
                eta.setText(R.string.up_done);
                break;
            case STOPPED:
                eta.setText(R.string.up_stopped);
                break;
            case ERROR:
                eta.setText(R.string.up_error);
                break;
            default:
                eta.setText(st.pausing ? getString(R.string.up_pausing)
                        : st.etaSeconds >= 0 ? getString(R.string.up_left, duration(st.etaSeconds)) : "");
        }

        card.setVisibility(showList ? View.GONE : View.VISIBLE);
        list.setVisibility(showList ? View.VISIBLE : View.GONE);
        TextView file = (TextView) findViewById(R.id.up_file);
        TextView sizes = (TextView) findViewById(R.id.up_file_sizes);
        ProgressBar fileBar = (ProgressBar) findViewById(R.id.up_file_bar);
        TextView dest = (TextView) findViewById(R.id.up_dest);
        if (st.currentIndex > 0) {
            file.setText(st.currentName);
            sizes.setText(getString(R.string.up_file_sizes, mbNumber(st.currentSent, st.currentSize), mb1(st.currentSize)));
            fileBar.setProgress(st.filePermille());
            String folder = st.currentRemote;
            int slash = folder == null ? -1 : folder.lastIndexOf('/');
            folder = slash < 0 ? "/" : "/" + folder.substring(0, slash + 1);
            AppConfig.Account a = engine.config().account(st.currentAccountId);
            String d = getString(R.string.up_dest, folder, a == null ? "?" : a.displayName());
            if (st.otherName != null) // two at once: the other file first, the folder after (cut at the end if long)
                d = getString(R.string.up_also, st.otherName,
                        st.otherSize <= 0 ? 0 : (int) (st.otherSent * 100 / st.otherSize)) + "   ·   " + d;
            dest.setText(d);
        } else {
            file.setText(st.error != null ? shorten(Msg.local(st.error), 60) : Msg.local(st.message));
            sizes.setText("");
            fileBar.setProgress(st.busy() ? 0 : 1000);
            dest.setText("");
        }
        if (showList) {
            StringBuilder b = new StringBuilder();
            List<String> tail = st.logTail;
            for (int i = Math.max(0, tail.size() - 14); i < tail.size(); i++)
                b.append(shorten(tail.get(i), 70)).append('\n');
            list.setText(b.toString().trim());
        }

        LinearLayout tiles = (LinearLayout) findViewById(R.id.up_tiles);
        tiles.removeAllViews();
        tiles.addView(tile(st.uploaded, R.string.tile_uploaded, R.color.success));
        tiles.addView(tile(Math.max(0, st.runFiles - st.doneFiles), R.string.tile_pending, R.color.text));
        tiles.addView(tile(st.alreadyOnServer, R.string.tile_already, R.color.text));
        tiles.addView(tile(st.failed + st.conflicts, R.string.tile_failed, R.color.warning));

        if (st.busy() && (exitRequested || stopping))
            chips(chip(null, null, getString(R.string.up_stopping), false));
        else if (st.busy())
            chips(st.state == SyncStatus.State.PAUSED || st.pausing
                            ? chip("ENTER", null, getString(R.string.act_resume), true)
                            : chip("ENTER", null, getString(R.string.act_pause), true),
                    chip(null, Icons.Kind.UP_DOWN, getString(R.string.act_list), false),
                    chip(null, Icons.Kind.TRASH, getString(R.string.act_stop_exit), false));
        else
            chips(chip("ENTER", null, getString(R.string.act_done), true),
                    chip(null, Icons.Kind.UP_DOWN, getString(R.string.act_list), false),
                    chip(null, Icons.Kind.TRASH, getString(R.string.act_exit), false));
    }

    private View tile(int value, int label, int colorRes) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setBackgroundResource(R.drawable.card);
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.rightMargin = dp(6);
        t.setLayoutParams(lp);
        t.addView(text(String.valueOf(value), 26, colorRes, true));
        t.addView(text(getString(label), 14, R.color.text2, false));
        return t;
    }

    private void renderPhone(SyncStatus st) {
        ImageView qr = (ImageView) findViewById(R.id.ph_qr);
        int qrSize = Math.min(dp(200), getResources().getDisplayMetrics().heightPixels - dp(48 + 52 + 32));
        if (qr.getLayoutParams().width != qrSize) {
            qr.getLayoutParams().width = qrSize;
            qr.getLayoutParams().height = qrSize;
            qr.requestLayout();
        }
        TextView url = (TextView) findViewById(R.id.ph_url);
        TextView pin = (TextView) findViewById(R.id.ph_pin);
        TextView connected = (TextView) findViewById(R.id.ph_connected);
        ApiServer server = engine.phoneServer();
        if (server != null && server.running() && st.wifiIp != null) {
            String u = "http://" + st.wifiIp + ":" + server.port() + "/";
            String shown = st.wifiIp + ":" + server.port();
            url.setSingleLine(true);
            url.setText(shown);
            // one line, next to the QR: shrink a long address instead of wrapping it
            fitText(url, shown, getResources().getDisplayMetrics().widthPixels - qrSize - dp(16 + 20 + 16), 26, 14);
            String p = server.pin();
            pin.setText(p.substring(0, 3) + " " + p.substring(3));
            if (!u.equals(qrUrl)) {
                qrUrl = u;
                Bitmap bm = Icons.qr(u);
                BitmapDrawable d = new BitmapDrawable(getResources(), bm);
                d.setFilterBitmap(false);
                d.setAntiAlias(false);
                qr.setImageDrawable(d);
            }
            qr.setVisibility(View.VISIBLE);
            int n = server.connectedPhones();
            connected.setText(n == 0 ? getString(R.string.ph_connected_none)
                    : getResources().getQuantityString(R.plurals.ph_connected, n, n));
            connected.setTextColor(color(n > 0 ? R.color.success : R.color.text2));
        } else {
            qr.setVisibility(View.INVISIBLE);
            qrUrl = null;
            url.setText(engine.phoneWaiting() ? getString(R.string.ph_connecting) : getString(R.string.ph_no_wifi));
            pin.setText("");
            connected.setText("");
        }
        chips(chip("ENTER", null, getString(R.string.act_new_pin), true),
                chip("MENU", null, getString(R.string.wifi_on), false),
                chip(null, Icons.Kind.TRASH, getString(R.string.act_close_wifi), false));
    }

    private final int[] optLabels = {R.string.opt_profile, R.string.opt_size, R.string.opt_panel, R.string.opt_tls, R.string.opt_order, R.string.opt_parallel, R.string.opt_plugged, R.string.opt_wifi, R.string.opt_rescan,
            R.string.opt_speed, R.string.opt_log, R.string.opt_about, R.string.opt_shot, R.string.opt_exit};

    private void renderOptions(SyncStatus st) {
        LinearLayout items = (LinearLayout) findViewById(R.id.opt_items);
        items.removeAllViews();
        for (int i = 0; i < optLabels.length; i++) {
            String label = i == OPT_SIZE ? getString(R.string.opt_size, uiSize())
                    : i == OPT_TLS ? getString(R.string.opt_tls, getString(TLS_LABELS[tlsIndex()]))
                    : i == OPT_PARALLEL ? getString(R.string.opt_parallel, engine.config().parallel)
                    : i == OPT_PLUGGED ? getString(R.string.opt_plugged, getString(engine.manualPower() ? R.string.yes : R.string.no))
                    : i == OPT_ORDER ? getString(R.string.opt_order, getString(jpgFirst() ? R.string.order_jpg_first : R.string.order_date))
                    : i == OPT_PANEL ? getString(R.string.opt_panel, getString(engine.config().panelOff ? R.string.yes : R.string.no))
                    : getString(optLabels[i]);
            TextView t = text(label, 18, i == optIndex ? R.color.text : R.color.text3, i == optIndex);
            t.setPadding(dp(12), dp(5), dp(12), dp(5));
            t.setSingleLine(true);
            if (i == optIndex)
                t.setBackgroundResource(R.drawable.row_selected);
            items.addView(t);
        }
        // Keep the selected row fully visible inside the list's own space
        final ScrollView scroll = (ScrollView) findViewById(R.id.opt_scroll);
        final View sel = items.getChildAt(optIndex);
        scroll.post(new Runnable() {
            @Override
            public void run() {
                int y = scroll.getScrollY(), h = scroll.getHeight();
                if (sel.getTop() < y)
                    scroll.scrollTo(0, sel.getTop());
                else if (sel.getBottom() > y + h)
                    scroll.scrollTo(0, sel.getBottom() - h);
            }
        });
        final TextView detail = (TextView) findViewById(R.id.opt_detail);
        if (optIndex == OPT_LOG || speedTest) {
            StringBuilder b = new StringBuilder();
            List<String> tail = st.logTail;
            for (int i = Math.max(0, tail.size() - 10); i < tail.size(); i++)
                b.append(shorten(Msg.local(tail.get(i)), 74)).append('\n');
            detail.setText(b.toString().trim());
        } else {
            detail.setText(optDetail);
        }
        // The newest line at the bottom must always show: when the text is taller than the box (larger screen
        // sizes wrap more), scroll it so its end is visible
        detail.post(new Runnable() {
            @Override
            public void run() {
                android.text.Layout l = detail.getLayout();
                int box = detail.getHeight() - detail.getPaddingTop() - detail.getPaddingBottom();
                int over = l == null ? 0 : l.getLineTop(l.getLineCount()) - box;
                detail.scrollTo(0, Math.max(0, over));
            }
        });
        chips(chip("ENTER", null, getString(R.string.act_choose), true),
                chip(null, Icons.Kind.UP_DOWN, "", false),
                chip(null, Icons.Kind.TRASH, getString(R.string.act_back), false));
    }

    /** Profiles per row on the "Who's uploading?" screen (4 small tiles of 96 + 24 dp fit in 556). */
    private static final int PROF_COLS = 4;

    /**
     * "Who's uploading?": a full screen of big profile tiles, like a streaming app's profile picker. Nothing of the
     * app is shown yet (no header, counts or rules): it is a choice, not a decision. The same screen serves
     * MENU > Options > Change profile. The focus starts on the last profile used.
     */
    private void renderProfiles() {
        AppConfig cfg = engine.config();
        List<AppConfig.Profile> list = cfg.profiles;
        int n = list.size() + 1; // + "Manage profiles"
        if (profIndex >= n)
            profIndex = 0;
        ((TextView) findViewById(R.id.prof_title)).setText(profChooser ? R.string.prof_title_choose : R.string.prof_title);
        LinearLayout grid = (LinearLayout) findViewById(R.id.prof_items);
        grid.removeAllViews();
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            if (i % PROF_COLS == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
                grid.addView(row);
            }
            AppConfig.Profile p = i < list.size() ? list.get(i) : null;
            // 4 big tiles (4 x 144 dp) no longer fit the 556 dp of the UI scale: from 4 tiles on, the small ones
            row.addView(profileTile(cfg, p, i, i == profIndex, n > 3, Math.min(n, PROF_COLS)));
        }
        LinearLayout hint = (LinearLayout) findViewById(R.id.prof_keys);
        hint.removeAllViews();
        hint.addView(keyHint("ENTER", null, getString(R.string.act_choose)));
        hint.addView(keyHint(null, Icons.Kind.LEFT_RIGHT, getString(R.string.prof_move)));
        hint.addView(keyHint(null, Icons.Kind.TRASH, getString(profChooser ? R.string.act_exit : R.string.act_back)));
    }

    /** One tile: a rounded square in the profile's colour with its initial, the name under it. Null = "Manage". */
    private View profileTile(AppConfig cfg, AppConfig.Profile p, int index, boolean focus, boolean twoRows, int cols) {
        // As big as the row allows at this screen size (4 tiles a row), never above the design sizes
        int perTile = getResources().getDisplayMetrics().widthPixels / cols - dp(24 + 10);
        int size = Math.min(dp(twoRows ? 96 : 120), perTile);
        int grow = focus ? dp(10) : 0;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(size + dp(24), LinearLayout.LayoutParams.WRAP_CONTENT);
        box.setLayoutParams(bp);

        TextView tile = new TextView(this);
        tile.setGravity(Gravity.CENTER);
        tile.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(14));
        if (p != null) {
            String name = shownName(cfg, p);
            tile.setText(name.length() == 0 ? "?" : name.substring(0, 1).toUpperCase(Locale.getDefault()));
            tile.setTextSize(twoRows ? 44 : 56);
            int c = PROFILE_COLORS[index % PROFILE_COLORS.length];
            d.setColor(focus ? c : dim(c));
            tile.setTextColor(focus ? 0xffffffff : 0xffc9d4df);
        } else {
            tile.setText("+");
            tile.setTextSize(twoRows ? 40 : 48);
            d.setColor(0x00000000);
            d.setStroke(dp(2), focus ? 0xffffffff : 0xff4a5868, dp(6), dp(5));
            tile.setTextColor(focus ? 0xffffffff : 0xff6f8091);
        }
        if (focus)
            d.setStroke(dp(3), 0xffffffff);
        tile.setBackgroundDrawable(d);
        // The focused tile grows; the others keep the row's height so nothing jumps
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(size + grow, size + grow);
        tp.topMargin = focus ? 0 : dp(5); // half of the focus growth: rows stay level
        tile.setLayoutParams(tp);
        box.addView(tile);

        TextView name = text(p == null ? getString(R.string.prof_manage) : shownName(cfg, p), p == null ? 14 : 17,
                focus ? R.color.text : R.color.text2, focus);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, dp(8), 0, 0);
        name.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.FILL_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(name);
        return box;
    }

    /** A colour at 45 % over the near-black background: the tiles without focus. */
    private static int dim(int c) {
        int bg = 0x0b0f14;
        int r = (((c >> 16) & 0xff) * 45 + ((bg >> 16) & 0xff) * 55) / 100;
        int g = (((c >> 8) & 0xff) * 45 + ((bg >> 8) & 0xff) * 55) / 100;
        int b = ((c & 0xff) * 45 + (bg & 0xff) * 55) / 100;
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    /** A discreet key hint for the bottom line: "ENTER Choose". */
    private View keyHint(String key, Icons.Kind icon, String label) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(10), 0, dp(10), 0);
        int fg = color(R.color.text2);
        if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(new Icons(icon, fg));
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(icon == Icons.Kind.LEFT_RIGHT ? 22 : 14), dp(14));
            ip.rightMargin = dp(6);
            iv.setLayoutParams(ip);
            v.addView(iv);
        } else {
            TextView k = text(key, 12, R.color.text2, true);
            k.setPadding(0, 0, dp(6), 0);
            v.addView(k);
        }
        v.addView(text(label, 14, R.color.text2, false));
        return v;
    }

    private void openProfiles(boolean chooser) {
        AppConfig cfg = engine.config();
        profChooser = chooser;
        profIndex = Math.max(0, cfg.profiles.indexOf(cfg.activeProfile()));
        screen = Screen.PROFILE;
        render();
    }

    /** ENTER on a tile: use that profile and fade into Home, or open the phone setup for "Manage profiles". */
    private void chooseProfile() {
        AppConfig cfg = engine.config();
        if (profIndex >= cfg.profiles.size()) {
            profChooser = false;
            openPhone();
            return;
        }
        AppConfig.Profile p = cfg.profiles.get(profIndex);
        Api.Refusal r = engine.setActiveProfile(p.id);
        if (r != null) {
            message(getString(R.string.prof_refused, Msg.local(r.message)), 4000);
            return;
        }
        profChooser = false;
        show(Screen.HOME);
        AlphaAnimation fade = new AlphaAnimation(0f, 1f);
        fade.setDuration(300);
        findViewById(R.id.root).startAnimation(fade);
    }


    // --- review: "don't upload" ------------------------------------------------------------------------------

    /** Tiles per row on the review screen. */
    private static final int REV_COLS = 4;
    /** Previews kept decoded (160x120 RGB_565, about 40 KB each). */
    private static final int THUMBS_KEPT = 24;

    /** The shot under the cursor (by id: the review is rebuilt when the plan changes). */
    private String revFocusId;
    /** First visible row of the focused day. */
    private int revTop;
    /** Tile width in pixels: previews are decoded no smaller than this. */
    private volatile int thumbWidth = 146;
    private final ExecutorService thumbLoader = Executors.newSingleThreadExecutor();
    private final Map<String, Bitmap> thumbs = new LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
            return size() > THUMBS_KEPT; // not recycled: it may still be on screen; the GC frees it
        }
    };
    private final Set<String> thumbsLoading = new HashSet<String>();
    private final Set<String> thumbsNone = new HashSet<String>();

    private void openReview() {
        Review r = engine.review();
        if (r == null || r.shots.isEmpty()) {
            message(getString(R.string.rev_empty), 2500);
            return;
        }
        if (revFocusId == null || r.shot(revFocusId) == null) {
            // start on the most recent day: what was just shot is what one usually wants to weed out
            String last = r.shots.get(r.shots.size() - 1).day;
            revFocusId = dayShots(r, last).get(0).id;
        }
        revTop = 0;
        show(Screen.REVIEW);
    }

    private int revIndex(Review r) {
        for (int i = 0; i < r.shots.size(); i++)
            if (r.shots.get(i).id.equals(revFocusId))
                return i;
        return 0;
    }

    /** The shots of one day, in order. */
    private static List<Review.Shot> dayShots(Review r, String day) {
        List<Review.Shot> l = new ArrayList<Review.Shot>();
        for (Review.Shot s : r.shots)
            if (s.day.equals(day))
                l.add(s);
        return l;
    }

    private void renderReview() {
        Review r = engine.review();
        if (r == null || r.shots.isEmpty()) {
            show(Screen.HOME);
            return;
        }
        Review.Shot focus = r.shots.get(revIndex(r));
        revFocusId = focus.id;
        List<Review.Shot> day = dayShots(r, focus.day);
        List<String> days = new ArrayList<String>(r.days().keySet());
        int[] dc = r.days().get(focus.day);

        ((TextView) findViewById(R.id.rev_day)).setText(dayLabel(focus.day));
        ((TextView) findViewById(R.id.rev_day_info)).setText(getResources().getQuantityString(R.plurals.rev_photos, dc[0], dc[0])
                + " · " + getResources().getQuantityString(R.plurals.rev_not_uploaded, dc[1], dc[1]));
        ((TextView) findViewById(R.id.rev_pos)).setText(days.size() > 1
                ? getString(R.string.rev_day_pos, days.indexOf(focus.day) + 1, days.size()) : "");

        // Tiles 3:2 (the camera's previews are 4:3 with black bands around a 3:2 picture: centre-crop removes them)
        LinearLayout grid = (LinearLayout) findViewById(R.id.rev_grid);
        int width = getResources().getDisplayMetrics().widthPixels - dp(32);
        int gap = dp(8);
        int tileW = (width - gap * (REV_COLS - 1)) / REV_COLS;
        int tileH = tileW * 2 / 3;
        thumbWidth = tileW;
        int rows = grid.getHeight() > 0 ? Math.max(1, Math.min(3, (grid.getHeight() + gap) / (tileH + gap))) : 2;
        int at = day.indexOf(focus);
        int row = at / REV_COLS;
        if (row < revTop)
            revTop = row;
        else if (row >= revTop + rows)
            revTop = row - rows + 1;
        grid.removeAllViews();
        for (int y = revTop; y < revTop + rows && y * REV_COLS < day.size(); y++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.FILL_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = gap;
            line.setLayoutParams(lp);
            for (int x = 0; x < REV_COLS; x++) {
                int i = y * REV_COLS + x;
                if (i >= day.size())
                    break;
                line.addView(reviewTile(day.get(i), i == at, tileW, tileH, x < REV_COLS - 1 ? gap : 0));
            }
            grid.addView(line);
        }
        // the next row too, so moving down shows previews at once
        for (int i = revTop * REV_COLS; i < Math.min(day.size(), (revTop + rows + 1) * REV_COLS); i++)
            loadThumb(day.get(i));

        String kinds = focus.kinds().replace("+", " + ").replace("VIDEO", getString(R.string.rev_video));
        TextView detail = (TextView) findViewById(R.id.rev_detail);
        detail.setText(focus.name + "  ·  " + kinds + "  ·  " + mb(focus.bytes) + "  ·  "
                + getString(focus.vetoed ? R.string.rev_wont : R.string.rev_will));
        detail.setTextColor(color(focus.vetoed ? R.color.warning : R.color.text));

        boolean dayAllVetoed = dc[1] == dc[0];
        chips(chip("ENTER", null, getString(focus.vetoed ? R.string.rev_allow : R.string.rev_veto), true),
                chip("MENU", null, getString(dayAllVetoed ? R.string.rev_day_allow : R.string.rev_day_veto), false),
                chip(null, Icons.Kind.LEFT_RIGHT, "", false),
                chip(null, Icons.Kind.TRASH, getString(R.string.act_back), false));
    }

    /** One tile: the preview (or a video placeholder); dimmed with a red band when vetoed; a white frame on focus. */
    private View reviewTile(Review.Shot s, boolean focus, int w, int h, int rightMargin) {
        FrameLayout f = new FrameLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.rightMargin = rightMargin;
        f.setLayoutParams(lp);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        bg.setColor(0xff1a2330);
        if (focus)
            bg.setStroke(dp(3), 0xffffffff);
        f.setBackgroundDrawable(bg);
        int pad = focus ? dp(3) : 0;
        f.setPadding(pad, pad, pad, pad);

        Bitmap bm = thumbs.get(s.id);
        if (bm != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bm);
            if (s.vetoed)
                iv.setAlpha(80);
            f.addView(iv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.FILL_PARENT,
                    FrameLayout.LayoutParams.FILL_PARENT));
        } else {
            TextView ph = text(s.isVideo() ? getString(R.string.rev_video).toUpperCase(Locale.getDefault()) : s.name, 13,
                    s.vetoed ? R.color.text2 : R.color.text3, s.isVideo());
            ph.setGravity(Gravity.CENTER);
            f.addView(ph, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.FILL_PARENT,
                    FrameLayout.LayoutParams.FILL_PARENT));
        }
        if (s.files.size() > 1) {
            TextView pair = text("RAW+JPG", 10, R.color.text, true);
            pair.setBackgroundColor(0xaa000000);
            pair.setPadding(dp(4), dp(1), dp(4), dp(1));
            f.addView(pair, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.RIGHT));
        }
        if (s.vetoed) {
            TextView band = text(getString(R.string.rev_badge), 13, R.color.text, true);
            band.setGravity(Gravity.CENTER);
            band.setBackgroundColor(0xe0c0392b);
            band.setPadding(0, dp(2), 0, dp(2));
            f.addView(band, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.FILL_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        }
        return f;
    }

    /** Reads and decodes a preview in the background (one at a time: the card is slow and memory is small). */
    private void loadThumb(Review.Shot s) {
        final String id = s.id;
        if (s.isVideo() || thumbs.containsKey(id) || thumbsLoading.contains(id) || thumbsNone.contains(id))
            return;
        thumbsLoading.add(id);
        thumbLoader.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bm = null;
                try {
                    byte[] b = engine.thumbnail(id);
                    if (b != null) {
                        // Some previews are bigger than 160x120: shrink while decoding, never below the tile
                        BitmapFactory.Options bounds = new BitmapFactory.Options();
                        bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(b, 0, b.length, bounds);
                        int sample = 1;
                        while (bounds.outWidth / (sample * 2) >= thumbWidth)
                            sample *= 2;
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inPreferredConfig = Bitmap.Config.RGB_565;
                        o.inSampleSize = sample;
                        bm = BitmapFactory.decodeByteArray(b, 0, b.length, o);
                    }
                } catch (Throwable e) {
                    // OutOfMemoryError included: no preview, the tile shows the name
                }
                final Bitmap fbm = bm;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        thumbsLoading.remove(id);
                        if (fbm == null)
                            thumbsNone.add(id);
                        else
                            thumbs.put(id, fbm);
                        if (screen == Screen.REVIEW)
                            scheduleRedraw();
                    }
                });
            }
        });
    }

    private void reviewKey(int code) {
        Review r = engine.review();
        if (r == null || r.shots.isEmpty() || code == ISV_KEY_DELETE || code == ISV_KEY_SK2) {
            show(Screen.HOME);
            return;
        }
        int i = revIndex(r);
        Review.Shot focus = r.shots.get(i);
        List<Review.Shot> day = dayShots(r, focus.day);
        int at = day.indexOf(focus);
        switch (code) {
            case ISV_KEY_LEFT:
            case ISV_KEY_RIGHT: {
                int to = i + (code == ISV_KEY_LEFT ? -1 : 1);
                if (to >= 0 && to < r.shots.size())
                    revFocusId = r.shots.get(to).id;
                break;
            }
            case ISV_KEY_UP:
                if (at - REV_COLS >= 0)
                    revFocusId = day.get(at - REV_COLS).id;
                else if (i - at - 1 >= 0) // the previous day's last photo
                    revFocusId = r.shots.get(i - at - 1).id;
                break;
            case ISV_KEY_DOWN:
                if (at + REV_COLS < day.size())
                    revFocusId = day.get(at + REV_COLS).id;
                else if (at / REV_COLS < (day.size() - 1) / REV_COLS)
                    revFocusId = day.get(day.size() - 1).id; // short last row
                else if (i - at + day.size() < r.shots.size()) // the next day's first photo
                    revFocusId = r.shots.get(i - at + day.size()).id;
                break;
            case ISV_KEY_ENTER:
                veto(Collections.singletonList(focus.id), !focus.vetoed);
                break;
            case ISV_KEY_MENU:
            case ISV_KEY_SK1: {
                boolean all = true;
                List<String> ids = new ArrayList<String>();
                for (Review.Shot s : day) {
                    ids.add(s.id);
                    all &= s.vetoed;
                }
                veto(ids, !all);
                break;
            }
            default:
                break;
        }
        if (!day.contains(r.shot(revFocusId)))
            revTop = 0; // another day: from its top
        render();
    }

    private void veto(List<String> ids, boolean veto) {
        Api.Refusal why = engine.setVeto(ids, veto);
        if (why != null)
            message(getString(R.string.rev_refused, Msg.local(why.message)), 3000);
    }

    /** "vie 5 dic" in the camera's language. */
    private static String dayLabel(String day) {
        try {
            return new SimpleDateFormat("EEE d MMM", Locale.getDefault())
                    .format(new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day));
        } catch (Exception e) {
            return day;
        }
    }

    // --- keys ----------------------------------------------------------------------------------------------

    private static boolean ours(int scanCode) {
        switch (scanCode) {
            case ISV_KEY_UP:
            case ISV_KEY_DOWN:
            case ISV_KEY_LEFT:
            case ISV_KEY_RIGHT:
            case ISV_KEY_ENTER:
            case ISV_KEY_MENU:
            case ISV_KEY_SK1:
            case ISV_KEY_DELETE:
            case ISV_KEY_SK2:
                return true;
            default:
                return false;
        }
    }

    /** +1 for a dial step clockwise, -1 counter-clockwise, 0 for any other key. */
    private static int dialStep(int scanCode) {
        for (int c : DIAL_CW)
            if (c == scanCode)
                return 1;
        for (int c : DIAL_CCW)
            if (c == scanCode)
                return -1;
        return 0;
    }

    /** Scan codes logged once, to find out what an unknown button or dial sends. */
    private final java.util.Set<Integer> loggedCodes = new java.util.HashSet<Integer>();

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int code = event.getScanCode();
        int step = dialStep(code);
        if (step != 0) {
            // A dial sends one key down per click (no reliable key up): act on it now. The rear wheel scrolls the
            // lists like up/down and moves between tiles like left/right; elsewhere it only wakes the screen.
            if (loggedCodes.add(code))
                Logger.info("Dial scan code " + code + (step > 0 ? " (clockwise)" : " (counter-clockwise)"));
            int as;
            switch (screen) {
                case OPTIONS:
                    as = step > 0 ? ISV_KEY_DOWN : ISV_KEY_UP;
                    break;
                case PROFILE:
                case REVIEW:
                    as = step > 0 ? ISV_KEY_RIGHT : ISV_KEY_LEFT;
                    break;
                default:
                    as = 0;
                    break;
            }
            if (as == 0) {
                lastKeyNs = System.nanoTime();
                engine.keyPressed();
                if (dimmed || panelOff)
                    undim();
                return true;
            }
            return handleKey(as);
        }
        if (!ours(code) && loggedCodes.add(code))
            Logger.info("Key not used: scan code " + code + ", key code " + keyCode);
        return ours(code) || super.onKeyDown(keyCode, event); // handled on key up
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int code = event.getScanCode();
        if (dialStep(code) != 0)
            return true;
        if (!ours(code))
            return super.onKeyUp(keyCode, event);
        return handleKey(code);
    }

    /** The last key handled and when (System.nanoTime), to say in the log why the phone page closed (0.8.2). */
    private int lastKeyCode;
    private long lastKeyCodeNs;

    /** ", key trash" (or another scan code) if a key was handled in the last 2 s, else ", no key". */
    private String keyNote() {
        if (lastKeyCodeNs == 0 || System.nanoTime() - lastKeyCodeNs > 2000000000L)
            return ", no key";
        return ", key " + (lastKeyCode == ISV_KEY_DELETE || lastKeyCode == ISV_KEY_SK2 ? "trash"
                : lastKeyCode == ISV_KEY_MENU ? "menu" : lastKeyCode == ISV_KEY_ENTER ? "enter" : "scan code " + lastKeyCode);
    }

    private boolean handleKey(int code) {
        lastKeyCode = code;
        lastKeyCodeNs = System.nanoTime();
        lastKeyNs = System.nanoTime();
        engine.keyPressed();
        if (dimmed || panelOff) {
            undim(); // the first key only wakes the screen
            return true;
        }
        if (exitRequested)
            return true;
        if (confirmBattery) {
            confirmBattery = false;
            overlay.setVisibility(View.GONE);
            if (code == ISV_KEY_ENTER)
                startUpload(true);
            return true;
        }
        boolean enter = code == ISV_KEY_ENTER;
        boolean menu = code == ISV_KEY_MENU || code == ISV_KEY_SK1;
        boolean trash = code == ISV_KEY_DELETE || code == ISV_KEY_SK2;
        boolean up = code == ISV_KEY_UP;
        boolean down = code == ISV_KEY_DOWN;
        boolean right = code == ISV_KEY_RIGHT;
        switch (screen) {
            case HOME:
                if (enter)
                    startUpload(false);
                else if (menu)
                    show(Screen.OPTIONS);
                else if (right)
                    openPhone();
                else if (down)
                    openReview();
                else if (trash)
                    onExit();
                break;
            case REVIEW:
                reviewKey(code);
                break;
            case UPLOAD:
                SyncStatus st = engine.status();
                if (enter) {
                    if (st.busy()) {
                        engine.pauseUpload(!(st.state == SyncStatus.State.PAUSED || st.pausing));
                    } else {
                        engine.acknowledge();
                        show(Screen.HOME);
                    }
                } else if (up || down) {
                    showList = !showList;
                    render();
                } else if (trash) {
                    if (st.busy())
                        stopUpload();
                    else
                        onExit();
                }
                break;
            case PHONE:
                if (enter) {
                    ApiServer s = engine.phoneServer();
                    if (s != null && s.running()) {
                        s.newPin();
                        render();
                    }
                } else if (menu) {
                    openWifiSettings();
                } else if (trash) {
                    show(Screen.HOME);
                }
                break;
            case PROFILE: {
                // Tiles in rows of PROF_COLS; the last tile is "Manage profiles" (opens the phone setup)
                int n = engine.config().profiles.size() + 1;
                boolean left = code == ISV_KEY_LEFT;
                if (left || right) {
                    profIndex = (profIndex + (left ? n - 1 : 1)) % n;
                    render();
                } else if (up || down) {
                    int to = profIndex + (up ? -PROF_COLS : PROF_COLS);
                    if (to >= 0 && to < n)
                        profIndex = to;
                    else if (down && profIndex / PROF_COLS < (n - 1) / PROF_COLS)
                        profIndex = n - 1; // short last row: go to its last tile
                    render();
                } else if (enter) {
                    chooseProfile();
                } else if (trash) {
                    // At start it is the app's door: trash leaves the app. From the options: back there.
                    if (profChooser)
                        onExit();
                    else
                        show(Screen.OPTIONS);
                } else if (menu && !profChooser) {
                    show(Screen.OPTIONS);
                }
                break;
            }
            default: // OPTIONS
                if (up || down) {
                    optIndex = (optIndex + (up ? optLabels.length - 1 : 1)) % optLabels.length;
                    optDetail = "";
                    if (optIndex != OPT_LOG)
                        speedTest = speedTest && engine.busy();
                    render();
                } else if (optIndex == OPT_SIZE && (right || code == ISV_KEY_LEFT)) {
                    stepSize(right ? 1 : -1);
                } else if (optIndex == OPT_TLS && (right || code == ISV_KEY_LEFT)) {
                    stepTls(right ? 1 : -1);
                } else if (optIndex == OPT_ORDER && (right || code == ISV_KEY_LEFT)) {
                    toggleOrder();
                } else if (optIndex == OPT_PARALLEL && (right || code == ISV_KEY_LEFT)) {
                    toggleParallel();
                } else if (optIndex == OPT_PLUGGED && (right || code == ISV_KEY_LEFT)) {
                    togglePlugged();
                } else if (optIndex == OPT_PANEL && (right || code == ISV_KEY_LEFT)) {
                    togglePanelOff();
                } else if (enter) {
                    chooseOption();
                } else if (trash || menu) {
                    speedTest = false;
                    show(Screen.HOME);
                }
        }
        return true;
    }

    private void startUpload(boolean force) {
        Api.Refusal r = engine.startUpload(force);
        if (r == null) {
            show(Screen.UPLOAD);
        } else if (r.code.equals("battery_low")) {
            confirmBattery = true;
            handler.removeCallbacks(hideOverlay);
            overlayText.setText(getString(R.string.confirm_battery, engine.battery()) + "\n\nENTER  " + getString(R.string.act_yes)
                    + "     ·     " + getString(R.string.act_no));
            overlay.setVisibility(View.VISIBLE);
        } else if (!r.code.equals("nothing_to_do")) {
            message(getString(R.string.msg_refused, Msg.local(r.message)), 4000);
        }
    }

    private void openPhone() {
        screen = Screen.PHONE;
        engine.startPhone();
        render();
    }

    private void openWifiSettings() {
        engine.inWifiSettings = true;
        WifiRestore.ensureOn(this);
        startActivity(new Intent("com.sony.scalar.app.wifisettings.WifiSettings"));
    }

    private void chooseOption() {
        switch (optIndex) {
            case OPT_PROFILE:
                openProfiles(false);
                break;
            case OPT_WIFI:
                openWifiSettings();
                break;
            case OPT_RESCAN:
                engine.rescan();
                show(Screen.HOME);
                break;
            case OPT_SPEED:
                if (engine.startSpeedTest()) {
                    speedTest = true;
                    optIndex = OPT_LOG;
                }
                render();
                break;
            case OPT_LOG:
                render();
                break;
            case OPT_PANEL:
                togglePanelOff();
                break;
            case OPT_TLS:
                stepTls(1);
                break;
            case OPT_ORDER:
                toggleOrder();
                break;
            case OPT_PARALLEL:
                toggleParallel();
                break;
            case OPT_PLUGGED:
                togglePlugged();
                break;
            case OPT_SIZE: // ENTER: one step bigger, from the largest back to the smallest
                stepSize(uiSize() == SIZES[SIZES.length - 1] ? -SIZES.length : 1);
                break;
            case OPT_SHOT:
                show(Screen.HOME);
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        screenshot();
                    }
                }, 5000);
                break;
            case OPT_EXIT:
                onExit();
                break;
            default:
                optDetail = getString(R.string.about_text, BuildConfig.VERSION_NAME) + "\n" + android.os.Build.MODEL
                        + " · Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")";
                render();
        }
    }

    /** Options > uploads at a time: 1 or 2, saved at once, used from the next upload. */
    private void toggleParallel() {
        if (!engine.setParallel(engine.config().parallel == 2 ? 1 : 2))
            message(Msg.local("an upload is running: stop it first"), 2500);
        render();
    }

    /** Options > plugged in: the camera cannot tell (0.8.1); off again at the next start. */
    private void togglePlugged() {
        engine.setManualPower(!engine.manualPower());
        if (engine.manualPower() && (dimmed || panelOff))
            undim();
        render();
    }

    private boolean jpgFirst() {
        return AppConfig.ORDER_JPG_FIRST.equals(engine.config().uploadOrder);
    }

    /** Options > upload order: by date or JPG first (then ARW, then video); saved at once, used from the next upload. */
    private void toggleOrder() {
        if (!engine.setUploadOrder(jpgFirst() ? AppConfig.ORDER_DATE : AppConfig.ORDER_JPG_FIRST))
            message(Msg.local("an upload is running: stop it first"), 2500);
        render();
    }

    /** Position of the current device.tlsMode in TLS_MODES ("aesgcm", set by hand, shows as BouncyCastle). */
    private int tlsIndex() {
        String m = engine.config().tlsMode;
        for (int i = 0; i < TLS_MODES.length; i++)
            if (TLS_MODES[i].equals(m))
                return i;
        return "aesgcm".equals(m) ? 2 : 0;
    }

    /** Options > upload encryption: next or previous mode, saved at once (used from the next upload). */
    private void stepTls(int step) {
        int i = (tlsIndex() + step + TLS_MODES.length) % TLS_MODES.length;
        if (!engine.setTlsMode(TLS_MODES[i]))
            message(Msg.local("an upload is running: stop it first"), 2500);
        render();
    }

    /** Options > "Switch the screen off while uploading": config.json device.panelOff, saved at once. */
    private void togglePanelOff() {
        engine.setPanelOff(!engine.config().panelOff);
        if (!engine.config().panelOff && panelOff)
            undim();
        render();
    }

    // --- exit ----------------------------------------------------------------------------------------------

    /**
     * Upload screen, trash while uploading (0.7.9, Biel: stopping is not leaving): ends the upload at once, then back
     * to Home with what was done; the app stays open. Wi-Fi goes off when the run ends (unless the phone page is on).
     */
    private void stopUpload() {
        if (stopping || exitRequested)
            return;
        stopping = true;
        Logger.info("Upload stopped by user, staying in the app");
        engine.stopUpload();
        render(); // "Stopping…" at once
        final long t0 = System.nanoTime();
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (engine.busy() && System.nanoTime() - t0 < 15000000000L) {
                    handler.postDelayed(this, 200);
                    return;
                }
                stopping = false;
                SyncStatus st = engine.status();
                int pending = Math.max(0, st.runFiles - st.doneFiles);
                if (exitRequested)
                    return;
                engine.acknowledge();
                show(Screen.HOME);
                message(getString(R.string.up_stopped_summary, st.uploaded, pending), 5000);
            }
        });
    }

    private void onExit() {
        if (exitRequested)
            return;
        exitRequested = true;
        if (engine.busy()) {
            engine.stopUpload();
            render(); // "Stopping…" at once
            // Normally the run ends within seconds. If a socket write is stuck (Wi-Fi gone mid-PUT; SO_TIMEOUT
            // does not cover writes), exit anyway after 10 s: switching Wi-Fi off unblocks it.
            final long t0 = System.nanoTime();
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (!engine.busy() || System.nanoTime() - t0 > 10000000000L)
                        exitApp();
                    else
                        handler.postDelayed(this, 300);
                }
            });
            return;
        }
        exitApp();
    }

    /** Once: switch Wi-Fi off if we turned it on (battery) and close. */
    private void exitApp() {
        if (exiting)
            return;
        exiting = true;
        engine.stopPhone("app closing");
        WifiRestore.restore(this, 0);
        finish();
    }

    // --- energy: screen ------------------------------------------------------------------------------------

    private void checkDim() {
        int after = engine.config().dimAfterSeconds;
        if (engine.externalPower()) {
            if (dimmed || panelOff)
                undim(); // plugged in while dimmed: no reason to save the battery
            return;
        }
        if (after <= 0 || dimmed || panelOff || screen != Screen.UPLOAD || !engine.busy())
            return;
        if ((System.nanoTime() - lastKeyNs) / 1000000000L < after)
            return;
        if (engine.config().panelOff && display.off()) {
            panelOff = true;
            Logger.sync("Screen output switched off (no key for " + after + " s, uploading)");
            return;
        }
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = 0.05f;
        getWindow().setAttributes(lp);
        dimmed = true;
        Logger.info("Screen dimmed (no key for " + after + " s)");
    }

    private void undim() {
        if (panelOff) {
            display.on();
            panelOff = false;
            Logger.sync("Screen output back on");
        }
        if (dimmed) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
            dimmed = false;
        }
        handler.removeCallbacks(redraw);
        redrawPosted = false;
        scheduleRedraw();
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private void message(String s, long ms) {
        confirmBattery = false;
        overlayText.setText(s);
        overlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOverlay);
        handler.postDelayed(hideOverlay, ms);
    }

    private static final class Chip {
        final String key;
        final Icons.Kind icon;
        final String label;
        final boolean primary;

        Chip(String key, Icons.Kind icon, String label, boolean primary) {
            this.key = key;
            this.icon = icon;
            this.label = label;
            this.primary = primary;
        }
    }

    private static Chip chip(String key, Icons.Kind icon, String label, boolean primary) {
        return new Chip(key, icon, label, primary);
    }

    private void chips(Chip... list) {
        footer.removeAllViews();
        for (Chip c : list) {
            LinearLayout v = new LinearLayout(this);
            v.setOrientation(LinearLayout.HORIZONTAL);
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setBackgroundResource(c.primary ? R.drawable.chip_primary : R.drawable.chip);
            v.setPadding(dp(10), dp(5), dp(12), dp(5));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            v.setLayoutParams(lp);
            int fg = c.primary ? 0xffffffff : color(R.color.text);
            if (c.icon != null) {
                ImageView iv = new ImageView(this);
                iv.setImageDrawable(new Icons(c.icon, fg));
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(16), dp(16));
                ip.rightMargin = c.label.length() > 0 ? dp(6) : 0;
                iv.setLayoutParams(ip);
                v.addView(iv);
            } else if (c.key != null) {
                TextView k = new TextView(this);
                k.setText(c.key);
                k.setTextSize(13);
                k.setTypeface(Typeface.DEFAULT_BOLD);
                k.setTextColor(fg);
                k.setPadding(0, 0, dp(6), 0);
                v.addView(k);
            }
            if (c.label.length() > 0) {
                TextView t = new TextView(this);
                t.setText(c.label);
                t.setTextSize(15);
                t.setTextColor(fg);
                if (c.primary)
                    t.setTypeface(Typeface.DEFAULT_BOLD);
                v.addView(t);
            }
            footer.addView(v);
        }
        fitChips();
    }

    /** Five chips must fit one line at the screen size: smaller text (down to 10 sp) until they do. */
    private void fitChips() {
        int avail = getResources().getDisplayMetrics().widthPixels - dp(24);
        for (float sp = 15; sp >= 10; sp--) {
            int total = 0;
            for (int i = 0; i < footer.getChildCount(); i++) {
                LinearLayout chip = (LinearLayout) footer.getChildAt(i);
                for (int j = 0; j < chip.getChildCount(); j++)
                    if (chip.getChildAt(j) instanceof TextView) {
                        TextView t = (TextView) chip.getChildAt(j);
                        boolean key = j < chip.getChildCount() - 1; // "ENTER" before the label
                        t.setTextSize(key ? sp - 2 : sp);
                    }
                if (sp < 14)
                    chip.setPadding(dp(8), dp(5), dp(9), dp(5));
                chip.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                total += chip.getMeasuredWidth() + dp(8);
            }
            if (total <= avail)
                return;
        }
    }

    private TextView text(String s, float sp, int colorRes, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color(colorRes));
        if (bold)
            t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private int color(int res) {
        return getResources().getColor(res);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** "187 MB" (no decimals from 10 MB), "4,2 MB" below; decimal comma in Spanish. */
    static String mb(long bytes) {
        double m = bytes / 1048576.0;
        return String.format(Locale.getDefault(), m >= 10 ? "%.0f MB" : "%.1f MB", m);
    }

    /** "11,2 MB" */
    static String mb1(long bytes) {
        return String.format(Locale.getDefault(), "%.1f MB", bytes / 1048576.0);
    }

    /** The number only, as precise as {@code total}'s unit: "62" (of 204 MB), "11,2" (of 19,7 MB). */
    static String mbNumber(long bytes, long total) {
        return String.format(Locale.getDefault(), total >= 10 * 1048576L ? "%.0f" : "%.1f", bytes / 1048576.0);
    }

    private String duration(long seconds) {
        if (seconds < 60)
            return getString(R.string.dur_sec, Math.max(1, seconds));
        long min = (seconds + 59) / 60;
        if (min < 60)
            return getString(R.string.dur_min, min);
        return getString(R.string.dur_h, min / 60, min % 60);
    }

    /** "2026-12-05" -> "05-12" */
    private static String dm(String day) {
        return day.length() == 10 ? day.substring(8) + "-" + day.substring(5, 7) : day;
    }

    private static String shorten(String s, int max) {
        if (s == null)
            return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    // --- Camera integration (see PMCADemo's BaseActivity) ------------------------------------

    /** null = not sent yet in this resume. */
    private Boolean apoBlocked;

    /**
     * Energy: the camera may power itself off (its own auto power-off timer) whenever the app is idle; it is held
     * on only while something needs it: reading the card, an upload (paused too), or the phone page.
     */
    private void updateAutoPowerOff() {
        if (isFinishing())
            return;
        ApiServer phone = engine.phoneServer();
        // On external power the camera stays on while the app is open (no battery to save)
        boolean need = engine.externalPower() || engine.busy() || engine.phoneWaiting() || (phone != null && phone.running())
                || engine.tracker.snapshot().state == SyncStatus.State.STARTING;
        if (apoBlocked != null && apoBlocked == need)
            return;
        apoBlocked = need;
        setAutoPowerOff(!need);
        Logger.info("Auto power-off " + (need ? "held off" : "allowed (idle)"));
    }

    /** APO/NO keeps the camera on; APO/NORMAL gives it back its own power-off timer (see PMCADemo). */
    private void setAutoPowerOff(boolean enable) {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.apo");
        intent.putExtra("apo_info", enable ? "APO/NORMAL" : "APO/NO");
        sendBroadcast(intent);
    }

    /** Tells the camera which app is in front (required by the PMCA environment). */
    private void notifyAppInfo() {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
        intent.putExtra("package_name", getComponentName().getPackageName());
        intent.putExtra("class_name", getComponentName().getClassName());
        sendBroadcast(intent);
    }
}
