package com.github.akabilih.ncupload.app;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.TreeSet;

/**
 * Every source that could say the camera is on external power (0.7.5: on Biel's RX100 V the battery broadcast said
 * "plugged=0, discharging" with the USB cable in and "USB power supply" on). Logged at start and in each heartbeat,
 * so one LOG.TXT tells which source works: the battery broadcast (all its extras, Sony may add its own), the
 * kernel's /sys/class/power_supply, and the USB state broadcast.
 */
final class PowerProbe {
    private PowerProbe() {
    }

    private static final File SUPPLIES = new File("/sys/class/power_supply");

    /** "ac online=1 type=Mains; usb online=0 ..." from the kernel, or "" if it cannot be read. */
    static String sysfs() {
        File[] dirs = SUPPLIES.listFiles();
        if (dirs == null)
            return "";
        StringBuilder sb = new StringBuilder();
        for (File d : dirs) {
            StringBuilder one = new StringBuilder();
            for (String f : new String[]{"online", "present", "status", "type", "voltage_now", "capacity", "current_now"}) {
                String v = read(new File(d, f));
                if (v != null)
                    one.append(' ').append(f).append('=').append(v);
            }
            if (one.length() > 0)
                sb.append(sb.length() > 0 ? "; " : "").append(d.getName()).append(one);
        }
        return sb.toString();
    }

    /** True if the kernel reports a mains or USB supply online. */
    static boolean sysfsOnline() {
        File[] dirs = SUPPLIES.listFiles();
        if (dirs == null)
            return false;
        for (File d : dirs) {
            String type = read(new File(d, "type"));
            if (type != null && "Battery".equalsIgnoreCase(type))
                continue;
            if ("1".equals(read(new File(d, "online"))))
                return true;
        }
        return false;
    }

    /** All extras of the sticky battery broadcast, sorted, e.g. "level=70, plugged=0, ...". */
    static String batteryExtras(Context ctx) {
        try {
            Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            return extras(i);
        } catch (Throwable e) {
            return "cannot read: " + e;
        }
    }

    /** The sticky USB state broadcast (hidden API "android.hardware.usb.action.USB_STATE"), if the camera has one. */
    static String usbState(Context ctx) {
        try {
            Intent i = ctx.registerReceiver(null, new IntentFilter("android.hardware.usb.action.USB_STATE"));
            return i == null ? "none" : extras(i);
        } catch (Throwable e) {
            return "cannot read: " + e;
        }
    }

    static String extras(Intent i) {
        if (i == null)
            return "none";
        Bundle b = i.getExtras();
        if (b == null)
            return "no extras";
        StringBuilder sb = new StringBuilder();
        for (String k : new TreeSet<String>(b.keySet())) {
            if ("icon-small".equals(k))
                continue;
            sb.append(sb.length() > 0 ? ", " : "").append(k).append('=').append(b.get(k));
        }
        return sb.toString();
    }

    /** One line with everything, for the log. */
    static String describe(Context ctx) {
        return "battery broadcast {" + batteryExtras(ctx) + "}; USB state {" + usbState(ctx) + "}; kernel {" + sysfs() + "}";
    }

    private static String read(File f) {
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            try {
                String s = r.readLine();
                return s == null ? null : s.trim();
            } finally {
                r.close();
            }
        } catch (Throwable e) {
            return null;
        }
    }
}
