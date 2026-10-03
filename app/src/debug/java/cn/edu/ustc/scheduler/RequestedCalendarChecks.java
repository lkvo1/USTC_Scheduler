package cn.edu.ustc.scheduler;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Bundle;
import android.provider.CalendarContract;

/** Read-only verification of one explicitly requested real-chat task, never a discovery scan. */
final class RequestedCalendarChecks {
    private RequestedCalendarChecks() { }

    static String run(Context context, TaskStore store, Bundle args) {
        try {
            return verify(context, store, args);
        } catch (CheckFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            // Provider/SQLite exception messages may contain data; expose only their class.
            throw new CheckFailure("只读日历核验未完成：" + failure.getClass().getSimpleName());
        }
    }

    private static String verify(Context context, TaskStore store, Bundle args) {
        String id = args.getString("task_id", "");
        String marker = args.getString("marker", "");
        check(id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),
                "必须指定一个规范小写任务 UUID");
        check(marker != null && !marker.trim().isEmpty()
                && marker.codePointCount(0, marker.length()) >= 8, "必须提供至少 8 个字符的独特测试标记");
        check(context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED,
                "只读核验需要已有日历读取权限");

        String title;
        long due;
        long event;
        try (Cursor row = store.getReadableDatabase().query("tasks",
                new String[]{"title", "original_text", "source", "due_at", "calendar_event_id", "completed", "notification_import"},
                "id=?", new String[]{id}, null, null, null)) {
            check(row != null && row.getCount() == 1 && row.moveToFirst(), "指定任务必须存在且唯一");
            title = row.getString(0);
            String original = row.getString(1);
            String source = row.getString(2);
            check((title != null && title.contains(marker)) || (original != null && original.contains(marker)),
                    "指定任务必须包含本轮测试标记");
            check(chatSource(source) && row.getInt(6) == 1, "指定任务必须来自真实 QQ 或微信通知自动导入");
            due = row.getLong(3);
            event = row.getLong(4);
            check(due > 0 && event > 0 && row.getInt(5) == 0, "指定任务必须未完成且已有明确截止和日历事件");
        }

        long calendar;
        try (Cursor row = context.getContentResolver().query(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event),
                new String[]{CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART,
                        CalendarContract.Events.DELETED, CalendarContract.Events.CALENDAR_ID,
                        CalendarContract.Events.CUSTOM_APP_PACKAGE, CalendarContract.Events.CUSTOM_APP_URI},
                null, null, null)) {
            check(row != null && row.getCount() == 1 && row.moveToFirst(), "指定真实日历事件存在且唯一");
            check(title.equals(row.getString(0)) && due == row.getLong(1) && row.getInt(2) == 0,
                    "真实日历标题、截止时间和有效状态一致");
            check(context.getPackageName().equals(row.getString(4))
                    && ("ustc-scheduler://task/" + id).equals(row.getString(5)), "日历事件关联指定任务和本应用");
            calendar = row.getLong(3);
        }
        try (Cursor row = context.getContentResolver().query(
                ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, calendar),
                new String[]{CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE,
                        CalendarContract.Calendars.NAME}, null, null, null)) {
            check(row != null && row.getCount() == 1 && row.moveToFirst()
                    && context.getPackageName().equals(row.getString(0))
                    && CalendarContract.ACCOUNT_TYPE_LOCAL.equals(row.getString(1))
                    && "ustc_scheduler_local".equals(row.getString(2)), "事件属于本应用独立 LOCAL 日历");
        }
        try (Cursor row = context.getContentResolver().query(CalendarContract.Reminders.CONTENT_URI,
                new String[]{CalendarContract.Reminders.MINUTES, CalendarContract.Reminders.METHOD},
                CalendarContract.Reminders.EVENT_ID + "=?", new String[]{Long.toString(event)}, null)) {
            check(row != null && row.getCount() == 1 && row.moveToFirst() && row.getInt(0) == 15
                    && row.getInt(1) == CalendarContract.Reminders.METHOD_ALERT, "指定事件有且仅有一条提前 15 分钟提醒");
        }
        return "PASS: verify_requested_calendar task_id=" + id + " event_id=" + event
                + " calendar_id=" + calendar + " due_at=" + due
                + " marker_match=true chat_notification=true title_match=true deadline_match=true"
                + " local_calendar=true reminder_15min=true readonly=true\n";
    }

    private static boolean chatSource(String source) {
        return "QQ".equals(source) || "微信".equals(source)
                || (source != null && (source.startsWith("QQ · ") || source.startsWith("微信 · ")));
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new CheckFailure(label);
    }

    private static final class CheckFailure extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        CheckFailure(String label) { super(label); }
    }
}
