package cn.edu.ustc.scheduler.fixture;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.KeyguardManager;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Synthetic fixture only. Refuses secure, sleeping, locked, or unrelated foreground devices. */
public final class ScreenLifecycleChecks extends Instrumentation {
    private static final String APP = "cn.edu.ustc.scheduler";
    private static final String FIXTURE = "cn.edu.ustc.scheduler.fixture";
    private UiAutomation automation;
    private PowerManager power;
    private KeyguardManager keyguard;
    private FixtureActivity fixture;
    private boolean screenTouched;
    private boolean dismissalRequested;
    private int checks;

    @Override public void onCreate(Bundle arguments) { start(); }

    @Override public void onStart() {
        StringBuilder passed = new StringBuilder();
        String failure = null;
        try {
            power = (PowerManager) getTargetContext().getSystemService(Context.POWER_SERVICE);
            keyguard = (KeyguardManager) getTargetContext().getSystemService(Context.KEYGUARD_SERVICE);
            // These guards precede launching any Activity or changing the screen state.
            requireInsecure();
            check(power != null && power.isInteractive(), "refused: device must start interactive");
            check(!keyguard.isKeyguardLocked(), "refused: device must start unlocked");
            automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            AccessibilityServiceInfo info = automation.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            automation.setServiceInfo(info);
            check(applicationVisible(APP), "refused: scheduler must be the original foreground app");
            passed.append("PASS: isDeviceSecure=false、isKeyguardSecure=false，初始亮屏且未锁定，主应用前台\n");

            fixture = (FixtureActivity) startActivitySync(new Intent(getTargetContext(), FixtureActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            runOnMainSync(() -> fixture.prepareOverlayCheck());
            waitUntil("fixture foreground", () -> applicationVisible(FIXTURE), 5000);
            waitUntil("fixture accessibility overlay present", this::accessibilityOverlayPresent, 7000);
            waitUntil("WindowManager owns an actual accessibility overlay", () -> overlayWindowCount() > 0, 5000);
            passed.append("PASS: 合成fixture浮层同时存在于无障碍窗口与WindowManager\n");

            // Recheck immediately before the only sleep action. Never lock a secure device.
            requireInsecure();
            screenTouched = true;
            shell("input keyevent 223");
            waitUntil("real screen off (isInteractive=false)", () -> !power.isInteractive(), 5000);
            waitUntil("WindowManager overlay removed while screen is off", () -> overlayWindowCount() == 0, 6000);
            check(!power.isInteractive(), "screen remains off after overlay removal");
            passed.append("PASS: 实际关屏isInteractive=false，WindowManager中本应用浮层窗口已移除\n");

            wakeAndDismissInsecure();
            waitUntil("fixture returns after insecure keyguard dismissal", () -> applicationVisible(FIXTURE), 5000);
            waitUntil("fixture overlay restored after wake", this::accessibilityOverlayPresent, 7000);
            waitUntil("restored overlay exists in WindowManager", () -> overlayWindowCount() > 0, 5000);
            passed.append(dismissalRequested
                    ? "PASS: 唤醒后经系统requestDismissKeyguard恢复未锁定状态，合成fixture浮层重新出现\n"
                    : "PASS: 唤醒时系统已未锁定，无需dismiss；合成fixture浮层重新出现（未验证dismiss回调）\n");
        } catch (Throwable error) {
            failure = safeFailure(error);
        } finally {
            // Only restore state if this test entered its fixture; refusal paths make no screen/app change.
            if (fixture != null) {
                try {
                    if (screenTouched) wakeAndDismissInsecure();
                } catch (Throwable error) {
                    if (failure == null) failure = "screen restoration: " + safeFailure(error);
                }
                try {
                    runOnMainSync(() -> {
                        if (!fixture.isDestroyed()) { fixture.clearOverlayCheck(); fixture.finish(); }
                    });
                    showScheduler();
                    waitUntil("original scheduler foreground restored", () -> applicationVisible(APP), 5000);
                    waitUntil("overlay absent after fixture cleanup", () -> overlayWindowCount() == 0, 5000);
                    passed.append("PASS: 清理合成页面，恢复原亮屏主应用，浮层已清理\n");
                } catch (Throwable error) {
                    if (failure == null) failure = "fixture restoration: " + safeFailure(error);
                }
            }
        }
        Bundle result = new Bundle();
        result.putInt("assertions", checks);
        result.putString("stream", passed + (failure == null
                ? "PASS: ScreenLifecycleChecks " + checks + " assertions；仅无安全锁关屏/唤醒，不证明安全锁、重启或真实QQ/微信\n"
                : "FAIL: ScreenLifecycleChecks " + failure + "\n"));
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void requireInsecure() {
        check(keyguard != null && !keyguard.isDeviceSecure() && !keyguard.isKeyguardSecure(),
                "refused: secure keyguard; no sleep or dismissal allowed");
    }

    private void wakeAndDismissInsecure() throws Exception {
        // Waking is allowed for restoration; no credentials, trust state, or lock settings are changed.
        if (!power.isInteractive()) shell("input keyevent 224");
        waitUntil("screen interactive after wake", power::isInteractive, 5000);
        requireInsecure();
        if (keyguard.isKeyguardLocked()) {
            dismissalRequested = true;
            AtomicReference<String> dismissal = new AtomicReference<>("");
            runOnMainSync(() -> keyguard.requestDismissKeyguard(fixture, new KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() { dismissal.set("success"); }
                @Override public void onDismissCancelled() { dismissal.set("cancelled"); }
                @Override public void onDismissError() { dismissal.set("error"); }
            }));
            waitUntil("system insecure dismiss callback", () -> !dismissal.get().isEmpty(), 6000);
            check("success".equals(dismissal.get()), "system insecure dismiss succeeded");
        }
        waitUntil("keyguard unlocked after wake", () -> !keyguard.isKeyguardLocked(), 5000);
    }

    private void showScheduler() {
        getTargetContext().startActivity(new Intent().setClassName(APP, APP + ".MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private boolean applicationVisible(String expected) {
        List<AccessibilityWindowInfo> windows = automation.getWindows();
        try {
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || (!window.isActive() && !window.isFocused())) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try { if (expected.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return true; }
                finally { root.recycle(); }
            }
            return false;
        } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
    }

    private boolean accessibilityOverlayPresent() {
        List<AccessibilityWindowInfo> windows = automation.getWindows();
        try {
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                // No conversation or other application's node text is requested.
                try { if (APP.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return true; }
                finally { root.recycle(); }
            }
            return false;
        } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
    }

    private int overlayWindowCount() throws Exception {
        int count = 0;
        // getWindows() alone is insufficient while off: invisibility does not prove removeView ran.
        // Keep metadata only in memory; never print the dump or any window titles.
        String dump = shell("dumpsys window windows");
        if (!dump.contains("WINDOW MANAGER WINDOWS") || !dump.contains("  Window #"))
            throw new AssertionError("WindowManager metadata unavailable; absence is not a pass");
        for (String block : dump.split("(?m)(?=  Window #\\d+ Window\\{)")) {
            String header = block.split("\\n", 2)[0];
            if (header.matches(".*\\bu\\d+ cn\\.edu\\.ustc\\.scheduler\\}:.*")
                    && block.contains("ty=ACCESSIBILITY_OVERLAY")) count++;
        }
        return count;
    }

    private String shell(String command) throws Exception {
        ParcelFileDescriptor descriptor = automation.executeShellCommand(command);
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) >= 0;) {
                if (bytes.size() + n > 1024 * 1024) throw new AssertionError("bounded window metadata exceeded");
                bytes.write(buffer, 0, n);
            }
            return bytes.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void waitUntil(String label, Condition condition, long timeout) throws Exception {
        long end = SystemClock.uptimeMillis() + timeout;
        do {
            if (condition.accept()) { checks++; return; }
            SystemClock.sleep(200);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError(label + " timed out");
    }

    private void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }

    private static String safeFailure(Throwable error) {
        return error instanceof AssertionError ? error.getMessage() : error.getClass().getSimpleName();
    }
    private interface Condition { boolean accept() throws Exception; }
}
