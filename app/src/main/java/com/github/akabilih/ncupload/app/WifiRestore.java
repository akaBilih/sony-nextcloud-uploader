package com.github.akabilih.ncupload.app;

import android.content.Context;
import android.net.wifi.WifiManager;

/**
 * Puts the camera's Wi-Fi back the way it was when the app started. Wi-Fi left on after the app
 * breaks app installs over USB (RELOADED / PMCA "Communication error 201: Error completed (SSL error)").
 */
final class WifiRestore {
    /** Wi-Fi state when this process first started the app; null until recorded. */
    private static Boolean wasEnabled;

    private WifiRestore() {
    }

    /** Records the state once per process, before we turn Wi-Fi on. */
    static synchronized void record(Context ctx) {
        if (wasEnabled == null)
            wasEnabled = wifi(ctx).isWifiEnabled();
    }

    /** Restores the recorded state (off if nothing was recorded). Safe to call more than once. */
    static synchronized void restore(Context ctx) {
        boolean on = wasEnabled != null && wasEnabled;
        WifiManager w = wifi(ctx);
        if (w != null && w.isWifiEnabled() != on) {
            w.setWifiEnabled(on);
            Logger.info("Wi-Fi restored to " + (on ? "on" : "off"));
        }
    }

    private static WifiManager wifi(Context ctx) {
        return (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }
}
