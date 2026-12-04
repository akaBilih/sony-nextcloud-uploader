package com.github.akabilih.ncupload.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.text.format.Formatter;
import android.view.KeyEvent;
import android.widget.ScrollView;
import android.widget.TextView;

import com.github.akabilih.ncupload.media.MediaScanner;
import com.github.akabilih.ncupload.net.Connector;
import com.github.akabilih.ncupload.net.TlsProbe;
import com.github.akabilih.ncupload.net.TrustStore;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Stage 1: show device facts, bring up Wi-Fi and do a dry run: scan the card's photos and videos, read their capture
 * dates and show what would be uploaded, by day (NextcloudSync/stage1-report.txt). Nothing is uploaded or changed.
 * ENTER still runs the stage 0 TLS probe against NextcloudSync/probe-urls.txt (NextcloudSync/stage0-report.txt).
 */
public class MainActivity extends Activity {
    // Camera button scan codes (com.sony.scalar.sysutil.ScalarInput), copied so we need no Sony stubs.
    private static final int ISV_KEY_UP = 103;
    private static final int ISV_KEY_DOWN = 108;
    private static final int ISV_KEY_ENTER = 232;
    private static final int ISV_KEY_SK1 = 229;
    private static final int ISV_KEY_MENU = 514;
    private static final int ISV_KEY_SK2 = 513;
    private static final int ISV_KEY_DELETE = 595;

    static final String[] DEFAULT_URLS = {
            "# One https URL per line. Add your Nextcloud, e.g. https://cloud.example.org/remote.php/dav/",
            "https://drive.monibifela.com/remote.php/dav/",
            "https://valid-isrgrootx1.letsencrypt.org/",
            "https://valid-isrgrootx2.letsencrypt.org/",
            "# Must be REJECTED (expired certificate):",
            "https://expired-isrgrootx1.letsencrypt.org/",
            "# Must be REJECTED (root not in the Mozilla store):",
            "https://untrusted-root.badssl.com/",
    };

    private TextView status;
    private TextView logView;
    private ScrollView scroll;
    private final Handler handler = new Handler();
    private final List<String> report = new ArrayList<String>();

    private WifiManager wifi;
    private BroadcastReceiver networkReceiver;
    private boolean probeRunning;
    private boolean scanRunning;
    private boolean probedThisConnection;
    private boolean inWifiSettings;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main);
        status = (TextView) findViewById(R.id.status);
        logView = (TextView) findViewById(R.id.log);
        scroll = (ScrollView) findViewById(R.id.scroll);
        wifi = (WifiManager) getSystemService(Context.WIFI_SERVICE);

        networkReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                NetworkInfo info = intent.getParcelableExtra(WifiManager.EXTRA_NETWORK_INFO);
                if (info != null)
                    onNetworkState(info.getDetailedState());
            }
        };

        Logger.info("Start " + BuildConfig.VERSION_NAME);
        List<String> lines = new ArrayList<String>();
        DeviceReport.collect(this, lines);
        for (String l : lines)
            append(l);
        startScan();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inWifiSettings = false;
        notifyAppInfo();
        setAutoPowerOff(false);
        registerReceiver(networkReceiver, new IntentFilter(WifiManager.NETWORK_STATE_CHANGED_ACTION));
        setStatus("Turning on Wi-Fi...");
        wifi.setWifiEnabled(true);
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(networkReceiver);
        // Keep Wi-Fi on while the camera's own Wi-Fi settings screen is in front.
        if (!inWifiSettings)
            wifi.setWifiEnabled(false);
        setAutoPowerOff(true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        WifiRestore.restore(this);
    }

    private void onNetworkState(NetworkInfo.DetailedState state) {
        switch (state) {
            case CONNECTING:
            case AUTHENTICATING:
            case OBTAINING_IPADDR:
                setStatus("Wi-Fi: " + state.name().toLowerCase().replace('_', ' ') + "...");
                break;
            case CONNECTED:
                WifiInfo info = wifi.getConnectionInfo();
                setStatus("Connected to " + info.getSSID() + " (" + Formatter.formatIpAddress(info.getIpAddress()) + ")");
                break;
            case DISCONNECTED:
                probedThisConnection = false;
                setStatus("Wi-Fi disconnected. MENU opens the Wi-Fi settings.");
                break;
            case FAILED:
                setStatus("Wi-Fi failed. MENU opens the Wi-Fi settings.");
                break;
            default:
                break;
        }
    }

    /** Stage 1 dry run. Read-only: lists folders and reads file headers. */
    private void startScan() {
        if (scanRunning)
            return;
        scanRunning = true;
        final File card = Environment.getExternalStorageDirectory();
        final String state = Environment.getExternalStorageState();
        final int offset = CameraClock.offsetMinutes();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<String> fileLines = new ArrayList<String>();
                try {
                    postAppend("== Stage 1: dry run (nothing is uploaded or changed)");
                    postAppend("Card: " + card + " (" + state + ")");
                    if (!Environment.MEDIA_MOUNTED.equals(state) && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
                        postAppend("No memory card: nothing to scan.");
                        postStatus("No memory card. Insert one and reopen the app. (ENTER: TLS probe)");
                        return;
                    }
                    postStatus("Scanning the card...");
                    MediaScanner.Result r = new MediaScanner(offset).scan(card);
                    int[] kinds = new int[3];
                    long bytes = 0;
                    java.util.Map<String, Integer> sources = new java.util.TreeMap<String, Integer>();
                    for (MediaScanner.Item it : r.items) {
                        kinds[it.kind.ordinal()]++;
                        bytes += it.size;
                        Integer c = sources.get(it.dateSource);
                        sources.put(it.dateSource, c == null ? 1 : c + 1);
                        fileLines.add((it.captured == null ? "unknown            " : it.captured) + "  " + it.kind
                                + "  " + MediaScanner.mb(it.size) + "  " + it.dateSource + "  " + it.file.getPath());
                    }
                    postAppend("Folders: " + (r.rootsFound.isEmpty() ? "none of " + DeviceReport.join(MediaScanner.ROOTS)
                            : DeviceReport.join(r.rootsFound.toArray(new String[0]))));
                    postAppend("Found " + r.items.size() + " files: " + kinds[0] + " JPG, " + kinds[1] + " ARW, " + kinds[2]
                            + " video, " + MediaScanner.mb(bytes) + " (scan " + r.millis + " ms)");
                    postAppend("Dates from: " + sources);
                    if (!r.skipped.isEmpty())
                        postAppend("Other files (ignored): " + r.skipped);
                    postAppend("== Would upload, by day (camera local time)");
                    for (String l : MediaScanner.summaryByDay(r.items))
                        postAppend(l);
                    postStatus("Dry run done: " + r.items.size() + " files. Report: NextcloudSync/stage1-report.txt  (ENTER: TLS probe)");
                } catch (Throwable e) {
                    postAppend("Scan crashed: " + e);
                    Logger.error("Scan crashed: " + e);
                } finally {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            scanRunning = false;
                            writeReport("stage1-report.txt", fileLines);
                        }
                    });
                }
            }
        }).start();
    }

    private void startProbe() {
        if (probeRunning)
            return;
        probeRunning = true;
        final List<String> urls = readUrls();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    TrustStore trust = TrustStore.bundled();
                    TlsProbe probe = new TlsProbe(Connector.DIRECT, trust, 20000);
                    postAppend("== TLS probe (" + urls.size() + " URLs)");
                    for (String url : urls) {
                        postStatus("Probing " + url);
                        try {
                            TlsProbe.Result r = probe.probe(new TlsProbe.Target(url), CameraClock.now());
                            for (String l : r.lines)
                                postAppend(l);
                        } catch (Throwable e) {
                            postAppend("== " + url);
                            postAppend("  error: " + e);
                        }
                    }
                    postStatus("Done. Report: NextcloudSync/stage0-report.txt  (ENTER: run again)");
                } catch (Throwable e) {
                    postAppend("Probe crashed: " + e);
                    Logger.error("Probe crashed: " + e);
                } finally {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            probeRunning = false;
                            writeReport("stage0-report.txt", null);
                        }
                    });
                }
            }
        }).start();
    }

    private List<String> readUrls() {
        File f = new File(Logger.dir(), "probe-urls.txt");
        List<String> urls = new ArrayList<String>();
        try {
            if (!f.exists()) {
                Logger.dir().mkdirs();
                PrintWriter w = new PrintWriter(new FileWriter(f));
                for (String l : DEFAULT_URLS)
                    w.println(l);
                w.close();
            }
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.length() > 0 && !line.startsWith("#"))
                    urls.add(line);
            }
            r.close();
        } catch (IOException e) {
            append("Could not read " + f + ": " + e);
            for (String l : DEFAULT_URLS)
                if (!l.startsWith("#"))
                    urls.add(l);
        }
        return urls;
    }

    /** Writes everything shown so far, plus optional extra lines (the full file list), to the card. */
    private void writeReport(String name, List<String> extra) {
        try {
            Logger.dir().mkdirs();
            PrintWriter w = new PrintWriter(new FileWriter(new File(Logger.dir(), name)));
            for (String l : report)
                w.println(l);
            if (extra != null && !extra.isEmpty()) {
                w.println("== Files (capture time, kind, size, date source, path)");
                for (String l : extra)
                    w.println(l);
            }
            w.close();
        } catch (IOException e) {
            append("Could not write report: " + e);
        }
    }

    // --- UI helpers -------------------------------------------------------------------------

    private void setStatus(String s) {
        status.setText(s);
        Logger.info("Status: " + s);
    }

    private void append(String line) {
        report.add(line);
        Logger.info(line);
        logView.append(line + "\n");
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.fullScroll(ScrollView.FOCUS_DOWN);
            }
        });
    }

    private void postAppend(final String line) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                append(line);
            }
        });
    }

    private void postStatus(final String s) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                setStatus(s);
            }
        });
    }

    // --- Camera integration (see PMCADemo's BaseActivity) ------------------------------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (event.getScanCode()) {
            case ISV_KEY_UP:
                scroll.smoothScrollBy(0, -scroll.getHeight() / 2);
                return true;
            case ISV_KEY_DOWN:
                scroll.smoothScrollBy(0, scroll.getHeight() / 2);
                return true;
            case ISV_KEY_ENTER:
            case ISV_KEY_MENU:
            case ISV_KEY_SK1:
            case ISV_KEY_DELETE:
            case ISV_KEY_SK2:
                return true; // handled on key up
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        switch (event.getScanCode()) {
            case ISV_KEY_ENTER:
                startProbe();
                return true;
            case ISV_KEY_MENU:
            case ISV_KEY_SK1:
                inWifiSettings = true;
                probedThisConnection = false;
                startActivity(new Intent("com.sony.scalar.app.wifisettings.WifiSettings"));
                return true;
            case ISV_KEY_DELETE:
            case ISV_KEY_SK2:
                finish();
                return true;
            default:
                return super.onKeyUp(keyCode, event);
        }
    }

    /** Keep the camera from powering off while we work. */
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
