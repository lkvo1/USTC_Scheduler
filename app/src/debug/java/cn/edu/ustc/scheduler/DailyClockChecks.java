package cn.edu.ustc.scheduler;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import java.util.Calendar;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/** Waits across a real nearby hour boundary; never changes the clock or broadcasts a reminder. */
final class DailyClockChecks {
    private static final String RECOVERY = "daily_clock_check_recovery";
    private DailyClockChecks() { }

    static String run(Instrumentation instrumentation, TaskStore store) throws Exception {
        Context context = instrumentation.getTargetContext();
        require(ReminderReceiver.canNotify(context), "需要原先已允许发布通知");
        require(ReminderScheduler.hasExactAlarmAccess(context), "本检查需要原先已允许精确提醒");
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel("daily_plans");
        require(channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE,
                "每日计划渠道不能被关闭");
        Calendar next = Calendar.getInstance();
        next.add(Calendar.HOUR_OF_DAY, 1);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        long target = next.getTimeInMillis();
        long remaining = target - System.currentTimeMillis();
        require(remaining >= 15000 && remaining <= 15 * 60000,
                "仅在下个真实整点前15秒至15分钟内运行");
        int hour = next.get(Calendar.HOUR_OF_DAY);
        SharedPreferences preferences = ReminderScheduler.settings(context);
        boolean hadMorning = preferences.contains("morning_hour");
        boolean hadEvening = preferences.contains("evening_hour");
        int oldMorning = preferences.getInt("morning_hour", 8);
        int oldEvening = preferences.getInt("evening_hour", 21);
        SharedPreferences recovery = context.getSharedPreferences(RECOVERY, Context.MODE_PRIVATE);
        require(!recovery.getBoolean("active", false), "上轮被中断，请先执行 daily_clock_restore 恢复原时刻");
        StatusBarNotification morningBefore = find(manager, "daily:morning");
        StatusBarNotification eveningBefore = find(manager, "daily:evening");
        require(recovery.edit().putBoolean("active", true).putBoolean("had_morning", hadMorning)
                .putBoolean("had_evening", hadEvening).putInt("morning", oldMorning)
                .putInt("evening", oldEvening).commit(), "原设置恢复记录必须先持久保存");
        try {
            manager.cancel("daily:morning", 2);
            manager.cancel("daily:evening", 2);
            preferences.edit().putInt("morning_hour", hour).putInt("evening_hour", hour).commit();
            ReminderScheduler.scheduleDaily(context);
            Bundle status = new Bundle();
            status.putString("stream", "WAIT: daily_clock configured_hour=" + hour
                    + " target_epoch_ms=" + target + "; system clock unchanged\n");
            instrumentation.sendStatus(0, status);
            long timeout = SystemClock.elapsedRealtime() + remaining + 60000;
            StatusBarNotification morning = null;
            StatusBarNotification evening = null;
            while (SystemClock.elapsedRealtime() < timeout) {
                morning = find(manager, "daily:morning");
                evening = find(manager, "daily:evening");
                if (morning != null || evening != null) {
                    require(System.currentTimeMillis() >= target, "不能在配置整点前发出计划");
                }
                if (morning != null && evening != null) break;
                SystemClock.sleep(250);
            }
            require(morning != null && evening != null, "真实整点后一分内应收到两类计划通知");
            verify(morning, "今日任务与优先级", store, false, target);
            verify(evening, "晚间复盘与明日计划", store, true, target);
            return "PASS: daily_clock：实际配置 " + hour + ":00，系统时钟未修改、未直接广播；"
                    + "真实 AlarmManager 发出早间与晚间通知，时间及本机计划内容一致；原时刻和原通知已恢复\n";
        } finally {
            restoreSettings(context);
            restore(manager, "daily:morning", morningBefore);
            restore(manager, "daily:evening", eveningBefore);
        }
    }

    /** Recovery entry for interrupted instrumentation; no user notification body is persisted. */
    static String restoreSettings(Context context) {
        SharedPreferences recovery = context.getSharedPreferences(RECOVERY, Context.MODE_PRIVATE);
        if (!recovery.getBoolean("active", false)) return "PASS: daily_clock_restore：没有待恢复的测试设置\n";
        // Both notifications are posted before the receiver's finally reschedules tomorrow.
        // A queue barrier prevents that old work from overwriting the restored alarm times.
        try {
            java.lang.reflect.Field work = ReminderReceiver.class.getDeclaredField("WORK");
            work.setAccessible(true);
            ((ExecutorService) work.get(null)).submit(() -> { }).get(10, TimeUnit.SECONDS);
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new AssertionError("计划接收器工作未结束；恢复记录已保留，请重试 daily_clock_restore");
        }
        SharedPreferences.Editor edit = ReminderScheduler.settings(context).edit();
        if (recovery.getBoolean("had_morning", false)) edit.putInt("morning_hour", recovery.getInt("morning", 8));
        else edit.remove("morning_hour");
        if (recovery.getBoolean("had_evening", false)) edit.putInt("evening_hour", recovery.getInt("evening", 21));
        else edit.remove("evening_hour");
        require(edit.commit(), "原计划时刻恢复写入成功");
        ReminderScheduler.scheduleDaily(context);
        require(recovery.edit().clear().commit(), "已清理测试恢复记录");
        return "PASS: daily_clock_restore：原计划时刻已恢复并重新调度\n";
    }

    private static void verify(StatusBarNotification posted, String title, TaskStore store,
                               boolean evening, long target) {
        Notification notification = posted.getNotification();
        require(posted.getPostTime() >= target && notification.when >= target,
                "活动通知时间属于这次真实整点");
        require(title.contentEquals(notification.extras.getCharSequence(Notification.EXTRA_TITLE, "")),
                "早晚标题各自正确");
        String expected = "根据本机蜗壳日程任务生成 · 本地规则\n\n"
                + DailyPlanner.summary(store.all(), notification.when, evening);
        if (expected.length() > 6000) expected = expected.substring(0, 6000);
        require(expected.contentEquals(notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT, "")),
                "通知正文与发出日期的本机任务计划一致");
    }

    private static StatusBarNotification find(NotificationManager manager, String tag) {
        for (StatusBarNotification notification : manager.getActiveNotifications()) {
            if (tag.equals(notification.getTag()) && notification.getId() == 2) return notification;
        }
        return null;
    }

    private static void restore(NotificationManager manager, String tag, StatusBarNotification previous) {
        manager.cancel(tag, 2);
        if (previous != null) manager.notify(tag, 2, previous.getNotification());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
