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
    static final String ACTION_MORNING = "cn.edu.ustc.scheduler.MORNING";
    static final String ACTION_EVENING = "cn.edu.ustc.scheduler.EVENING";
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
        setAlarm(manager, reminderAt(task, System.currentTimeMillis()), pending, true);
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

    // Settings changes and receiver completion may reschedule concurrently.
    // Serialize the read/cancel/set sequence so an older call cannot overwrite the new time.
    public static synchronized void scheduleDaily(Context context) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;
        SharedPreferences preferences = settings(context);
        scheduleDailyAlarm(context, manager, ACTION_MORNING, preferences.getInt("morning_hour", 8));
        scheduleDailyAlarm(context, manager, ACTION_EVENING, preferences.getInt("evening_hour", 21));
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

    private static void scheduleDailyAlarm(Context context, AlarmManager manager, String action, int hour) {
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(action);
        PendingIntent pending = PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Calendar next = Calendar.getInstance();
        next.set(Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, hour)));
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (next.getTimeInMillis() <= System.currentTimeMillis()) next.add(Calendar.DAY_OF_YEAR, 1);
        manager.cancel(pending);
        setAlarm(manager, next.getTimeInMillis(), pending, true);
    }

    private static void setAlarm(AlarmManager manager, long at, PendingIntent pending, boolean preferExact) {
        if (at <= 0) return;
        try {
            if (preferExact && (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms())) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
                return;
            }
        } catch (SecurityException ignored) {
            // Access can be revoked between the permission check and scheduling.
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
    }
}
