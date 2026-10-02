package cn.edu.ustc.scheduler;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Recreates alarms from local tasks after device/app updates or wall-clock changes. */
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
                for (Task task : store.all()) {
                    try { ReminderScheduler.schedule(app, task); } catch (RuntimeException ignored) { }
                }
                ReminderScheduler.scheduleDaily(app);
            } catch (RuntimeException ignored) {
                // Keep the receiver finishable even if local storage is temporarily unavailable.
            } finally {
                result.finish();
            }
        });
    }
}
