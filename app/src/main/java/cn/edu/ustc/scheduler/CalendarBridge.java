package cn.edu.ustc.scheduler;

import android.Manifest;
import cn.edu.ustc.scheduler.feature.campus.SecondClassTasks;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.provider.CalendarContract;

import java.util.TimeZone;

/** Writes only to the application's separate, on-device calendar. */
public final class CalendarBridge {
    private static final String ACCOUNT = "cn.edu.ustc.scheduler";
    private static final String CALENDAR_NAME = "ustc_scheduler_local";
    private static final long EVENT_LENGTH = 30L * 60 * 1000;

    private CalendarBridge() { }

    public static boolean hasPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    public static synchronized void sync(Context context, Task task) {
        if (!hasPermission(context)) return;
        if (task.dueAt <= 0) {
            delete(context, task);
            return;
        }
        long calendarId = calendar(context, true);
        if (calendarId < 0) return;
        if (task.calendarEventId >= 0 && !ownsEvent(context, task.calendarEventId, calendarId)) {
            task.calendarEventId = -1;
        }
        ContentValues values = new ContentValues();
        values.put(CalendarContract.Events.CALENDAR_ID, calendarId);
        values.put(CalendarContract.Events.TITLE, (task.completed ? "✓ " : "") + task.title);
        values.put(CalendarContract.Events.DESCRIPTION, "蜗壳日程 · 来源：" + task.source
                + "\n" + (task.completed ? "已完成\n" : "")
                + (task.notes.isEmpty() ? "" : "说明：" + task.notes + "\n")
                + (task.originalText.isEmpty() ? "" : "原文：" + task.originalText));
        values.put(CalendarContract.Events.DTSTART, task.dueAt);
        boolean activity = task.eventDurationMillis > 0 || (task.importKey != null && task.importKey.startsWith(SecondClassTasks.PREFIX));
        values.put(CalendarContract.Events.DTEND, task.dueAt + (activity ? task.eventDurationMillis : EVENT_LENGTH));
        if (activity) values.put(CalendarContract.Events.EVENT_LOCATION, task.eventLocation);
        values.put(CalendarContract.Events.EVENT_TIMEZONE, activity ? "Asia/Shanghai" : TimeZone.getDefault().getID());
        values.put(CalendarContract.Events.ALL_DAY, 0);
        values.put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CONFIRMED);
        values.put(CalendarContract.Events.HAS_ALARM, task.completed ? 0 : 1);
        values.put(CalendarContract.Events.CUSTOM_APP_PACKAGE, context.getPackageName());
        values.put(CalendarContract.Events.CUSTOM_APP_URI, "ustc-scheduler://task/" + task.id);
        if (task.calendarEventId >= 0) {
            int updated = context.getContentResolver().update(
                    ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, task.calendarEventId),
                    values, null, null);
            if (updated == 0) task.calendarEventId = -1;
        }
        if (task.calendarEventId < 0) {
            Uri inserted = context.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, values);
            if (inserted == null) return;
            task.calendarEventId = ContentUris.parseId(inserted);
        }
        // Replace just this app-owned event's reminders when the deadline or completion changes.
        context.getContentResolver().delete(CalendarContract.Reminders.CONTENT_URI,
                CalendarContract.Reminders.EVENT_ID + "=?", new String[]{String.valueOf(task.calendarEventId)});
        if (!task.completed) {
            ContentValues reminder = new ContentValues();
            reminder.put(CalendarContract.Reminders.EVENT_ID, task.calendarEventId);
            reminder.put(CalendarContract.Reminders.MINUTES, 15);
            reminder.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
            context.getContentResolver().insert(CalendarContract.Reminders.CONTENT_URI, reminder);
        }
    }

    public static synchronized void delete(Context context, Task task) {
        if (!hasPermission(context)) return;
        if (task.calendarEventId < 0) return;
        long calendarId = calendar(context, false);
        if (calendarId >= 0 && ownsEvent(context, task.calendarEventId, calendarId)) {
            context.getContentResolver().delete(
                    ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, task.calendarEventId),
                    null, null);
        }
        task.calendarEventId = -1;
    }

    private static boolean ownsEvent(Context context, long eventId, long calendarId) {
        try (Cursor cursor = context.getContentResolver().query(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
                new String[]{CalendarContract.Events.CALENDAR_ID, CalendarContract.Events.DELETED},
                null, null, null)) {
            return cursor != null && cursor.moveToFirst() && cursor.getLong(0) == calendarId
                    && cursor.getInt(1) == 0;
        }
    }

    private static long calendar(Context context, boolean create) {
        String where = CalendarContract.Calendars.ACCOUNT_NAME + "=? AND "
                + CalendarContract.Calendars.ACCOUNT_TYPE + "=? AND "
                + CalendarContract.Calendars.NAME + "=?";
        try (Cursor cursor = context.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI,
                new String[]{CalendarContract.Calendars._ID}, where,
                new String[]{ACCOUNT, CalendarContract.ACCOUNT_TYPE_LOCAL, CALENDAR_NAME}, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getLong(0);
        }
        if (!create) return -1;
        ContentValues values = new ContentValues();
        values.put(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT);
        values.put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL);
        values.put(CalendarContract.Calendars.NAME, CALENDAR_NAME);
        values.put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "蜗壳日程");
        values.put(CalendarContract.Calendars.CALENDAR_COLOR, Color.rgb(20, 110, 103));
        values.put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER);
        values.put(CalendarContract.Calendars.OWNER_ACCOUNT, ACCOUNT);
        values.put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().getID());
        values.put(CalendarContract.Calendars.VISIBLE, 1);
        values.put(CalendarContract.Calendars.SYNC_EVENTS, 1);
        values.put(CalendarContract.Calendars.ALLOWED_REMINDERS, String.valueOf(CalendarContract.Reminders.METHOD_ALERT));
        Uri uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build();
        Uri inserted = context.getContentResolver().insert(uri, values);
        return inserted == null ? -1 : ContentUris.parseId(inserted);
    }
}
