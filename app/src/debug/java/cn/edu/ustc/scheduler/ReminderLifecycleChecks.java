package cn.edu.ustc.scheduler;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.UUID;

/** Debug-only checks using owned synthetic tasks, real alarms and notification content intents. */
@SuppressWarnings("deprecation")
public final class ReminderLifecycleChecks {
    private ReminderLifecycleChecks() { }

    public static String run(Instrumentation instrumentation) throws Exception {
        return new CheckRun(instrumentation).execute();
    }

    private interface Condition { boolean ready() throws Exception; }
    private interface NodeMatch { boolean matches(AccessibilityNodeInfo node); }
    private static final class CheckFailure extends Exception {
        private static final long serialVersionUID = 1L;
        CheckFailure(String message) { super(message); }
    }

    private static final class CheckRun {
        final Instrumentation instrumentation;
        final Context context;
        final NotificationManager notifications;
        final StringBuilder report = new StringBuilder();
        final Task task = new Task();
        UiAutomation automation;
        TaskStore store;
        int oldFlags;
        boolean flagsChanged;
        boolean dailyTouched;
        StatusBarNotification previousMorning;
        StatusBarNotification previousEvening;
        String step = "初始化";

        CheckRun(Instrumentation instrumentation) {
            this.instrumentation = instrumentation;
            context = instrumentation.getTargetContext();
            notifications = context.getSystemService(NotificationManager.class);
            task.title = "提醒生命周期测试" + UUID.randomUUID();
            task.source = "自动测试";
            task.originalText = task.title;
        }

        String execute() throws Exception {
            Exception failure = null;
            try {
                if (!ReminderReceiver.canNotify(context)) throw new CheckFailure("需要预先允许应用通知");
                if (!ReminderScheduler.hasExactAlarmAccess(context)) throw new CheckFailure("短时到期检查需要精确闹钟权限");
                store = new TaskStore(context);
                automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
                AccessibilityServiceInfo info = automation.getServiceInfo();
                if (info == null) throw new CheckFailure("UiAutomation 无障碍连接不可用");
                oldFlags = info.flags;
                info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                automation.setServiceInfo(info);
                flagsChanged = true;
                completionFlow();
                dailyFlow();
            } catch (Exception error) {
                String reason = error instanceof CheckFailure ? error.getMessage() : error.getClass().getSimpleName();
                failure = new Exception("提醒生命周期检查失败 [" + step + "]：" + reason);
            } finally {
                try {
                    if (store != null) {
                        Task saved = store.get(task.id);
                        if (saved != null && "自动测试".equals(saved.source) && task.title.equals(saved.title)) {
                            store.delete(task.id,false);
                        }
                    }
                    if (dailyTouched) {
                        restoreDaily("daily:morning", previousMorning);
                        restoreDaily("daily:evening", previousEvening);
                    }
                } catch (RuntimeException error) {
                    if (failure == null) failure = new Exception("提醒生命周期检查清理失败：" + error.getClass().getSimpleName());
                } finally {
                    if (store != null) store.close();
                    if (automation != null && flagsChanged) {
                        try {
                            AccessibilityServiceInfo info = automation.getServiceInfo();
                            if (info != null) { info.flags = oldFlags; automation.setServiceInfo(info); }
                        } catch (RuntimeException ignored) { /* Instrumentation may already be disconnecting. */ }
                    }
                }
            }
            if (failure != null) throw failure;
            report.append("NOT TESTED: 系统通知从禁止重新授权后的恢复路径；本检查不会修改系统权限\n");
            report.append("PASS: 提醒生命周期合成检查完成，已清理本轮任务并恢复原有早晚通知\n");
            return report.toString();
        }

        void completionFlow() throws Exception {
            step = "建立本轮真实通知";
            task.dueAt = System.currentTimeMillis() + 30000;
            store.save(task);
            String marker = "reminded_due_" + task.id;
            context.sendBroadcast(new Intent(context, ReminderReceiver.class)
                    .setAction(ReminderScheduler.ACTION_TASK)
                    .putExtra("task_id", task.id).putExtra("due_at", task.dueAt));
            await("合成首条通知及已提醒标记", 12000, () -> ownNotification("task:" + task.id, 1) != null
                    && ReminderScheduler.settings(context).getLong(marker, 0) == task.dueAt);

            step = "保持正常已提醒去重";
            store.rescheduleReminder(task.id);
            if (ReminderScheduler.settings(context).getLong(marker, 0) != task.dueAt) {
                throw new CheckFailure("普通重排错误地清除了已提醒标记");
            }
            step = "完成任务取消通知";
            store.setCompleted(task.id, true);
            await("完成后通知取消与标记清除", 8000, () -> ownNotification("task:" + task.id, 1) == null
                    && ReminderScheduler.settings(context).getLong(marker, 0) == 0);
            if (task.dueAt - System.currentTimeMillis() < 3000) throw new CheckFailure("设备响应过慢，恢复时距离截止不足 3 秒");

            step = "恢复任务后等待真实到期闹钟";
            store.setCompleted(task.id, false);
            Task restored = store.get(task.id);
            if (restored == null || restored.completed || restored.dueAt != task.dueAt) {
                throw new CheckFailure("恢复后的任务或原截止时间不一致");
            }
            await("恢复后由 AlarmManager 触发的真实到期提醒", 45000,
                    () -> ownNotification("task:" + task.id, 1) != null
                            && ReminderScheduler.settings(context).getLong(marker, 0) == task.dueAt);
            if (System.currentTimeMillis() < task.dueAt) throw new CheckFailure("恢复提醒在本轮截止时刻之前意外触发");
            report.append("PASS: 合成首条通知 → 保留正常去重 → 完成取消通知并清标记 → 同截止恢复后真实 AlarmManager 提醒\n");
        }

        void dailyFlow() throws Exception {
            step = "生成早晚两条真实计划通知";
            previousMorning = ownNotification("daily:morning", 2);
            previousEvening = ownNotification("daily:evening", 2);
            dailyTouched = true;
            // Removing only these two app-owned notices prevents a stale original from satisfying the check.
            notifications.cancel("daily:morning", 2);
            notifications.cancel("daily:evening", 2);
            await("本轮计划通知初始状态", 8000, () -> ownNotification("daily:morning", 2) == null
                    && ownNotification("daily:evening", 2) == null);
            context.sendBroadcast(new Intent(context, ReminderReceiver.class).setAction(ReminderScheduler.ACTION_MORNING));
            context.sendBroadcast(new Intent(context, ReminderReceiver.class).setAction(ReminderScheduler.ACTION_EVENING));
            await("早晚计划通知", 12000, () -> ownNotification("daily:morning", 2) != null
                    && ownNotification("daily:evening", 2) != null);
            StatusBarNotification morning = ownNotification("daily:morning", 2);
            StatusBarNotification evening = ownNotification("daily:evening", 2);
            if (morning == null || evening == null || morning.getNotification().contentIntent == null
                    || evening.getNotification().contentIntent == null
                    || morning.getNotification().contentIntent.equals(evening.getNotification().contentIntent)) {
                throw new CheckFailure("早晚计划没有各自独立的可点击 PendingIntent");
            }
            context.startActivity(new Intent(context, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            step = "在其他页打开早间通知的实际 PendingIntent";
            tap(node -> "设置".contentEquals(chars(node.getContentDescription())), "设置页签");
            awaitNode(node -> "账号".contentEquals(chars(node.getText())), "设置页面");
            morning.getNotification().contentIntent.send();
            awaitNode(node -> "今日任务与优先级".contentEquals(chars(node.getText())), "早间计划对话框");
            dismissPlan("今日任务与优先级");

            step = "在其他页打开晚间通知的实际 PendingIntent";
            tap(node -> "设置".contentEquals(chars(node.getContentDescription())), "设置页签");
            awaitNode(node -> "账号".contentEquals(chars(node.getText())), "设置页面");
            evening.getNotification().contentIntent.send();
            awaitNode(node -> "完成复盘与明日计划".contentEquals(chars(node.getText())), "晚间复盘对话框");
            dismissPlan("完成复盘与明日计划");
            report.append("PASS: 早晚通知具有不同 PendingIntent，从设置页实际打开后分别显示正确计划对话框\n");
        }

        void dismissPlan(String title) throws Exception {
            // The plan is a Compose sheet (TaskDialogs); its own window is the active one while it shows.
            tap(node -> "知道了".contentEquals(chars(node.getText())), "计划确认按钮");
            await("计划对话框关闭", 8000, () -> !nodeExists(node -> title.contentEquals(chars(node.getText()))));
        }

        StatusBarNotification ownNotification(String tag, int id) {
            for (StatusBarNotification notification : notifications.getActiveNotifications()) {
                if (context.getPackageName().equals(notification.getPackageName())
                        && tag.equals(notification.getTag()) && notification.getId() == id) return notification;
            }
            return null;
        }

        void restoreDaily(String tag, StatusBarNotification original) {
            if (original == null) notifications.cancel(tag, 2);
            else notifications.notify(tag, original.getId(), original.getNotification());
        }

        void await(String label, long timeout, Condition condition) throws Exception {
            long deadline = SystemClock.uptimeMillis() + timeout;
            do {
                if (condition.ready()) return;
                SystemClock.sleep(120);
            } while (SystemClock.uptimeMillis() < deadline);
            throw new CheckFailure("等待超时：" + label);
        }

        void awaitNode(NodeMatch match, String label) throws Exception {
            await(label, 12000, () -> nodeExists(match));
        }

        boolean nodeExists(NodeMatch match) {
            AccessibilityNodeInfo node = find(match);
            if (node == null) return false;
            node.recycle();
            return true;
        }

        void tap(NodeMatch match, String label) throws Exception {
            await(label, 12000, () -> {
                AccessibilityNodeInfo node = find(match);
                for (int n = 0; node != null && n < 12; n++) {
                    if (node.isClickable() && node.isEnabled()) {
                        try { return node.performAction(AccessibilityNodeInfo.ACTION_CLICK); }
                        finally { node.recycle(); }
                    }
                    AccessibilityNodeInfo parent = node.getParent();
                    node.recycle();
                    node = parent;
                }
                if (node != null) node.recycle();
                return false;
            });
        }

        AccessibilityNodeInfo find(NodeMatch match) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root == null) return null;
            try { return find(root, match, new int[]{800}); }
            finally { root.recycle(); }
        }

        AccessibilityNodeInfo find(AccessibilityNodeInfo node, NodeMatch match, int[] budget) {
            if (budget[0]-- <= 0) return null;
            if (context.getPackageName().contentEquals(chars(node.getPackageName()))
                    && node.isVisibleToUser() && match.matches(node)) return AccessibilityNodeInfo.obtain(node);
            for (int n = 0; n < node.getChildCount() && budget[0] > 0; n++) {
                AccessibilityNodeInfo child = node.getChild(n);
                if (child == null) continue;
                try {
                    AccessibilityNodeInfo found = find(child, match, budget);
                    if (found != null) return found;
                } finally { child.recycle(); }
            }
            return null;
        }

        String chars(CharSequence text) { return text == null ? "" : text.toString(); }
    }
}
