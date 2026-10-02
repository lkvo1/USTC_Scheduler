package cn.edu.ustc.scheduler;

/** Monotonic-clock scheduling policy. Contains no chat text or Android dependencies. */
final class LiveCloudThrottle {
    static final long STABLE_MILLIS = 3000;
    static final long MIN_INTERVAL_MILLIS = 30000;
    private long stableSince;
    private long lastStarted;
    private boolean hasStarted;
    private boolean handled = true;

    void textChanged(long now) { stableSince = now; handled = false; }
    long delayMillis(long now) {
        if (handled) return -1;
        long delay = Math.max(0, stableSince + STABLE_MILLIS - now);
        if (hasStarted) delay = Math.max(delay, lastStarted + MIN_INTERVAL_MILLIS - now);
        return delay;
    }
    void started(long now) { lastStarted = now; hasStarted = true; handled = true; }
    void handledManually() { handled = true; }
    void clear() { handled = true; }
}
