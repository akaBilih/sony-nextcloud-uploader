package com.github.akabilih.ncupload.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The camera tells us the app was closed. Kill the process so nothing keeps running (same as PMCADemo). */
public class ExitCompletedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        // Also comes to a process started only for it (the app was not open): then the "Wi-Fi at start" line that
        // follows is that new process, not a run of the app.
        Logger.info("Exit completed (" + intent.getAction() + ", camera up " + android.os.SystemClock.elapsedRealtime() / 1000
                + " s, process up " + Logger.processAgeMs() / 1000 + " s, app " + (SyncEngine.exists() ? "open" : "not open")
                + ")");
        if (SyncEngine.exists())
            Heartbeat.stop(); // the app was open: a normal exit
        else
            Heartbeat.checkAbruptEnd("Exit completed"); // a process started only for this broadcast
        WifiRestore.restore(context, 0);
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
