package com.github.akabilih.ncupload.net;

/**
 * Monotonic milliseconds for measuring durations. Never use System.currentTimeMillis() for that: on the camera
 * the Android wall clock jumps (it starts wrong and gets corrected while the app runs).
 */
final class Clock {
    private Clock() {
    }

    static long ms() {
        return System.nanoTime() / 1000000L;
    }
}
