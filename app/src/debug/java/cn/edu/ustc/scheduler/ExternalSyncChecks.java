package cn.edu.ustc.scheduler;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import cn.edu.ustc.scheduler.campus.CampusEvent;
import cn.edu.ustc.scheduler.campus.EventKind;
import cn.edu.ustc.scheduler.feature.campus.SecondClassTasks;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.UUID;

/** External sync regression checks in a disposable database containing only synthetic tasks. */
public final class ExternalSyncChecks {
    private ExternalSyncChecks() { }

    public static String run(Context context) {
        Context app = context.getApplicationContext();
        String marker = UUID.randomUUID().toString();
        String databaseName = "external-sync-check-" + marker + ".db";
        String key = "tam-check:" + marker;
        TaskStore store = new TaskStore(app, databaseName);
        try {
            check(store.getExternal(null) == null && store.getExternal("") == null
                    && store.getExternal(key) == null, "缺失来源键返回空任务");
            TaskStore.ExternalSync first = sync(store, source(marker, 0, "待填周报"), key, true);
            Task task = store.getExternal(key);
            check(first.added == 1 && task != null && task.dueAt == 0, "无明确日期的助教待办可同步");
            String id = task.id;
            check(reminder(app, task) == null, "无日期待办没有截止提醒");
            TaskStore.ExternalSync duplicate = sync(store, source(marker, 0, "待填周报"), key, true);
            check(duplicate.added == 0 && duplicate.unchanged == 1 && store.all().size() == 1
                    && id.equals(store.getExternal(key).id), "相同来源键重复同步不新增任务");

            // Prepare the source response first, then edit through a separate store instance.
            Task staleSource = source(marker, 0, "周报要求已更新");
            long manualDue = System.currentTimeMillis() + 2 * 86400_000L;
            try (TaskStore editor = new TaskStore(app, databaseName)) {
                Task edited = editor.getExternal(key);
                edited.dueAt = manualDue;
                editor.save(edited);
            }
            TaskStore.ExternalSync missingDue = sync(store, staleSource, key, true);
            task = store.getExternal(key);
            check(missingDue.updated == 1 && task.dueAt == manualDue
                    && "周报要求已更新".equals(task.notes), "来源旧快照缺失日期仍保留另一实例手动设置的日期");
            check(reminder(app, task) != null, "手动截止已建立真实待发送提醒");
            TaskStore.ExternalSync repeatedMissing = sync(store, source(marker, 0, "周报要求已更新"), key, true);
            check(repeatedMissing.unchanged == 1 && store.getExternal(key).dueAt == manualDue,
                    "缺失日期重复刷新保持原日期且不重复更新");

            long sourceDue = manualDue + 86400_000L;
            TaskStore.ExternalSync dated = sync(store, source(marker, sourceDue, "周报要求已更新"), key, true);
            task = store.getExternal(key);
            check(dated.updated == 1 && task.dueAt == sourceDue && id.equals(task.id),
                    "来源明确新截止更新原待办日期");
            checkCalendarReminder(app, task, true);

            // A random per-task marker exercises the real completion cleanup without posting notices.
            ReminderScheduler.settings(app).edit().putLong("reminded_due_" + id, sourceDue).commit();
            Task completed = source(marker, 0, "周报要求已更新");
            completed.completed = true;
            TaskStore.ExternalSync finished = sync(store, completed, key, true);
            task = store.getExternal(key);
            check(finished.updated == 1 && task.completed && task.completedAt > 0
                    && task.dueAt == sourceDue, "来源完成状态保留本地截止并标记完成");
            check(reminder(app, task) == null
                    && !ReminderScheduler.settings(app).contains("reminded_due_" + id),
                    "完成同步取消真实提醒 PendingIntent 并清理已提醒标记");
            checkCalendarReminder(app, task, false);
            sync(store, source(marker, 0, "周报要求已更新"), key, true);
            check(store.getExternal(key).completed, "来源未完成旧快照不会重新打开已完成任务");

            store.delete(id);
            check(store.getExternal(key) == null, "删除后来源键不再找到任务");
            TaskStore.ExternalSync deleted = sync(store, source(marker, sourceDue, "周报要求已更新"), key, true);
            check(deleted.skipped == 1 && deleted.added == 0 && store.all().isEmpty(),
                    "用户删除的来源任务不再自动新增");
            try (TaskStore reopened = new TaskStore(app, databaseName)) {
                check(sync(reopened, source(marker, sourceDue, "周报要求已更新"), key, true).skipped == 1,
                        "重新打开数据库仍记住用户删除决定");
            }

            String legacyKey = key + ":legacy";
            store.upsertExternal(Collections.singletonList(source(marker, sourceDue, "旧调用兼容")),
                    Collections.singletonList(legacyKey));
            store.upsertExternal(Collections.singletonList(source(marker, 0, "旧调用兼容")),
                    Collections.singletonList(legacyKey));
            check(store.getExternal(legacyKey).dueAt == 0, "原两参数接口继续允许来源清空截止日期");
            secondClass(store, marker);
            checkHomeworkRollback(store, marker, sourceDue);
            return "PASS: 第二课堂复用、改期、撤回和删除抑制；external_sync 隔离库来源键查找、重复去重、手动截止保留、明确新截止更新、"
                    + "完成取消提醒、删除后持久抑制、旧接口行为兼容\n";
        } finally {
            try {
                for (Task task : store.all()) store.delete(task.id, false);
                check(store.pendingCalendarDeletionCount() == 0, "合成日历事件清理完成；失败时保留隔离数据库");
            } finally { store.close(); }
            check(app.deleteDatabase(databaseName), "清理本轮隔离数据库及忽略记录");
        }
    }

    private static void checkHomeworkRollback(TaskStore store, String marker, long due) {
        for (boolean bbFirst : new boolean[]{true, false}) {
            String key = "bb:" + marker + bbFirst;
            String course = "线性代数" + marker + bbFirst;
            Task bb = source(marker, due, "BB 原说明");
            bb.title = course + " 第三次作业";
            bb.source = "BB · " + course;
            Task notice = source(marker, 0, "纸质版交到教室");
            notice.title = "提交第三次作业";
            notice.source = "QQ · " + course;
            if (bbFirst) sync(store, bb, key, true);
            Task saved = store.importParsedNotification(Collections.singletonList(notice), notice.title, notice.source).get(0);
            if (!bbFirst) sync(store, bb, key, true);
            Task current = store.getExternal(key);
            check(store.get(saved.id) != null && !saved.id.equals(current.id) && current.notes.equals("BB 原说明"),
                    "两种到达顺序均保留独立的 BB 和群任务");
            store.delete(saved.id, false);

            store.getWritableDatabase().execSQL("UPDATE tasks SET accepted_bb_due=?, bb_feed_notes=?, due_at=?, notes=? WHERE id=?",
                    new Object[]{due, "BB 原说明", due + 60000, "BB 原说明\n\n手写备注\n群要求", current.id});
            bb.notes = "BB 新说明";
            sync(store, bb, key, true);
            current = store.getExternal(key);
            check(current.dueAt == due + 60000 && current.notes.equals("BB 新说明\n\n手写备注\n群要求"),
                    "旧归并任务保留所选时间和补充要求");
            bb.dueAt = due + 120000;
            sync(store, bb, key, true);
            check(store.getExternal(key).dueAt == bb.dueAt && sync(store, bb, key, true).unchanged == 1,
                    "老师再次改期后按新时间同步，重复同步保持稳定");
            store.delete(current.id, false);
        }
    }

    private static void secondClass(TaskStore store, String marker) {
        long now = System.currentTimeMillis();
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDateTime start = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone).plusDays(2).withNano(0);
        String key = "young:" + marker;
        CampusEvent event = new CampusEvent(key, EventKind.SECOND_CLASS, marker, start,
                start.plusHours(2), "模拟教室", "学时", false, null);
        Task legacy = new Task();
        legacy.title = "去参加：" + marker;
        legacy.source = "去向规划";
        legacy.dueAt = start.atZone(zone).toInstant().toEpochMilli();
        store.save(legacy);

        SecondClassTasks helper = SecondClassTasks.INSTANCE;
        helper.sync(store, Collections.singletonList(event), Collections.singleton(key), now);
        Task first = store.getExternal(key);
        check(first != null && first.id.equals(legacy.id) && key.equals(first.importKey), "升级复用去向规划已有的活动");
        check(first.eventDurationMillis == 7_200_000 && first.eventLocation.equals("模拟教室"), "活动时长、地点写入任务");
        check(helper.covered(first, start, Collections.singletonList(event)), "首页和月历使用同一活动");
        CampusEvent moved = new CampusEvent(key, EventKind.SECOND_CLASS, marker, start.plusHours(1),
                start.plusHours(4), "更改的教室", "学时", false, null);
        helper.sync(store, Collections.singletonList(moved), Collections.singleton(key), now);
        Task changed = store.getExternal(key);
        check(changed.id.equals(first.id) && changed.dueAt == first.dueAt + 3_600_000
                && changed.eventDurationMillis == 10_800_000 && changed.eventLocation.equals("更改的教室"), "改期更新同一条");
        helper.sync(store, Collections.emptyList(), null, now);
        check(store.getExternal(key) != null, "不完整的活动列表保留任务");
        helper.sync(store, Collections.emptyList(), Collections.emptySet(), now);
        check(store.getExternal(key) == null, "完整列表中已撤回的未来活动移除");
        helper.add(store, moved, now);
        store.delete(store.getExternal(key).id);
        helper.sync(store, Collections.singletonList(moved), Collections.singleton(key), now);
        check(store.getExternal(key) == null, "后续自动同步尊重本地删除");
        Task restored = helper.add(store, moved, now);
        helper.sync(store, Collections.singletonList(moved), Collections.singleton(key),
                moved.getEnd().atZone(zone).toInstant().toEpochMilli() + 1);
        check(store.get(restored.id).completed, "结束的已入库活动标记完成");
    }

    private static Task source(String marker, long due, String notes) {
        Task task = new Task();
        task.title = "助教同步测试 " + marker;
        task.source = "自动测试";
        task.originalText = "合成助教周报 " + marker;
        task.notes = notes;
        task.dueAt = due;
        return task;
    }

    private static TaskStore.ExternalSync sync(TaskStore store, Task task, String key, boolean preserve) {
        return store.upsertExternal(Collections.singletonList(task), Collections.singletonList(key), preserve);
    }

    private static PendingIntent reminder(Context context, Task task) {
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(ReminderScheduler.ACTION_TASK)
                .setData(new Uri.Builder().scheme("ustc-scheduler").authority("reminder").appendPath(task.id).build());
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void checkCalendarReminder(Context context, Task task, boolean expected) {
        if (!CalendarBridge.hasPermission(context)) return;
        check(task.calendarEventId >= 0, "有日历权限时合成任务写入日历");
        try (Cursor cursor = context.getContentResolver().query(CalendarContract.Reminders.CONTENT_URI,
                new String[]{"minutes"}, "event_id=?", new String[]{Long.toString(task.calendarEventId)}, null)) {
            check(expected ? cursor != null && cursor.getCount() == 1 : cursor == null || cursor.getCount() == 0,
                    expected ? "同步任务拥有日历提醒" : "完成同步移除日历提醒");
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
