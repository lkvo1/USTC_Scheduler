package cn.edu.ustc.scheduler;

import android.Manifest;
import android.app.Notification;
import cn.edu.ustc.scheduler.feature.campus.ExamTasks;
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingNotices;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import java.text.DateFormat;
import java.util.Date;
import cn.edu.ustc.scheduler.feature.recurring.RecurringTasks;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReminderReceiver extends BroadcastReceiver {
    static final String EXTRA_PLAN_KIND = "daily_plan";
    static final String NOTIFICATION_ACCESS_LAST_SEEN = "notification_access_last_seen";
    private static final String CHANNEL_TASKS = "task_deadlines";
    private static final String CHANNEL_DAILY = "daily_plans";
    private static final String CHANNEL_IMPORTS = "import_results";
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!ReminderScheduler.ACTION_TASK.equals(action)
                && !ReminderScheduler.ACTION_MORNING.equals(action)
                && !ReminderScheduler.ACTION_EVENING.equals(action)) return;
        Context app = context.getApplicationContext();
        PendingResult result = goAsync();
        WORK.execute(() -> {
            try (TaskStore store = new TaskStore(app)) {
                if (ReminderScheduler.ACTION_TASK.equals(action)) {
                    deliverTaskReminder(app, store, intent.getStringExtra("task_id"), intent.getLongExtra("due_at", -1));
                } else {
                    boolean evening = ReminderScheduler.ACTION_EVENING.equals(action);
                    // This week's repeating tasks appear (with their reminders) even if the app stays closed.
                    try { RecurringTasks.sync(app, store); } catch (RuntimeException ignored) { }
                    List<Task> tasks = store.all();
                    long now = System.currentTimeMillis();
                    String text = "根据本机蜗壳日程任务生成 · 本地规则\n\n"
                            + DailyPlanner.summary(tasks, now, evening, WellbeingSettings.gentleOverdue(app))
                            + (evening ? WellbeingNotices.eveningLines(app, now) : "");
                    post(app, CHANNEL_DAILY, evening ? "daily:evening" : "daily:morning", 2,
                            evening ? "晚间复盘与明日计划" : "今日任务与优先级", text, null);
                    // The listener may have been left unbound since the process was killed. Wait only until
                    // the attempt has toggled the component: the system then binds it without this receiver.
                    try { ListenerConnection.ensureAndWait(app, ListenerConnection.TOGGLE_WAIT_MS); } catch (RuntimeException ignored) { }
                }
            } catch (RuntimeException ignored) {
                // Notification or calendar access may disappear while the app is in the background.
            } finally {
                if (!ReminderScheduler.ACTION_TASK.equals(action)) {
                    try { ReminderScheduler.scheduleDaily(app); } catch (RuntimeException ignored) { }
                }
                result.finish();
            }
        });
    }

    /** Uses the same critical section as deletion/completion, so no stale post or marker can follow them. */
    static void deliverTaskReminder(Context app, TaskStore store, String id, long expectedDue) {
        store.withCurrentTask(id, task -> {
            if (task == null || task.completed || task.dueAt <= 0 || expectedDue != task.dueAt) return;
            if (ReminderScheduler.settings(app).getLong("reminded_due_" + task.id, 0) == task.dueAt) return;
            String time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(new Date(task.dueAt));
            String text = "截止：" + time + "\n来源：" + task.source
                    + (task.notes.isEmpty() ? "" : "\n" + task.notes);
            // Exams get a shortcut to the breathing page.
            Notification.Action relax = ExamTasks.SOURCE.equals(task.source) ? WellbeingNotices.relaxAction(app) : null;
            if (post(app, CHANNEL_TASKS, "task:" + task.id, 1, task.title, text, task.id, relax)) {
                ReminderScheduler.settings(app).edit().putLong("reminded_due_" + task.id, task.dueAt)
                        .putLong("last_reminder_at", System.currentTimeMillis()).apply();
            }
        });
    }

    /** Also called by the mailbox sync (feature/mail), which may use the AI or Jev judge. */
    public static void notifyImported(Context context, String source, int count) {
        if (count <= 0) return;
        post(context, CHANNEL_IMPORTS, "imports", 3, "已提取 " + count + " 项待办",
                "来源：" + source + "\n点击核对标题、截止时间和日历同步状态。", null);
    }

    public static boolean canNotify(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager != null && manager.areNotificationsEnabled()
                && (Build.VERSION.SDK_INT < 33
                || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED);
    }

    private static boolean post(Context context, String channelId, String tag, int id,
                                String title, String text, String taskId) {
        return post(context, channelId, tag, id, title, text, taskId, null);
    }

    private static boolean post(Context context, String channelId, String tag, int id,
                                String title, String text, String taskId, Notification.Action action) {
        if (!canNotify(context)) {
            // Also remember denial observed while the activity is in the background.
            ReminderScheduler.settings(context).edit().putBoolean(NOTIFICATION_ACCESS_LAST_SEEN, false).apply();
            return false;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        createChannels(manager);
        NotificationChannel channel = manager.getNotificationChannel(channelId);
        if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (launch == null) launch = new Intent().setClassName(context.getPackageName(), context.getPackageName() + ".MainActivity");
        launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (taskId != null) launch.putExtra("task_id", taskId).setData(
                new Uri.Builder().scheme("ustc-scheduler").authority("task").appendPath(taskId).build());
        else if (CHANNEL_DAILY.equals(channelId)) {
            String planKind = "daily:evening".equals(tag) ? "evening" : "morning";
            launch.putExtra(EXTRA_PLAN_KIND, planKind).setData(
                    new Uri.Builder().scheme("ustc-scheduler").authority("plan").appendPath(planKind).build());
        }
        PendingIntent open = PendingIntent.getActivity(context, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String bounded = text.length() > 6000 ? text.substring(0, 6000) : text;
        Notification publicVersion = new Notification.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("蜗壳日程").setContentText("打开应用查看任务提醒")
                .setContentIntent(open).setAutoCancel(true).build();
        Notification.Builder builder = new Notification.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title).setContentText(bounded.replace('\n', ' '))
                .setStyle(new Notification.BigTextStyle().bigText(bounded))
                .setCategory(CHANNEL_TASKS.equals(channelId) ? Notification.CATEGORY_REMINDER : Notification.CATEGORY_STATUS)
                .setContentIntent(open).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicVersion)
                .setShowWhen(true).setWhen(System.currentTimeMillis());
        if (action != null) builder.addAction(action);
        manager.notify(tag, id, builder.build());
        return true;
    }

    private static void createChannels(NotificationManager manager) {
        NotificationChannel deadlines = new NotificationChannel(CHANNEL_TASKS, "截止提醒", NotificationManager.IMPORTANCE_HIGH);
        deadlines.setDescription("已保存任务的截止提醒（提前 15 分钟；时间不足时在截止时提醒）");
        deadlines.enableVibration(true);
        deadlines.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        NotificationChannel daily = new NotificationChannel(CHANNEL_DAILY, "每日计划与复盘", NotificationManager.IMPORTANCE_DEFAULT);
        daily.setDescription("根据本机任务生成清晨计划和晚间复盘");
        daily.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        NotificationChannel imports = new NotificationChannel(CHANNEL_IMPORTS, "消息提取结果", NotificationManager.IMPORTANCE_LOW);
        imports.setDescription("来自 QQ 或微信通知的任务提取结果");
        imports.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        manager.createNotificationChannel(deadlines);
        manager.createNotificationChannel(daily);
        manager.createNotificationChannel(imports);
    }
}
