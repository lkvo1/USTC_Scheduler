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
        gate.manualStarted(true, false);
        expect(gate.delayMillis(100000) == -1, "manual request suppresses automatic duplicate");
        gate.textChanged(100000);
        expect(gate.delayMillis(103000) == 0, "new text after manual handling becomes eligible");
        oldCardInterruptsCurrentRequest();
        sameExcerptAndCompletedAttemptsStayHandled();
        System.out.println("LiveCloudThrottle: " + checks + " checks passed");
    }

    private static void oldCardInterruptsCurrentRequest() {
        LiveCloudThrottle gate = new LiveCloudThrottle();
        // The user keeps card A open while the visible chat changes to B.
        gate.textChanged(0);
        gate.started(3000);
        gate.textChanged(6000);
        expect(gate.delayMillis(9000) == 24000, "B waits for the interval after A");
        gate.started(33000); // B's automatic request is now in flight.
        gate.manualStarted(false, true); // Manual A cancels B, then completes at 35 seconds.
        expect(gate.delayMillis(35000) == 28000, "B resumes after manual A without resetting its rate limit");
        gate.manualStarted(false, false); // Repeating manual A before B restarts leaves B pending.
        expect(gate.delayMillis(62999) == 1, "another old-card request does not consume or delay pending B");
        expect(gate.delayMillis(63000) == 0, "unchanged B becomes eligible again after cancellation");
        gate.started(63000);
        expect(gate.delayMillis(100000) == -1, "resumed B does not automatically loop after success or failure");

        // A new visible excerpt during another manual interruption supersedes the pending one.
        gate.textChanged(101000);
        gate.started(104000);
        gate.manualStarted(false, true);
        gate.textChanged(133000);
        expect(gate.delayMillis(134000) == 2000, "new text during manual analysis still needs stability");
        expect(gate.delayMillis(136000) == 0, "latest excerpt replaces the interrupted one after stability");
    }

    private static void sameExcerptAndCompletedAttemptsStayHandled() {
        LiveCloudThrottle gate = new LiveCloudThrottle();
        gate.textChanged(0);
        gate.started(3000);
        gate.manualStarted(true, true);
        expect(gate.delayMillis(40000) == -1, "manual analysis of the same current excerpt suppresses its canceled auto attempt");
        gate.manualStarted(false, false);
        expect(gate.delayMillis(50000) == -1, "old-card analysis without an in-flight auto request does not rearm a handled excerpt");

        gate.textChanged(51000);
        gate.started(54000); // The request fails and is no longer in flight.
        gate.manualStarted(false, false);
        expect(gate.delayMillis(100000) == -1, "an unrelated manual request does not retry an already failed auto request");
    }
}
