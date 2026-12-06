package com.github.akabilih.ncupload.app;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.SystemClock;

/**
 * Owns the camera's Wi-Fi for the app, to save battery: Wi-Fi is only turned on when needed (ENTER / MENU), and if we
 * turned it on we switch it off when the app goes away. If it was already on when the app started, we leave it on.
 * (Until 0.7.3 this also waited for Wi-Fi to be really off and warned to pull the battery, for the USB install error
 * 201. That error was not the Wi-Fi: after Wi-Fi the camera's clock is set, so the installer checks the signature of
 * RELOADED's test certificate, which is invalid. Installing with --cert reloaded-test-cert-geotrust-expired-root.pem
 * fixes it.)
 */
final class WifiRestore {
    /** Wi-Fi state when this process started; null until recorded. */
    private static Boolean wasEnabled;
    /** True once we have turned Wi-Fi on ourselves. */
    private static boolean weTurnedOn;
    /** True once the app has used Wi-Fi in this process (stays true after restore): for the log. */
    private static boolean used;

    /** Whether Wi-Fi was used since the app started. */
    static synchronized boolean wasUsed() {
        return used;
    }

    private WifiRestore() {
    }

    /** Records the state once per process. Call before touching Wi-Fi. */
    static synchronized void record(Context ctx) {
        if (wasEnabled == null) {
            wasEnabled = wifi(ctx).isWifiEnabled();
            Logger.info("Wi-Fi at start: " + (wasEnabled ? "on" : "off"));
        }
    }

    /** Turns Wi-Fi on if it is off; returns true if it was already on. */
    static synchronized boolean ensureOn(Context ctx) {
        record(ctx);
        used = true;
        WifiManager w = wifi(ctx);
        if (w.isWifiEnabled())
            return true;
        weTurnedOn = true;
        Logger.info("Wi-Fi: turning on");
        w.setWifiEnabled(true);
        return false;
    }

    /**
     * If we turned Wi-Fi on and it was off at start: disconnect, switch it off and wait (up to timeoutMs, 0 = don't
     * wait) until it reports DISABLED. Blocks the calling thread. Safe to call more than once.
     */
    static synchronized void restore(Context ctx, long timeoutMs) {
        record(ctx);
        if (!weTurnedOn || wasEnabled) {
            Logger.info("Wi-Fi left as it was (" + (wasEnabled ? "on at start" : "never turned on") + ")");
            return;
        }
        WifiManager w = wifi(ctx);
        long t0 = SystemClock.elapsedRealtime();
        w.disconnect();
        w.setWifiEnabled(false);
        int state = w.getWifiState();
        if (timeoutMs <= 0) {
            weTurnedOn = false;
            Logger.info("Wi-Fi switching off (" + stateName(state) + ")");
            return;
        }
        while (state != WifiManager.WIFI_STATE_DISABLED && SystemClock.elapsedRealtime() - t0 < timeoutMs) {
            SystemClock.sleep(100);
            state = w.getWifiState();
        }
        long ms = SystemClock.elapsedRealtime() - t0;
        if (state == WifiManager.WIFI_STATE_DISABLED) {
            weTurnedOn = false;
            Logger.info("Wi-Fi off after " + ms + " ms");
        } else {
            Logger.error("Wi-Fi still " + stateName(state) + " after " + ms + " ms");
        }
    }

    static String stateName(int state) {
        switch (state) {
            case WifiManager.WIFI_STATE_DISABLED:
                return "disabled";
            case WifiManager.WIFI_STATE_DISABLING:
                return "disabling";
            case WifiManager.WIFI_STATE_ENABLED:
                return "enabled";
            case WifiManager.WIFI_STATE_ENABLING:
                return "enabling";
            default:
                return "unknown";
        }
    }

    private static WifiManager wifi(Context ctx) {
        return (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }
}
