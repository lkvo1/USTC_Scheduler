package cn.edu.ustc.scheduler;

import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import java.util.UUID;

/** Debug-only checks using owned synthetic tasks, real alarms and notification content intents. */
public final class ReminderLifecycleChecks {
    private ReminderLifecycleChecks() { }

    public static String run(Instrumentation instrumentation) throws Exception {
        return new CheckRun(instrumentation).execute();
    }

    private interface Condition { boolean ready() throws Exception; }
    private static final class CheckFailure extends Exception {
        private static final long serialVersionUID = 1L;
        CheckFailure(String message) { super(message); }
    }

    private static final class CheckRun {
        final Context context;
        final NotificationManager notifications;
        final StringBuilder report = new StringBuilder();
        final Task task = new Task();
        TaskStore store;
        String step = "初始化";

        CheckRun(Instrumentation instrumentation) {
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
                legacyPlanCleanup();
                completionFlow();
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
                } catch (RuntimeException error) {
                    if (failure == null) failure = new Exception("提醒生命周期检查清理失败：" + error.getClass().getSimpleName());
                } finally {
                    if (store != null) store.close();

                }
            }
            if (failure != null) throw failure;
            report.append("NOT TESTED: 系统通知从禁止重新授权后的恢复路径；本检查不会修改系统权限\n");
            report.append("PASS: 提醒生命周期合成检查完成，已清理本轮任务\n");
            return report.toString();
        }

        void legacyPlanCleanup() throws CheckFailure {
            step = "升级清除旧计划闹钟";
            String[] actions = {"cn.edu.ustc.scheduler.MORNING", "cn.edu.ustc.scheduler.EVENING"};
            for (String action : actions) {
                android.app.PendingIntent.getBroadcast(context, 0, new Intent(context, ReminderReceiver.class).setAction(action),
                        android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            }
            ReminderScheduler.clearLegacyPlans(context);
            for (String action : actions) {
                if (android.app.PendingIntent.getBroadcast(context, 0, new Intent(context, ReminderReceiver.class).setAction(action),
                        android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_NO_CREATE) != null)
                    throw new CheckFailure("旧计划仍有待发送的广播");
            }
            report.append("PASS: 升级清除早晚计划的旧 PendingIntent\n");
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

        StatusBarNotification ownNotification(String tag, int id) {
            for (StatusBarNotification notification : notifications.getActiveNotifications()) {
                if (context.getPackageName().equals(notification.getPackageName())
                        && tag.equals(notification.getTag()) && notification.getId() == id) return notification;
            }
            return null;
        }

        void await(String label, long timeout, Condition condition) throws Exception {
            long deadline = SystemClock.uptimeMillis() + timeout;
            do {
                if (condition.ready()) return;
                SystemClock.sleep(120);
            } while (SystemClock.uptimeMillis() < deadline);
            throw new CheckFailure("等待超时：" + label);
        }
    }
}
