package com.github.akabilih.ncupload.app;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;

/**
 * Looks for the camera's own power information (0.7.7): with the USB cable in, Android's battery broadcast, USB
 * state and /sys/class/power_supply say nothing on the RX100 V. Logs, all by reflection (no Sony stubs):
 * Sony's didep.Power (remaining battery time listener) and its methods, the inhibition factors of didep.Status
 * (bytes that change with the camera's state; we look for one that changes when the cable goes in), and the
 * ScalarProperties about batteries, power and USB. Only logs; decides nothing.
 * <p>
 * 0.8.1: one look at start only. Biel's test (0.7.9: cable in 03:36:12, out 03:36:40) changed none of these, so
 * the listeners and the heartbeat polling are gone (fewer Sony calls); "Plugged in" is an option instead.
 */
final class SonyPower {
    private Object power;
    private Object status;
    private byte[] lastFactors;

    synchronized void start() {
        try {
            Class<?> p = Class.forName("com.sony.scalar.sysutil.didep.Power");
            Logger.info("Sony power API: " + methods(p));
            power = p.getMethod("getInstance").invoke(null);
            Class<?> l = Class.forName("com.sony.scalar.sysutil.didep.Power$BatteryRemainTimeListener");
            Object listener = Proxy.newProxyInstance(l.getClassLoader(), new Class<?>[]{l}, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method m, Object[] args) {
                    if ("onChanged".equals(m.getName()))
                        Logger.info("Sony power: battery remaining time " + (args != null && args.length > 0 ? args[0] : "?"));
                    return null;
                }
            });
            if (LISTEN)
                p.getMethod("setBatteryRemainTimeListener", l).invoke(power, listener);
        } catch (Throwable e) {
            Logger.info("Sony power API: not available (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
        }
        try {
            Class<?> s = Class.forName("com.sony.scalar.sysutil.didep.Status");
            status = s.getMethod("create").invoke(null);
            lastFactors = (byte[]) s.getMethod("getFactors").invoke(status);
            Logger.info("Sony status factors at start: " + hex(lastFactors));
            Class<?> l = Class.forName("com.sony.scalar.sysutil.didep.Status$InhFactorListener");
            Object listener = Proxy.newProxyInstance(l.getClassLoader(), new Class<?>[]{l}, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method m, Object[] args) {
                    if ("onChanged".equals(m.getName()) && args != null && args.length > 0 && args[0] instanceof byte[])
                        factorsChanged((byte[]) args[0]);
                    return null;
                }
            });
            if (LISTEN)
                s.getMethod("setInhFactorListener", l).invoke(status, listener);
        } catch (Throwable e) {
            Logger.info("Sony status factors: not available (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
        }
        Logger.info("Sony properties: " + properties());
        if (!LISTEN)
            stop();
    }

    /** Listen for changes (0.7.7-0.8.0); off since nothing changes with the cable. */
    private static final boolean LISTEN = false;

    /** For the heartbeat: the factors now (only what changed is logged by the listener). */
    synchronized String now() {
        if (status == null)
            return "no Sony status";
        try {
            byte[] f = (byte[]) status.getClass().getMethod("getFactors").invoke(status);
            if (lastFactors != null && !Arrays.equals(f, lastFactors))
                factorsChanged(f);
            return "factors " + f.length + " bytes, " + countNonZero(f) + " set";
        } catch (Throwable e) {
            return "factors unreadable";
        }
    }

    private synchronized void factorsChanged(byte[] f) {
        StringBuilder sb = new StringBuilder();
        if (lastFactors != null)
            for (int i = 0; i < Math.max(f.length, lastFactors.length); i++) {
                int a = i < lastFactors.length ? lastFactors[i] & 0xff : -1;
                int b = i < f.length ? f[i] & 0xff : -1;
                if (a != b)
                    sb.append(sb.length() > 0 ? ", " : "").append('[').append(i).append("] ").append(a).append("->").append(b);
            }
        lastFactors = f.clone();
        Logger.info("Sony status factors changed: " + (sb.length() > 0 ? sb : hex(f)));
    }

    synchronized void stop() {
        for (Object o : new Object[]{power, status})
            if (o != null)
                try {
                    o.getClass().getMethod("release").invoke(o);
                } catch (Throwable ignored) {
                }
        power = status = null;
    }

    private static String properties() {
        try {
            Class<?> c = Class.forName("com.sony.scalar.sysutil.ScalarProperties");
            Method getString = c.getMethod("getString", String.class, String.class);
            StringBuilder sb = new StringBuilder();
            for (Field f : c.getFields()) {
                String n = f.getName();
                if (!Modifier.isStatic(f.getModifiers()) || f.getType() != String.class || !n.startsWith("PROP_"))
                    continue;
                if (!(n.contains("BATT") || n.contains("POWER") || n.contains("USB") || n.contains("CHARG")
                        || n.contains("SUPPLY") || n.contains("_AC_")))
                    continue;
                String key = (String) f.get(null);
                sb.append(sb.length() > 0 ? "; " : "").append(key).append('=').append(getString.invoke(null, key, "?"));
            }
            return sb.length() == 0 ? "none about power" : sb.toString();
        } catch (Throwable e) {
            return "not available (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static String methods(Class<?> c) {
        StringBuilder sb = new StringBuilder();
        for (Method m : c.getDeclaredMethods())
            if (Modifier.isPublic(m.getModifiers()))
                sb.append(sb.length() > 0 ? ", " : "").append(m.getName()).append('/').append(m.getParameterTypes().length);
        return sb.toString();
    }

    private static int countNonZero(byte[] b) {
        int n = 0;
        for (byte x : b)
            if (x != 0)
                n++;
        return n;
    }

    private static String hex(byte[] b) {
        if (b == null)
            return "null";
        StringBuilder sb = new StringBuilder(b.length + " bytes:");
        for (int i = 0; i < b.length; i++)
            if (b[i] != 0)
                sb.append(" [").append(i).append("]=").append(b[i] & 0xff);
        return sb.toString();
    }
}
