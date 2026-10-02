package cn.edu.ustc.scheduler;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Application;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** One continuous instrumentation session, with host notification-setting changes between status handshakes. */
final class NotificationPermissionChecks {
    private NotificationPermissionChecks() { }

    static String run(Instrumentation instrumentation, TaskStore store, Bundle args) throws Exception {
        return new CheckRun(instrumentation, store, args.getString("task_id", "")).execute();
    }

    private interface Condition { boolean ready(); }

    private static final class CheckRun implements Application.ActivityLifecycleCallbacks {
        final Instrumentation instrumentation;
        final Context context;
        final Application application;
        final TaskStore store;
        final NotificationManager notifications;
        final SharedPreferences preferences;
        final Task task = new Task();
        volatile MainActivity main;
        volatile int created;
        volatile int resumed;
        volatile boolean paused;
        String step = "初始化";

        CheckRun(Instrumentation instrumentation, TaskStore store, String id) {
            check(UUID.fromString(id).toString().equals(id), "规范测试 UUID");
            this.instrumentation = instrumentation;
            this.context = instrumentation.getTargetContext();
            this.application = (Application) context.getApplicationContext();
            this.store = store;
            notifications = context.getSystemService(NotificationManager.class);
            preferences = ReminderScheduler.settings(context);
            task.id = id;
            task.title = "自动测试 · 通知重新授权 " + id;
            task.source = "自动测试";
        }

        String execute() throws Exception {
            check(Build.VERSION.SDK_INT == 30, "本检查只验证 API 30 的通知权限恢复");
            check(ReminderReceiver.canNotify(context), "初始通知必须已允许；未开始权限变更");
            check(ReminderScheduler.hasExactAlarmAccess(context), "短时检查需要精确闹钟权限");
            check(store.get(task.id) == null, "本轮 UUID 尚未使用");
            StatusBarNotification[] previousNotifications = notifications.getActiveNotifications();
            boolean hadAccess = preferences.contains(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN);
            boolean oldAccess = preferences.getBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN, true);
            boolean hadReminderTime = preferences.contains("last_reminder_at");
            long oldReminderTime = preferences.getLong("last_reminder_at", 0);
            application.registerActivityLifecycleCallbacks(this);
            Throwable failure = null;
            try {
                step = "启动并保留同一个主界面实例";
                Activity launched = instrumentation.startActivitySync(mainIntent());
                check(launched instanceof MainActivity, "已真正启动主界面");
                MainActivity original = (MainActivity) launched;
                await("主界面初始恢复", 12000, () -> main == original && resumed > 0);
                int originalCreated = created;
                int originalResumed = resumed;
                context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                await("主界面退到后台", 12000, () -> paused && main == original);

                step = "电脑实际禁止通知";
                signal("deny");
                await("canNotify 实际变为 false", 20000, () -> !ReminderReceiver.canNotify(context));
                task.dueAt = System.currentTimeMillis() + 45000;
                store.save(task);
                // Isolate retry scheduling: consume/remove the initial test alarm before the denied attempt.
                // The restoration side never calls a scheduler or saves this task again.
                PendingIntent initial = alarmIntent();
                check(initial != null, "保存任务已生成初始提醒");
                context.getSystemService(AlarmManager.class).cancel(initial);
                initial.cancel();
                check(alarmIntent() == null, "本轮初始提醒已移除，不能掩盖恢复重排");
                check(preferences.getBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN, false), "发送前保留原允许状态");
                AtomicBoolean deniedAttemptFinished = new AtomicBoolean();
                context.sendOrderedBroadcast(new Intent(context, ReminderReceiver.class)
                        .setAction(ReminderScheduler.ACTION_TASK)
                        .putExtra("task_id", task.id).putExtra("due_at", task.dueAt), null,
                        new BroadcastReceiver() {
                            @Override public void onReceive(Context ignored, Intent result) { deniedAttemptFinished.set(true); }
                        }, null, Activity.RESULT_OK, null, null);
                await("被禁止的 Receiver 已记录待恢复状态", 10000,
                        () -> deniedAttemptFinished.get()
                                && !preferences.getBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN, true));
                check(!ReminderReceiver.canNotify(context), "失败发送时 canNotify=false");
                check(!preferences.contains("reminded_due_" + task.id), "失败通知不能记为已提醒");
                check(!hasNotification("task:" + task.id, 1), "被禁止时没有本轮活动通知");

                step = "电脑恢复原通知模式";
                signal("restore");
                await("canNotify 实际恢复为 true", 20000, () -> ReminderReceiver.canNotify(context));
                check(task.dueAt - System.currentTimeMillis() >= 10000, "恢复时仍有至少十秒未来截止时间");
                check(alarmIntent() == null, "回前台之前仍无本轮提醒");
                check(!preferences.getBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN, true), "回前台前恢复尚未被消费");
                check(main == original && created == originalCreated && paused, "原主界面仍在后台且未重建");

                step = "只通过原主界面 onResume 恢复提醒";
                context.startActivity(mainIntent());
                await("原主界面恢复并重新安排本轮提醒", 12000,
                        () -> main == original && resumed > originalResumed && !paused
                                && preferences.getBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN, false)
                                && alarmIntent() != null);
                check(created == originalCreated, "没有 onCreate 重建路径掩盖 onResume");
                check(!preferences.contains("reminded_due_" + task.id), "尚未到期时仍无已提醒标记");
                step = "等待恢复后的真实 AlarmManager";
                await("真实到期通知及已提醒标记", 55000,
                        () -> hasNotification("task:" + task.id, 1)
                                && preferences.getLong("reminded_due_" + task.id, 0) == task.dueAt);
                check(System.currentTimeMillis() >= task.dueAt, "确实等待到未来截止时刻");
                check(created == originalCreated && main == original, "全程保持原主界面实例");
            } catch (Throwable error) {
                failure = new AssertionError("通知恢复检查 [" + step + "]："
                        + (error instanceof AssertionError ? error.getMessage() : error.getClass().getSimpleName()));
            } finally {
                application.unregisterActivityLifecycleCallbacks(this);
                try {
                    Task saved = store.get(task.id);
                    if (saved != null) {
                        check(task.title.equals(saved.title) && task.source.equals(saved.source), "仅清理本轮合成任务");
                        store.delete(task.id, false);
                    }
                    // On a host-side failure, allow its finally block time to restore the original notification setting.
                    if (!ReminderReceiver.canNotify(context)) signal("abort");
                    await("清理时原通知允许状态恢复", 22000, () -> ReminderReceiver.canNotify(context));
                    for (StatusBarNotification original : previousNotifications) {
                        if (!hasNotification(original.getTag(), original.getId())) {
                            notifications.notify(original.getTag(), original.getId(), original.getNotification());
                        }
                    }
                } catch (Throwable error) {
                    failure = new AssertionError("通知恢复检查清理失败：" + error.getClass().getSimpleName());
                } finally {
                    SharedPreferences.Editor edit = preferences.edit();
                    if (hadAccess) edit.putBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN, oldAccess);
                    else edit.remove(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN);
                    if (hadReminderTime) edit.putLong("last_reminder_at", oldReminderTime);
                    else edit.remove("last_reminder_at");
                    edit.apply();
                }
            }
            if (failure != null) throw new Exception(failure.getMessage());
            return "PASS: notification_permissions：真实 canNotify=false，失败通知不记已提醒；恢复原通知设置后仅同一 MainActivity.onResume 重排，等待真实 AlarmManager 通知；本轮任务及原通知/设置已清理恢复\n";
        }

        Intent mainIntent() {
            return new Intent(context, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        }

        PendingIntent alarmIntent() {
            Intent intent = new Intent(context, ReminderReceiver.class).setAction(ReminderScheduler.ACTION_TASK)
                    .setData(new Uri.Builder().scheme("ustc-scheduler").authority("reminder").appendPath(task.id).build());
            return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        }

        boolean hasNotification(String tag, int id) {
            for (StatusBarNotification notification : notifications.getActiveNotifications()) {
                if (id == notification.getId() && java.util.Objects.equals(tag, notification.getTag())
                        && context.getPackageName().equals(notification.getPackageName())) return true;
            }
            return false;
        }

        void signal(String stage) {
            Bundle status = new Bundle();
            status.putString("notification_permission_step", stage);
            instrumentation.sendStatus(0, status);
        }

        void await(String label, long timeout, Condition condition) throws Exception {
            long deadline = SystemClock.uptimeMillis() + timeout;
            do {
                if (condition.ready()) return;
                SystemClock.sleep(100);
            } while (SystemClock.uptimeMillis() < deadline);
            throw new AssertionError("等待超时：" + label);
        }

        @Override public void onActivityCreated(Activity activity, Bundle state) {
            if (activity instanceof MainActivity) { main = (MainActivity) activity; created++; }
        }
        @Override public void onActivityResumed(Activity activity) { if (activity == main) { resumed++; paused = false; } }
        @Override public void onActivityPaused(Activity activity) { if (activity == main) paused = true; }
        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityStopped(Activity activity) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }

    private static void check(boolean passed, String label) { if (!passed) throw new AssertionError(label); }
}
