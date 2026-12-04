package com.github.akabilih.ncupload.app;

import android.content.Context;
import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Stage 0: everything we want to know about the camera, as text lines. Read-only; touches no photos. */
final class DeviceReport {
    private DeviceReport() {
    }

    static void collect(Context ctx, List<String> out) {
        out.add("== Device");
        out.add("Build: " + Build.BRAND + " / " + Build.MODEL + " / " + Build.DEVICE + " / " + Build.PRODUCT);
        out.add("Android " + Build.VERSION.RELEASE + ", API " + Build.VERSION.SDK_INT + ", build " + Build.VERSION.INCREMENTAL);
        out.add("ABI: " + Build.CPU_ABI + " " + Build.CPU_ABI2);
        out.add("VM: " + System.getProperty("java.vm.name") + " " + System.getProperty("java.vm.version")
                + ", heap max " + (Runtime.getRuntime().maxMemory() / (1024 * 1024)) + " MB, CPUs " + Runtime.getRuntime().availableProcessors());
        out.add("Sony model: " + sony("getString", "model.name") + ", firmware " + sony("getFirmwareVersion", null)
                + ", platform " + sony("getString", "version.platform"));

        out.add("== Clock");
        Date now = CameraClock.now();
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss zzz", Locale.US);
        out.add("Camera time: " + CameraClock.describe());
        out.add("Android system time: " + f.format(new Date()) + " (zone " + TimeZone.getDefault().getID() + ", not used)");
        if (now.getTime() < BuildConfig.BUILD_TIME)
            out.add("!! Camera clock is before this app was built (" + CameraClock.format(new Date(BuildConfig.BUILD_TIME), "yyyy-MM-dd HH:mm")
                    + "). Certificate checks will fail: set the camera date.");

        out.add("== App");
        out.add("Version " + BuildConfig.VERSION_NAME + ", APK " + (new File(ctx.getPackageCodePath()).length() / 1024) + " KB");

        out.add("== Platform TLS (reference only)");
        try {
            SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket();
            out.add("Protocols supported: " + join(s.getSupportedProtocols()));
            out.add("Protocols enabled:   " + join(s.getEnabledProtocols()));
            out.add("Cipher suites supported: " + s.getSupportedCipherSuites().length);
            s.close();
        } catch (Throwable e) {
            out.add("Platform TLS error: " + e);
        }

        out.add("== Storage");
        File card = Environment.getExternalStorageDirectory();
        out.add("External storage: " + card + " (" + Environment.getExternalStorageState() + ")");
        String[] top = card.list();
        out.add("Top level: " + (top == null ? "(unreadable)" : join(top)));
        for (String dir : new String[]{"DCIM", "PRIVATE", "MP_ROOT", "AVCHD", "M4ROOT"}) {
            File d = new File(card, dir);
            if (d.exists()) {
                Map<String, int[]> counts = new TreeMap<String, int[]>();
                long[] bytes = new long[1];
                count(d, counts, bytes, 0);
                out.add(dir + ": " + describe(counts) + ", " + (bytes[0] / (1024 * 1024)) + " MB");
            }
        }
        File dcim = new File(card, "DCIM");
        String[] sub = dcim.list();
        if (sub != null)
            out.add("DCIM folders: " + join(sub));
    }

    /** Counts files per extension, at most 6 levels deep. Only lists names; never opens files. */
    private static void count(File dir, Map<String, int[]> counts, long[] bytes, int depth) {
        File[] files = dir.listFiles();
        if (files == null || depth > 6)
            return;
        for (File f : files) {
            if (f.isDirectory()) {
                count(f, counts, bytes, depth + 1);
            } else {
                String name = f.getName();
                int dot = name.lastIndexOf('.');
                String ext = dot >= 0 ? name.substring(dot + 1).toUpperCase(Locale.US) : "(none)";
                int[] c = counts.get(ext);
                if (c == null)
                    counts.put(ext, c = new int[1]);
                c[0]++;
                bytes[0] += f.length();
            }
        }
    }

    private static String describe(Map<String, int[]> counts) {
        if (counts.isEmpty())
            return "empty";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, int[]> e : counts.entrySet()) {
            if (sb.length() > 0)
                sb.append(", ");
            sb.append(e.getValue()[0]).append(' ').append(e.getKey());
        }
        return sb.toString();
    }

    /** Calls com.sony.scalar.sysutil.ScalarProperties by reflection, so we need no Sony stubs to build. */
    private static String sony(String method, String arg) {
        try {
            Class<?> c = Class.forName("com.sony.scalar.sysutil.ScalarProperties");
            Object v;
            if (arg == null) {
                v = c.getMethod(method).invoke(null);
            } else {
                Method m = c.getMethod(method, String.class);
                v = m.invoke(null, arg);
            }
            return String.valueOf(v);
        } catch (Throwable e) {
            return "n/a";
        }
    }

    static String join(String[] items) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0)
                sb.append(", ");
            sb.append(s);
        }
        return sb.toString();
    }
}
