package com.github.akabilih.ncupload.app;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Debug;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;

/**
 * Finds out why the whole camera reboots while the app runs (0.7.3, Biel): every 10 s in front, one "HB:" line in
 * LOG.TXT, written straight to the card (fsync), so the last state before a reboot is kept. RUN.TXT marks a run in
 * progress: it is deleted on a normal exit, so finding it at start means the previous run ended abruptly.
 */
final class Heartbeat {
    private Heartbeat() {
    }

    /** Writes heartbeats off the UI thread (the fsync waits for the card). */
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor();

    private static File marker() {
        return new File(Logger.dir(), "RUN.TXT");
    }

    /** At start, before anything else is logged: report an abrupt end of the previous run, then mark this one. */
    static void start() {
        checkAbruptEnd("app start");
        try {
            FileOutputStream o = new FileOutputStream(marker());
            o.write(String.valueOf(System.currentTimeMillis()).getBytes("US-ASCII"));
            o.getFD().sync();
            o.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * If RUN.TXT is there, the last run did not end normally: log it with the last heartbeat and the camera's uptime
     * (a low uptime means the camera rebooted), and remove the marker.
     */
    static void checkAbruptEnd(String where) {
        File m = marker();
        if (!m.exists())
            return;
        String hb = lastHeartbeat();
        Logger.error("Previous run ended abruptly (camera rebooted, switched off or the app was killed), seen at "
                + where + ", camera up " + android.os.SystemClock.elapsedRealtime() / 1000 + " s; last "
                + (hb == null ? "heartbeat: none" : "heartbeat: " + hb));
        m.delete();
    }

    /** On a normal exit (the camera's Exit completed with the app open, or the activity finishing). */
    static void stop() {
        marker().delete();
    }

    /** One line with what could be running out: memory, threads, battery. Cheap (no file scan, no process list). */
    static void beat(Context ctx, String state, String battery, boolean external, String detail) {
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) / 1024;
        StringBuilder sb = new StringBuilder("HB: ").append(state)
                .append(", heap ").append(used).append('/').append(rt.maxMemory() / 1024).append(" KB")
                .append(", native ").append(Debug.getNativeHeapAllocatedSize() / 1024).append(" KB")
                .append(", threads ").append(Thread.activeCount());
        try {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            ((ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
            sb.append(", system free ").append(mi.availMem / (1024 * 1024)).append(" MB")
                    .append(mi.lowMemory ? " LOW" : "");
        } catch (Throwable ignored) {
        }
        sb.append(", battery ").append(battery).append(external ? ", external power" : "")
                .append(", uptime ").append(android.os.SystemClock.elapsedRealtime() / 1000).append(" s")
                .append("; ").append(detail);
        final String line = sb.toString();
        WRITER.execute(new Runnable() {
            @Override
            public void run() {
                Logger.sync(line);
            }
        });
    }

    /** The last "HB:" line in LOG.TXT (reads only its tail). */
    private static String lastHeartbeat() {
        String hb = lastHeartbeat(Logger.file());
        return hb != null ? hb : lastHeartbeat(new java.io.File(Logger.dir(), "LOG1.TXT")); // just rotated
    }

    private static String lastHeartbeat(java.io.File log) {
        try {
            RandomAccessFile f = new RandomAccessFile(log, "r");
            try {
                long len = f.length();
                int n = (int) Math.min(len, 16384);
                byte[] b = new byte[n];
                f.seek(len - n);
                f.readFully(b);
                String tail = new String(b, "UTF-8");
                int i = tail.lastIndexOf("HB: ");
                if (i < 0)
                    return null;
                int start = tail.lastIndexOf('\n', i) + 1;
                int end = tail.indexOf('\n', i);
                return tail.substring(start, end < 0 ? tail.length() : end).trim();
            } finally {
                f.close();
            }
        } catch (Throwable e) {
            return null;
        }
    }
}
