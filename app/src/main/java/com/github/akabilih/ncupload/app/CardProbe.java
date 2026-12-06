package com.github.akabilih.ncupload.app;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds the folder the app writes its log, reports and ledger to: NCSYNC on the card, else the app's internal
 * storage. On the RX100 V the card goes through Sony's FUSE layer (FuFsys), which only accepts 8.3 names:
 * "NextcloudSync" or "test-long-name.txt" fail with ENOENT, "NCSYNC" and "TEST.TXT" work (0.1.2/0.1.3 on the
 * camera). FAT is case-insensitive, so "ncsync" is the same folder. Keep every name on the card 8.3, upper case.
 * <p>
 * Also checks what the ledger's crash-safe save needs: fsync and rename (TEST.TXT -> TEST2.TXT). Only touches what
 * it creates itself (the folder and its test files).
 */
final class CardProbe {
    static final class Result {
        final List<String> lines = new ArrayList<String>();
        File chosen;
    }

    private CardProbe() {
    }

    static Result run(Context ctx) {
        Result r = new Result();
        File[] candidates = {new File(Environment.getExternalStorageDirectory(), "NCSYNC"), ctx.getFilesDir()};
        r.lines.add("== Folder probe");
        for (File dir : candidates) {
            List<String> notes = new ArrayList<String>();
            String problem = tryDir(dir, notes);
            r.lines.add((problem == null ? "  OK   " : "  FAIL ") + dir.getPath() + (problem == null ? "" : ": " + problem));
            for (String n : notes)
                r.lines.add("       " + n);
            if (problem == null) {
                r.chosen = dir;
                break;
            }
        }
        r.lines.add("  using: " + (r.chosen == null ? "none (no report or log)" : r.chosen.getPath()));
        return r;
    }

    /** Null when the folder exists or was created and a test file could be written and deleted there. */
    private static String tryDir(File dir, List<String> notes) {
        try {
            if (!dir.isDirectory() && !dir.mkdir())
                return "mkdir returned false" + (dir.exists() ? " (a file is in the way)" : "");
            File f = new File(dir, "TEST.TXT");
            File f2 = new File(dir, "TEST2.TXT");
            if (f2.exists())
                f2.delete();
            if (f.exists() && !f.delete())
                return "TEST.TXT exists and cannot be deleted";
            FileOutputStream out = new FileOutputStream(f);
            try {
                out.write("probe\n".getBytes("US-ASCII"));
                out.flush();
                try {
                    out.getFD().sync();
                    notes.add("fsync: OK");
                } catch (Throwable e) {
                    notes.add("fsync: FAILED " + e);
                }
            } finally {
                out.close();
            }
            if (f.renameTo(f2)) {
                notes.add("rename: OK (ledger saves will work)");
                f = f2;
            } else {
                notes.add("rename: FAILED (the ledger cannot be saved safely here)");
            }
            return f.delete() ? null : "written but delete returned false";
        } catch (Throwable e) {
            return e.toString();
        }
    }
}
