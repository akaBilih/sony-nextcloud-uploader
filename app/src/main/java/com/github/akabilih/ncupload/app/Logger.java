package com.github.akabilih.ncupload.app;

import android.os.Environment;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Appends to NextcloudSync/LOG.TXT on the memory card. Never log credentials. */
public final class Logger {
    private Logger() {
    }

    public static File dir() {
        return new File(Environment.getExternalStorageDirectory(), "NextcloudSync");
    }

    public static File file() {
        return new File(dir(), "LOG.TXT");
    }

    private static synchronized void log(String level, String msg) {
        try {
            dir().mkdirs();
            BufferedWriter w = new BufferedWriter(new FileWriter(file(), true));
            try {
                w.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()))
                        .append(" [").append(level).append("] ").append(msg);
                w.newLine();
            } finally {
                w.close();
            }
        } catch (IOException e) {
            // no card, nothing we can do
        }
    }

    public static void info(String msg) {
        log("INFO", msg);
    }

    public static void error(String msg) {
        log("ERROR", msg);
    }
}
