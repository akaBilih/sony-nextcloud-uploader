package com.github.akabilih.ncupload.app;

import android.os.Environment;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;

/**
 * Appends to NCSYNC/LOG.TXT on the memory card. Never log credentials.
 * The camera's card file system (FuFsys, a FUSE layer) only takes 8.3 names: a long name like "NextcloudSync"
 * fails with ENOENT (seen on the RX100 V, 0.1.2). Keep every folder and file name on the card 8.3, upper case.
 */
public final class Logger {
    private Logger() {
    }

    private static volatile File chosen;
    /** When this process loaded the class (about when it started), elapsedRealtime. */
    private static final long PROCESS_T0 = android.os.SystemClock.elapsedRealtime();

    static long processAgeMs() {
        return android.os.SystemClock.elapsedRealtime() - PROCESS_T0;
    }

    /** The folder CardProbe found writable; until then (or if none), NCSYNC on the card. */
    public static void setDir(File dir) {
        chosen = dir;
    }

    public static File dir() {
        File d = chosen;
        return d != null ? d : new File(Environment.getExternalStorageDirectory(), "NCSYNC");
    }

    /**
     * Creates the app folder (NCSYNC) if needed. Returns null when it exists, else a message with the exact
     * path, the card state and why it failed, to show on screen.
     */
    public static String ensureDir() {
        File d = dir();
        if (d.isDirectory())
            return null;
        d.mkdirs();
        if (d.isDirectory())
            return null;
        File parent = d.getParentFile();
        return "Cannot create " + d.getPath() + " (card state: " + Environment.getExternalStorageState()
                + "; " + (parent == null ? "no parent" : parent.getPath() + (parent.isDirectory() ? " exists" : " missing")
                + (parent.canWrite() ? ", writable" : ", NOT writable"))
                + (d.exists() ? "; a file with that name is in the way" : "") + ")"
                + "\n  id: " + run("id")
                + "\n  ls -ld: " + run("ls", "-ld", parent == null ? "/" : parent.getPath())
                + "\n  mkdir: " + run("mkdir", d.getPath())
                + "\n  mount: " + mountLine(parent);
    }

    /** Runs a system command and returns its output (stdout and stderr), for diagnostics only. */
    private static String run(String... cmd) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null && sb.length() < 400)
                sb.append(sb.length() > 0 ? " | " : "").append(line);
            r.close();
            int code = p.waitFor();
            return (sb.length() == 0 ? "(no output)" : sb.toString()) + " [exit " + code + "]";
        } catch (Throwable e) {
            return "failed: " + e;
        }
    }

    /** The /proc/mounts lines for the card (to see ro/rw, uid, gid and umask). */
    private static String mountLine(File card) {
        StringBuilder sb = new StringBuilder();
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/mounts"));
            String line;
            while ((line = r.readLine()) != null)
                if (line.contains("sdcard") || line.contains("vfat") || line.contains("fuse"))
                    sb.append(sb.length() > 0 ? " | " : "").append(line);
            r.close();
        } catch (IOException e) {
            return "cannot read /proc/mounts: " + e;
        }
        return sb.length() == 0 ? "no sdcard/vfat line" : sb.toString();
    }

    public static File file() {
        return new File(dir(), "LOG.TXT");
    }

    /** LOG.TXT is moved to LOG1.TXT (replacing it) when it passes this (0.8.2): two files, at most about 2 MB. */
    static final long MAX_LOG = 1024 * 1024;
    private static int writes;

    /** Every 100 lines (and on the first): LOG.TXT over {@link #MAX_LOG} becomes LOG1.TXT. */
    private static void rotateIfBig() {
        if (writes++ % 100 != 0)
            return;
        File f = file();
        if (f.length() <= MAX_LOG)
            return;
        File old = new File(dir(), "LOG1.TXT");
        old.delete();
        f.renameTo(old);
    }

    private static synchronized void log(String level, String msg, boolean sync) {
        try {
            dir().mkdirs();
            rotateIfBig();
            java.io.FileOutputStream o = new java.io.FileOutputStream(file(), true);
            BufferedWriter w = new BufferedWriter(new java.io.OutputStreamWriter(o, "UTF-8"));
            try {
                w.append(CameraClock.format(CameraClock.now(), "yyyy-MM-dd HH:mm:ss"))
                        .append(" [").append(level).append("] ").append(msg);
                w.newLine();
                w.flush();
                if (sync)
                    o.getFD().sync(); // on the card now: survives a reboot right after
            } finally {
                w.close();
            }
        } catch (IOException e) {
            // no card, nothing we can do
        }
    }

    private static void log(String level, String msg) {
        log(level, msg, false);
    }

    /** Like info, but forced onto the card before returning (heartbeat, crash). */
    public static void sync(String msg) {
        log("INFO", msg, true);
    }

    public static void info(String msg) {
        log("INFO", msg);
    }

    public static void error(String msg) {
        log("ERROR", msg);
    }
}
