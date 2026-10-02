package cn.edu.ustc.scheduler;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.service.notification.StatusBarNotification;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Debug-only: separate SQLite helpers, deterministic lock contention, then one real alarm. */
public final class ReminderSnapshotChecks {
    private ReminderSnapshotChecks() { }

    public static String run(Context context) throws Exception {
        return new CheckRun(context).execute();
    }

    private static final class CheckRun {
        final Context context;
        final NotificationManager notifications;
        final List<String> ownedIds = new ArrayList<>();
        final StringBuilder report = new StringBuilder();
        final Object writeLock;
        final TaskStore editor;
        final TaskStore restorer;
        final boolean hadLastReminderAt;
        final long previousLastReminderAt;

        CheckRun(Context context) throws Exception {
            this.context = context;
            notifications = context.getSystemService(NotificationManager.class);
            Field field = TaskStore.class.getDeclaredField("WRITE_LOCK");
            field.setAccessible(true);
            writeLock = field.get(null);
            editor = new TaskStore(context);
            restorer = new TaskStore(context);
            hadLastReminderAt = ReminderScheduler.settings(context).contains("last_reminder_at");
            previousLastReminderAt = ReminderScheduler.settings(context).getLong("last_reminder_at", 0);
        }

        String execute() throws Exception {
            try {
                check(ReminderReceiver.canNotify(context), "需预先允许应用通知");
                check(ReminderScheduler.hasExactAlarmAccess(context), "需预先允许精确闹钟");
                check(CalendarBridge.hasPermission(context), "需预先允许日历");
                NotificationChannel channel = notifications.getNotificationChannel("task_deadlines");
                check(channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE,
                        "需预先允许截止提醒通知渠道");
                // Open both helpers before creating contention; their instance monitors are distinct.
                editor.getReadableDatabase();
                restorer.getReadableDatabase();
                completionAndDeletion();
                rescheduleAndRealAlarm();
            } finally {
                try {
                    for (String id : ownedIds) {
                        editor.delete(id, false);
                        editor.rescheduleReminder(id); // Also removes any orphan token if a check failed.
                    }
                    for (String id : ownedIds) {
                        check(editor.get(id) == null && pending(id) == null, "本轮任务和闹钟清理");
                    }
                } finally {
                    android.content.SharedPreferences.Editor preferences = ReminderScheduler.settings(context).edit();
                    if (hadLastReminderAt) preferences.putLong("last_reminder_at", previousLastReminderAt);
                    else preferences.remove("last_reminder_at");
                    preferences.apply();
                    restorer.close();
                    editor.close();
                }
            }
            report.append("PASS: reminder_snapshot，仅处理本轮 UUID，任务/日历/提醒已定向清理\n");
            return report.toString();
        }

        void completionAndDeletion() throws Exception {
            Task completed = create("完成与恢复竞争", System.currentTimeMillis() + 600000);
            blocked(() -> restorer.rescheduleReminder(completed.id), () -> editor.setCompleted(completed.id, true));
            check(editor.get(completed.id).completed && pending(completed.id) == null,
                    "跨实例完成后恢复不得重建闹钟");
            blocked(() -> ReminderReceiver.deliverTaskReminder(context, restorer, completed.id, completed.dueAt),
                    () -> { editor.setCompleted(completed.id, false); editor.setCompleted(completed.id, true); });
            checkQuiet(completed.id, "完成后的旧派发");

            Task deleted = create("删除与恢复竞争", System.currentTimeMillis() + 600000);
            blocked(() -> restorer.rescheduleReminder(deleted.id), () -> editor.delete(deleted.id, false));
            check(editor.get(deleted.id) == null && pending(deleted.id) == null,
                    "跨实例删除后恢复不得重建 PendingIntent");
            checkQuiet(deleted.id, "删除后的旧恢复");

            Task delivery = create("删除与派发竞争", System.currentTimeMillis() + 600000);
            blocked(() -> ReminderReceiver.deliverTaskReminder(context, restorer, delivery.id, delivery.dueAt),
                    () -> editor.delete(delivery.id, false));
            check(pending(delivery.id) == null, "删除后的派发不得重建 PendingIntent");
            checkQuiet(delivery.id, "删除后的旧派发");
            report.append("PASS: 独立 TaskStore 实例的完成/删除与恢复/派发竞争，无遗留通知、标记或 PendingIntent\n");
        }

        void rescheduleAndRealAlarm() throws Exception {
            long start = System.currentTimeMillis();
            Task task = create("旧截止恢复竞争", start + 10000);
            Task oldSnapshot = restorer.get(task.id);
            long eventId = task.calendarEventId;
            long newDue = start + 24000;
            blocked(() -> restorer.rescheduleReminder(oldSnapshot.id), () -> {
                task.dueAt = newDue;
                task.title = "自动测试 · 新截止 " + task.id;
                editor.save(task);
            });
            Task current = editor.get(task.id);
            check(current != null && current.dueAt == newDue && current.calendarEventId == eventId,
                    "旧快照恢复按最新截止排程且沿用日历事件");
            check(System.currentTimeMillis() < oldSnapshot.dueAt - 1500, "设备过慢，旧截止前观察窗口不足");
            // An in-flight old alarm must also fail the current due check without poisoning dedupe.
            ReminderReceiver.deliverTaskReminder(context, restorer, task.id, oldSnapshot.dueAt);
            checkQuiet(task.id, "改期后的旧派发");
            try (Cursor cursor = context.getContentResolver().query(
                    Uri.withAppendedPath(CalendarContract.Events.CONTENT_URI, Long.toString(eventId)),
                    new String[]{"title", "dtstart", "deleted"}, null, null, null)) {
                check(cursor != null && cursor.moveToFirst() && task.title.equals(cursor.getString(0))
                        && cursor.getLong(1) == newDue && cursor.getInt(2) == 0, "真实日历已同步新截止");
            }
            long timeout = SystemClock.elapsedRealtime() + 45000;
            StatusBarNotification delivered = null;
            while (SystemClock.elapsedRealtime() < timeout) {
                StatusBarNotification active = ownNotification(task.id);
                if (active != null) {
                    check(System.currentTimeMillis() >= newDue && active.getNotification().when >= newDue,
                            "旧截止不应产生新截止的提醒");
                    delivered = active;
                    if (ReminderScheduler.settings(context).getLong("reminded_due_" + task.id, 0) == newDue) break;
                }
                SystemClock.sleep(100);
            }
            check(delivered != null && ReminderScheduler.settings(context)
                    .getLong("reminded_due_" + task.id, 0) == newDue, "等待真实新截止 AlarmManager 通知超时");
            check(task.title.contentEquals(delivered.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE, "")),
                    "真实通知包含更新后的任务标题");
            report.append("PASS: 旧截止无通知；新截止由真实 AlarmManager 触发，标题/去重标记/真实日历均为最新值\n");
        }

        Task create(String label, long due) {
            Task task = new Task();
            task.title = "自动测试 · " + label + " " + task.id;
            task.originalText = task.title;
            task.source = "自动测试";
            task.dueAt = due;
            ownedIds.add(task.id);
            editor.save(task);
            check(task.calendarEventId > 0, "本轮任务写入真实日历");
            return task;
        }

        /** Mutation wins the shared lock while the other helper is blocked at its public entry. */
        void blocked(Runnable operation, Runnable mutation) throws Exception {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try { operation.run(); } catch (Throwable error) { failure.set(error); }
            }, "reminder-snapshot-check");
            try {
                synchronized (writeLock) {
                    worker.start();
                    long deadline = SystemClock.elapsedRealtime() + 3000;
                    while (worker.isAlive() && worker.getState() != Thread.State.BLOCKED
                            && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(10);
                    check(worker.getState() == Thread.State.BLOCKED,
                            "恢复/派发入口必须阻塞在跨实例共享锁");
                    mutation.run();
                }
            } finally {
                worker.join(5000);
            }
            check(!worker.isAlive(), "竞争操作未及时结束");
            check(failure.get() == null, "竞争操作异常");
        }

        void checkQuiet(String id, String label) {
            check(ownNotification(id) == null && ReminderScheduler.settings(context)
                    .getLong("reminded_due_" + id, 0) == 0, label + "不得发通知或写入已提醒标记");
        }

        StatusBarNotification ownNotification(String id) {
            for (StatusBarNotification notification : notifications.getActiveNotifications()) {
                if (notification.getId() == 1 && ("task:" + id).equals(notification.getTag())) return notification;
            }
            return null;
        }

        PendingIntent pending(String id) {
            Intent intent = new Intent(context, ReminderReceiver.class).setAction(ReminderScheduler.ACTION_TASK)
                    .setData(new Uri.Builder().scheme("ustc-scheduler").authority("reminder").appendPath(id).build());
            return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
