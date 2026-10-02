package cn.edu.ustc.scheduler;

public final class LiveCloudThrottleTest {
    private static int checks;
    private static void expect(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        LiveCloudThrottle gate = new LiveCloudThrottle();
        expect(gate.delayMillis(0) == -1, "empty initial state never schedules");
        gate.textChanged(100);
        expect(gate.delayMillis(100) == 3000, "new text requires three seconds stability");
        expect(gate.delayMillis(3099) == 1, "debounce is not early");
        gate.textChanged(2500);
        expect(gate.delayMillis(3100) == 2400, "changed text restarts debounce");
        expect(gate.delayMillis(5500) == 0, "stable text becomes ready");
        gate.started(5500);
        expect(gate.delayMillis(6000) == -1, "same excerpt is not repeatedly uploaded");
        gate.textChanged(7000);
        expect(gate.delayMillis(10000) == 25500, "new stable excerpt still respects 30 second interval");
        expect(gate.delayMillis(35500) == 0, "interval expires at thirty seconds");
        gate.clear();
        expect(gate.delayMillis(36000) == -1, "leaving the page stops scheduling");
        gate.textChanged(36000);
        expect(gate.delayMillis(36000) == 3000, "returning page waits for stability");
        gate.started(39000);
        gate.clear();
        gate.textChanged(40000);
        expect(gate.delayMillis(43000) == 26000, "leaving and returning cannot bypass rate limit");
        gate.handledManually();
        expect(gate.delayMillis(100000) == -1, "manual request suppresses automatic duplicate");
        gate.textChanged(100000);
        expect(gate.delayMillis(103000) == 0, "new text after manual handling becomes eligible");
        System.out.println("LiveCloudThrottle: " + checks + " checks passed");
    }
}
