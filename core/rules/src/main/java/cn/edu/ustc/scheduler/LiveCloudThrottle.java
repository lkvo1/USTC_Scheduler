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
    void manualStarted(boolean submitsCurrentExcerpt, boolean cancelsCurrentAutoRequest) {
        if (submitsCurrentExcerpt) handled = true;
        // A frozen older card must not consume the current excerpt's canceled automatic attempt.
        // Keep stableSince and lastStarted so resuming still obeys debounce and the 30-second limit.
        else if (cancelsCurrentAutoRequest) handled = false;
    }
    void clear() { handled = true; }
}
