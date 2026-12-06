package com.github.akabilih.ncupload.app;

import java.lang.reflect.Method;

/**
 * config.json device.panelOff (default on): switches the camera's display output off during a long upload with
 * Sony's {@code com.sony.scalar.hardware.avio.DisplayManager} ({@code switchDisplayOutputTo("DEVICE_ID_NONE")}, as
 * PMCADemo's DisplayActivity and the TimeLapse app do) and back to the device that was active. Not yet verified on
 * the RX100 V; if the switch fails the app only dims the screen. Reached by reflection, so the app needs no Sony stubs and does nothing on other devices.
 */
final class SonyDisplay {
    private Object manager;
    private String previous;

    /** @return true if the output was switched off */
    synchronized boolean off() {
        try {
            if (manager == null)
                manager = Class.forName("com.sony.scalar.hardware.avio.DisplayManager").newInstance();
            Class<?> c = manager.getClass();
            previous = (String) c.getMethod("getActiveDevice").invoke(manager);
            String none = (String) c.getField("DEVICE_ID_NONE").get(null);
            if (none.equals(previous))
                return false;
            c.getMethod("switchDisplayOutputTo", String.class).invoke(manager, none);
            Logger.info("Display: output " + previous + " -> " + none);
            return true;
        } catch (Throwable e) {
            Logger.info("Display: cannot switch off (" + e.getClass().getSimpleName() + ")");
            release();
            return false;
        }
    }

    synchronized void on() {
        if (manager == null || previous == null)
            return;
        try {
            manager.getClass().getMethod("switchDisplayOutputTo", String.class).invoke(manager, previous);
            Logger.info("Display: output back to " + previous);
        } catch (Throwable e) {
            Logger.error("Display: cannot switch back (" + e.getClass().getSimpleName() + ")");
        }
        previous = null;
    }

    synchronized void release() {
        if (manager == null)
            return;
        try {
            Method finish = manager.getClass().getMethod("finish");
            finish.invoke(manager);
        } catch (Throwable ignored) {
        }
        manager = null;
    }
}
