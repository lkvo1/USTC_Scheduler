package cn.edu.ustc.scheduler;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;

import java.util.Calendar;

public final class ReminderScheduler {
    static final String ACTION_TASK = "cn.edu.ustc.scheduler.REMIND_TASK";
    static final String ACTION_MAINTENANCE = "cn.edu.ustc.scheduler.MAINTENANCE";
    private static final String ACTION_MORNING = "cn.edu.ustc.scheduler.MORNING";
    private static final String ACTION_EVENING = "cn.edu.ustc.scheduler.EVENING";
    private static final long LEAD_TIME = 15L * 60 * 1000;

    private ReminderScheduler() { }

    /** Only TaskStore may pass a snapshot while holding its shared write lock. */
    static void scheduleCurrent(Context context, Task task) {
        TaskStore.requireWriteLock();
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;
        PendingIntent pending = taskIntent(context, task);
        manager.cancel(pending);
        if (task.completed || task.dueAt <= System.currentTimeMillis()) {
            pending.cancel();
            NotificationManager notifications = context.getSystemService(NotificationManager.class);
            if (notifications != null) notifications.cancel("task:" + task.id, 1);
            // Restoring a completed task should allow its unchanged future deadline to remind again.
            // Merely becoming overdue must not reset the already-delivered reminder marker.
            if (task.completed) settings(context).edit().remove("reminded_due_" + task.id).apply();
            return;
        }
        if (settings(context).getLong("reminded_due_" + task.id, 0) == task.dueAt) {
            pending.cancel();
            return;
        }
        setAlarm(manager, reminderAt(task, System.currentTimeMillis()), pending);
    }

    public static long reminderAt(Task task, long now) {
        if (task.completed || task.dueAt <= now) return 0;
        long early = task.dueAt - LEAD_TIME;
        return early > now ? early : task.dueAt;
    }

    static void cancelCurrent(Context context, Task task) {
        TaskStore.requireWriteLock();
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        PendingIntent pending = taskIntent(context, task);
        if (manager != null) manager.cancel(pending);
        pending.cancel();
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        if (notifications != null) notifications.cancel("task:" + task.id, 1);
        settings(context).edit().remove("reminded_due_" + task.id).apply();
    }

    /** Match the old PendingIntents exactly so upgrades also remove outstanding reminders. */
    static void clearLegacyPlans(Context context) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        for (String action : new String[]{ACTION_MORNING, ACTION_EVENING}) {
            PendingIntent old = PendingIntent.getBroadcast(context, 0,
                    new Intent(context, ReminderReceiver.class).setAction(action),
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (old != null) {
                if (manager != null) manager.cancel(old);
                old.cancel();
            }
        }
        NotificationManager notices = context.getSystemService(NotificationManager.class);
        if (notices != null && notices.getNotificationChannel("daily_plans") != null)
            notices.deleteNotificationChannel("daily_plans");
        settings(context).edit().remove("morning_hour").remove("evening_hour").apply();
    }

    /** An inexact offline tick keeps repeating tasks populated even without a network job. */
    static synchronized void scheduleMaintenance(Context context) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(ACTION_MAINTENANCE);
        PendingIntent tick = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        Calendar next = Calendar.getInstance();
        next.add(Calendar.DAY_OF_YEAR, 1);
        next.set(Calendar.HOUR_OF_DAY, 0);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), tick);
    }

    public static boolean hasExactAlarmAccess(Context context) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        return manager != null && (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms());
    }

    static SharedPreferences settings(Context context) { return context.getSharedPreferences("settings", 0); }

    private static PendingIntent taskIntent(Context context, Task task) {
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(ACTION_TASK)
                .setData(new Uri.Builder().scheme("ustc-scheduler").authority("reminder")
                        .appendPath(task.id).build())
                .putExtra("task_id", task.id).putExtra("due_at", task.dueAt);
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void setAlarm(AlarmManager manager, long at, PendingIntent pending) {
        if (at <= 0) return;
        try {
            if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
                return;
            }
        } catch (SecurityException ignored) {
            // Access can be revoked between the permission check and scheduling.
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
    }
}
