package cn.edu.ustc.scheduler;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import cn.edu.ustc.scheduler.feature.background.BackgroundSync;
import cn.edu.ustc.scheduler.feature.watch.PageJobs;
import cn.edu.ustc.scheduler.feature.recurring.RecurringTasks;
import cn.edu.ustc.scheduler.feature.settings.LegacySettings;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingAlarms;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Recreates alarms from local tasks, and the background sync job, after device/app updates or wall-clock changes. */
public final class BootReceiver extends BroadcastReceiver {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                && !Intent.ACTION_TIME_CHANGED.equals(action)
                && !Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                && !AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) return;
        Context app = context.getApplicationContext();
        PendingResult result = goAsync();
        WORK.execute(() -> {
            try (TaskStore store = new TaskStore(app)) {
                // An update from a version with the removed chat assistant drops its leftover settings.
                if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
                    LegacySettings.clear(app);
                    ReminderScheduler.clearLegacyPlans(app);
                }
                store.rescheduleReminders();
                try { RecurringTasks.sync(app, store); } catch (RuntimeException ignored) { }
                ReminderScheduler.scheduleMaintenance(app);
                WellbeingAlarms.schedule(app);
                // Keeps a matching pending job (persisted across reboots); adds it after an update from a version without it.
                BackgroundSync.schedule(app);
                cn.edu.ustc.scheduler.feature.triage.RecognitionRetryJob.schedule(app);
                PageJobs.restore(app);
            } catch (RuntimeException ignored) {
                // Keep the receiver finishable even if local storage is temporarily unavailable.
            } finally {
                result.finish();
            }
        });
    }
}
