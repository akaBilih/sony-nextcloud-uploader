package com.github.akabilih.ncupload.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The camera tells us the app was closed. Kill the process so nothing keeps running (same as PMCADemo). */
public class ExitCompletedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Logger.info("Exit completed");
        WifiRestore.restore(context);
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
