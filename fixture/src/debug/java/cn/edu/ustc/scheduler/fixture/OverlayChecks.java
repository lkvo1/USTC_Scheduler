package cn.edu.ustc.scheduler.fixture;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Runs in the fixture process, preserving the scheduler's independently bound service. */
public final class OverlayChecks extends Instrumentation {
    private static final String APP = "cn.edu.ustc.scheduler";
    private static final String FIXTURE = "cn.edu.ustc.scheduler.fixture";
    private static final String CLIP_SEED = "FIXTURE_OVERLAY_CLIPBOARD_TEST_ONLY";
    private static final String REPLY_MARKER = "回复参考（请按实际情况修改）\n";
    private UiAutomation automation;
    private FixtureActivity fixture;
    private ClipboardManager clipboard;
    private ClipData originalClipboard;
    private String copiedReply = "";
    private boolean clipboardSeeded;
    private boolean clipboardSnapshotTaken;
    private FixtureStructure fixtureStructure;
    private int checks;

    @Override public void onCreate(Bundle arguments) { start(); }

    @Override public void onStart() {
        String failure = null;
        StringBuilder passed = new StringBuilder();
        try {
            automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            AccessibilityServiceInfo info = automation.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            automation.setServiceInfo(info);
            clipboard = (ClipboardManager) getTargetContext().getSystemService(Context.CLIPBOARD_SERVICE);
            fixture = (FixtureActivity) startActivitySync(new Intent(getTargetContext(), FixtureActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            runOnMainSync(() -> fixture.prepareOverlayCheck());
            waitUntil("fixture foreground", () -> applicationVisible(FIXTURE), 5000);
            waitUntil("deep synthetic message, editable and password nodes are exposed", this::fixtureControlsExposed, 5000);
            check(fixtureStructure.messageDepth >= 24 && fixtureStructure.messageDepth <= 32,
                    "visible message has actual accessibility depth 24..32");
            check(fixtureStructure.draftDepth >= 24 && fixtureStructure.draftDepth <= 32,
                    "editable draft has actual accessibility depth 24..32");
            check(fixtureStructure.passwordDepth >= 24 && fixtureStructure.passwordDepth <= 32,
                    "password-marked node has actual accessibility depth 24..32");
            check(!fixtureStructure.messageImportant, "visible message is explicitly not important for accessibility");
            check(fixtureStructure.editableChildDepth >= 24 && fixtureStructure.editableChildDepth <= 32
                    && fixtureStructure.editableChildHasEditableAncestor,
                    "non-editable draft descendant is exposed inside a deep editable container");
            check(!fixtureStructure.truncated && fixtureStructure.nodes <= 220 && fixtureStructure.maxChildren <= 50,
                    "deep fixture fits the service node and child budgets");
            passed.append("PASS: 实际无障碍树深度 message=").append(fixtureStructure.messageDepth)
                    .append("、draft=").append(fixtureStructure.draftDepth)
                    .append("、password=").append(fixtureStructure.passwordDepth)
                    .append("、editable_child=").append(fixtureStructure.editableChildDepth)
                    .append("；正文important=false，均超过旧上限20，节点数=").append(fixtureStructure.nodes).append('\n');
            // Service heartbeat is 1.5 seconds; let its current excerpt catch up before opening.
            SystemClock.sleep(2100);
            Overlay state = waitOverlay("collapsed local entry", value -> value.hasBadge() && !value.expanded, 7000);
            tap(state.badge);
            state = waitOverlay("expanded card for alpha excerpt", value -> value.expanded
                    && value.analysis.contains("本地规则参考") && value.text.contains(FixtureActivity.MESSAGE_ALPHA), 5000);
            check(state.analysis.contains("非 AI"), "local analysis is explicitly labeled");
            check(!state.text.contains(FixtureActivity.DRAFT_SENTINEL), "editable draft excluded from card");
            check(!state.text.contains(FixtureActivity.PASSWORD_SENTINEL), "password-marked node excluded from card");
            check(!state.text.contains(FixtureActivity.EDITABLE_CHILD_SENTINEL), "non-editable text within editable subtree excluded from card");
            passed.append("PASS: fixture入口与展开、本地标注、深层非重要正文读取、草稿子树及password节点排除\n");

            final String frozenAnalysis = state.analysis;
            runOnMainSync(() -> fixture.showSecondMessage());
            SystemClock.sleep(2300);
            state = readOverlay();
            check(state.expanded && state.text.contains(FixtureActivity.MESSAGE_ALPHA)
                    && !state.text.contains(FixtureActivity.MESSAGE_BETA), "open card keeps original excerpt after visible chat changes");
            check(frozenAnalysis.equals(state.analysis), "open card keeps original local analysis");
            passed.append("PASS: 合成消息变化后，已展开卡片的片段与分析固定\n");

            int replyStart = state.analysis.indexOf(REPLY_MARKER);
            check(replyStart >= 0, "reply section exists");
            copiedReply = state.analysis.substring(replyStart + REPLY_MARKER.length()).trim();
            check(!copiedReply.isEmpty(), "reply reference is nonempty");
            runOnMainSync(() -> {
                // Preserve opaque ClipData in memory only; do not inspect, coerce, or log its items.
                originalClipboard = clipboard.getPrimaryClip();
                clipboardSnapshotTaken = true;
                clipboardSeeded = true;
                clipboard.setPrimaryClip(ClipData.newPlainText("fixture test", CLIP_SEED));
            });
            tap(state.copy);
            waitUntil("copy action writes displayed reply", () -> copiedReply.equals(readClipboardText()), 4000);
            check(readOverlay().expanded, "copy leaves the card expanded");
            passed.append("PASS: 复制结果等于卡片回复参考，复制后卡片仍展开\n");

            tap(readOverlay().close);
            state = waitOverlay("collapse returns to entry", value -> value.hasBadge() && !value.expanded, 4000);
            tap(state.badge);
            state = waitOverlay("reopened card uses beta excerpt", value -> value.expanded
                    && value.text.contains(FixtureActivity.MESSAGE_BETA) && !value.text.contains(FixtureActivity.MESSAGE_ALPHA), 5000);
            tap(state.close);
            state = waitOverlay("entry before drag", value -> value.hasBadge() && !value.expanded, 4000);
            Rect before = new Rect(state.badge);
            drag(before);
            state = waitOverlay("drag moves entry without closing", value -> value.hasBadge() && !value.expanded
                    && distance(before, value.badge) > 24, 4000);
            SystemClock.sleep(900);
            state = readOverlay();
            check(state.hasBadge() && !state.expanded && distance(before, state.badge) > 24,
                    "650ms drag does not become long-press disable");
            tap(state.badge);
            state = waitOverlay("entry is still clickable after drag", value -> value.expanded, 4000);
            tap(state.close);
            passed.append("PASS: 收起、重开更新片段、650ms拖动不误关闭、拖动后仍可展开\n");

            showScheduler();
            waitUntil("scheduler foreground", () -> applicationVisible(APP), 5000);
            waitUntil("overlay clears after leaving fixture", () -> !readOverlay().present, 5000);
            SystemClock.sleep(1000);
            check(!readOverlay().present, "overlay remains absent outside fixture");
            passed.append("PASS: 离开fixture进入主应用后浮层清理\n");
        } catch (Throwable error) {
            failure = safeFailure(error);
        } finally {
            try { restoreClipboard(); }
            catch (Throwable cleanupError) {
                if (failure == null) failure = "clipboard restoration could not finish: " + cleanupError.getClass().getSimpleName();
            }
            try {
                if (fixture != null) runOnMainSync(() -> {
                    if (!fixture.isDestroyed()) { fixture.clearOverlayCheck(); fixture.finish(); }
                });
            } catch (Throwable cleanupError) {
                if (failure == null) failure = "fixture cleanup could not finish: " + cleanupError.getClass().getSimpleName();
            }
            try { showScheduler(); }
            catch (Throwable cleanupError) {
                if (failure == null) failure = "return to scheduler could not finish: " + cleanupError.getClass().getSimpleName();
            }
        }
        Bundle result = new Bundle();
        result.putInt("assertions", checks);
        result.putString("stream", passed + (failure == null
                ? "PASS: OverlayChecks " + checks + " assertions；仅合成fixture，本轮未验证真实QQ/微信、锁屏、重启或云模型\n"
                : "FAIL: OverlayChecks " + failure + "\n"));
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void showScheduler() {
        getTargetContext().startActivity(new Intent().setClassName(APP, APP + ".MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private String readClipboardText() {
        if (clipboard == null || !clipboardSeeded) return "";
        AtomicReference<String> value = new AtomicReference<>("");
        runOnMainSync(() -> {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null)
                value.set(clip.getItemAt(0).getText().toString());
        });
        return value.get();
    }

    private void restoreClipboard() {
        if (!clipboardSnapshotTaken || clipboard == null) return;
        runOnMainSync(() -> {
            if (originalClipboard != null) clipboard.setPrimaryClip(originalClipboard);
            else if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip();
            else clipboard.setPrimaryClip(ClipData.newPlainText("fixture test cleared", ""));
        });
        originalClipboard = null;
        clipboardSnapshotTaken = false;
        clipboardSeeded = false;
    }

    private boolean applicationVisible(String expectedPackage) {
        List<AccessibilityWindowInfo> windows = automation.getWindows();
        try {
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || (!window.isActive() && !window.isFocused())) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try { if (expectedPackage.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return true; }
                finally { root.recycle(); }
            }
            return false;
        } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
    }

    private boolean fixtureControlsExposed() {
        FixtureStructure found = new FixtureStructure();
        for (AccessibilityWindowInfo window : automation.getWindows()) {
            try {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    if (FIXTURE.contentEquals(root.getPackageName() == null ? "" : root.getPackageName()))
                        inspectFixture(root, found, 0, false);
                } finally { root.recycle(); }
            } finally { window.recycle(); }
        }
        fixtureStructure = found;
        return found.messageDepth >= 0 && found.draftDepth >= 0 && found.passwordDepth >= 0 && found.editableChildDepth >= 0;
    }

    private void inspectFixture(AccessibilityNodeInfo node, FixtureStructure found, int depth, boolean hasEditableAncestor) {
        if (depth > 40 || found.nodes >= 220) { found.truncated = true; return; }
        found.nodes++;
        if (node.isVisibleToUser()) {
            String text = node.getText() == null ? "" : node.getText().toString();
            if (!node.isEditable() && !node.isPassword() && text.equals(FixtureActivity.MESSAGE_ALPHA)) {
                found.messageDepth = depth;
                found.messageImportant = node.isImportantForAccessibility();
            }
            if (node.isEditable() && text.equals(FixtureActivity.DRAFT_SENTINEL)) found.draftDepth = depth;
            if (node.isPassword() && !node.isEditable() && text.equals(FixtureActivity.PASSWORD_SENTINEL)) found.passwordDepth = depth;
            if (!node.isEditable() && !node.isPassword() && text.equals(FixtureActivity.EDITABLE_CHILD_SENTINEL)) {
                found.editableChildDepth = depth;
                found.editableChildHasEditableAncestor = hasEditableAncestor;
            }
        }
        int childCount = node.getChildCount();
        found.maxChildren = Math.max(found.maxChildren, childCount);
        if (childCount > 50) found.truncated = true;
        for (int i = 0; i < Math.min(childCount, 50); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { inspectFixture(child, found, depth + 1, hasEditableAncestor || node.isEditable()); }
            finally { child.recycle(); }
        }
    }

    private Overlay readOverlay() {
        Overlay value = new Overlay();
        for (AccessibilityWindowInfo window : automation.getWindows()) {
            try {
                if (window.getType() != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    if (!APP.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) continue;
                    value.present = true;
                    collectOverlay(root, value, new int[]{0}, 0);
                } finally { root.recycle(); }
            } finally { window.recycle(); }
        }
        return value;
    }

    private void collectOverlay(AccessibilityNodeInfo node, Overlay value, int[] count, int depth) {
        if (depth > 20 || count[0]++ > 220) return;
        String text = node.getText() == null ? "" : node.getText().toString();
        String description = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
        if (!text.isEmpty()) value.text += text + "\n";
        if (text.startsWith("本地规则参考")) value.analysis = text;
        if (text.equals("蜗壳 · 沟通参考")) value.expanded = true;
        if (node.isVisibleToUser()) {
            if (description.startsWith("蜗壳聊天辅助：")) node.getBoundsInScreen(value.badge);
            if (text.equals("收起")) node.getBoundsInScreen(value.close);
            if (text.equals("复制回复参考")) node.getBoundsInScreen(value.copy);
        }
        for (int i = 0; i < Math.min(node.getChildCount(), 40); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { collectOverlay(child, value, count, depth + 1); }
            finally { child.recycle(); }
        }
    }

    private void tap(Rect bounds) {
        check(bounds != null && !bounds.isEmpty(), "target control is visible");
        long now = SystemClock.uptimeMillis();
        inject(now, now, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY());
        SystemClock.sleep(60);
        inject(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY());
    }

    private void drag(Rect bounds) {
        int width = getTargetContext().getResources().getDisplayMetrics().widthPixels;
        int height = getTargetContext().getResources().getDisplayMetrics().heightPixels;
        float startX = bounds.exactCenterX(), startY = bounds.exactCenterY();
        float endX = startX > width / 2f ? Math.max(70, startX - width / 4f) : Math.min(width - 70, startX + width / 4f);
        float endY = Math.min(height - 120, Math.max(120, startY + height / 8f));
        long start = SystemClock.uptimeMillis();
        inject(start, start, MotionEvent.ACTION_DOWN, startX, startY);
        for (int step = 1; step <= 20; step++) {
            long due = start + 650L * step / 20;
            SystemClock.sleep(Math.max(0, due - SystemClock.uptimeMillis()));
            float fraction = step / 20f;
            inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                    startX + (endX - startX) * fraction, startY + (endY - startY) * fraction);
        }
        inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, endX, endY);
    }

    private void inject(long down, long when, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, when, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { check(automation.injectInputEvent(event, true), "synthetic pointer injection accepted"); }
        finally { event.recycle(); }
    }

    private Overlay waitOverlay(String label, OverlayCondition condition, long timeout) {
        long end = SystemClock.uptimeMillis() + timeout;
        do {
            Overlay value = readOverlay();
            if (condition.accept(value)) { checks++; return value; }
            SystemClock.sleep(200);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("OverlayChecks: " + label + " timed out");
    }
    private void waitUntil(String label, Condition condition, long timeout) {
        long end = SystemClock.uptimeMillis() + timeout;
        do {
            if (condition.accept()) { checks++; return; }
            SystemClock.sleep(200);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("OverlayChecks: " + label + " timed out");
    }
    private static int distance(Rect first, Rect second) {
        return Math.abs(first.centerX() - second.centerX()) + Math.abs(first.centerY() - second.centerY());
    }
    private void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError("OverlayChecks: " + label);
    }
    private static String safeFailure(Throwable error) {
        String message = error.getMessage();
        return error instanceof AssertionError && message != null && message.startsWith("OverlayChecks:")
                ? message.substring("OverlayChecks:".length()).trim() : error.getClass().getSimpleName();
    }
    private interface Condition { boolean accept(); }
    private interface OverlayCondition { boolean accept(Overlay overlay); }
    private static final class FixtureStructure {
        int messageDepth = -1;
        int draftDepth = -1;
        int passwordDepth = -1;
        int editableChildDepth = -1;
        boolean messageImportant;
        boolean editableChildHasEditableAncestor;
        int nodes;
        int maxChildren;
        boolean truncated;
    }
    private static final class Overlay {
        boolean present;
        boolean expanded;
        String text = "";
        String analysis = "";
        final Rect badge = new Rect();
        final Rect close = new Rect();
        final Rect copy = new Rect();
        boolean hasBadge() { return present && !badge.isEmpty(); }
    }
}
