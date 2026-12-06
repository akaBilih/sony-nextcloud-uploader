package com.github.akabilih.ncupload.app;

import android.os.StatFs;

import com.github.akabilih.ncupload.config.PrivateSpace;

import java.io.File;

/** Free space on the camera's internal memory (/data) and the card, for the log (0.8.2, ENOSPC). */
final class Storage {
    private Storage() {
    }

    /** Bytes free for the app on the file system holding f, or -1. */
    @SuppressWarnings("deprecation")
    static long free(File f) {
        try {
            StatFs s = new StatFs(f.getPath());
            return (long) s.getAvailableBlocks() * s.getBlockSize();
        } catch (Throwable e) {
            return -1;
        }
    }

    @SuppressWarnings("deprecation")
    static long total(File f) {
        try {
            StatFs s = new StatFs(f.getPath());
            return (long) s.getBlockCount() * s.getBlockSize();
        } catch (Throwable e) {
            return -1;
        }
    }

    /** "1.2 MB free of 512.0 MB" or "unknown". */
    static String describe(File f) {
        long free = free(f), total = total(f);
        return free < 0 ? "unknown" : PrivateSpace.human(free) + " free of " + PrivateSpace.human(total);
    }
}
