package com.github.akabilih.ncupload.app;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

/**
 * The camera's real clock. On PMCA cameras the Android system time is not the one set in the camera
 * menu ("The system time cannot be used, as it is not set correctly", OpenMemories-Framework
 * DateTime.CameraDateTime). The real time comes from com.sony.scalar.sysutil.TimeUtil:
 * getCurrentCalendar() returns UTC fields (month 1-12) and getCurrentTimeZone() the offset in minutes.
 * Called by reflection so we need no Sony stubs to build; off the camera it falls back to the system clock.
 */
final class CameraClock {
    private CameraClock() {
    }

    /** Current instant according to the camera clock, or the system clock when not on a camera. */
    static Date now() {
        try {
            Object cal = timeUtil("getCurrentCalendar");
            Calendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(field(cal, "year"), field(cal, "month") - 1, field(cal, "day"),
                    field(cal, "hour"), field(cal, "minute"), field(cal, "second"));
            return c.getTime();
        } catch (Throwable e) {
            return new Date();
        }
    }

    /** Offset of the camera's local time from UTC, in minutes (time zone + summer time). */
    static int offsetMinutes() {
        try {
            Object tz = timeUtil("getCurrentTimeZone");
            return field(tz, "gmtDiff") + field(tz, "summerTimeDiff");
        } catch (Throwable e) {
            return TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000;
        }
    }

    static boolean available() {
        try {
            timeUtil("getCurrentCalendar");
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Formats an instant in the camera's local time zone. */
    static String format(Date d, String pattern) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(new SimpleTimeZone(offsetMinutes() * 60000, "camera"));
        return f.format(d);
    }

    /** e.g. "2026-12-04 16:05:12 (UTC+01:00, from camera)". */
    static String describe() {
        int off = offsetMinutes();
        int abs = Math.abs(off);
        String zone = String.format(Locale.US, "UTC%c%02d:%02d", off < 0 ? '-' : '+', abs / 60, abs % 60);
        return format(now(), "yyyy-MM-dd HH:mm:ss") + " (" + zone + (available() ? ", from camera)" : ", system clock)");
    }

    private static Object timeUtil(String method) throws Exception {
        Object v = Class.forName("com.sony.scalar.sysutil.TimeUtil").getMethod(method).invoke(null);
        if (v == null)
            throw new IllegalStateException(method + " returned null");
        return v;
    }

    private static int field(Object o, String name) throws Exception {
        return o.getClass().getField(name).getInt(o);
    }
}
