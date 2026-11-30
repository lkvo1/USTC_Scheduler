package cn.edu.ustc.scheduler;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.Calendar;
import java.util.List;
import java.util.UUID;

/** Synthetic checks in a UUID-named database; never reads the user's scheduler.db. */
public final class ImportDeletionChecks {
    private ImportDeletionChecks() { }

    public static String run(Context context) {
        Context app = context.getApplicationContext();
        String marker = UUID.randomUUID().toString();
        String databaseName = "import-deletion-check-" + marker + ".db";
        TaskStore store = null;
        try {
            seedVersionTwo(app, databaseName, marker);
            store = new TaskStore(app, databaseName);
            checkMigration(store, marker);

            Calendar calendar = Calendar.getInstance();
            calendar.set(2035, Calendar.MAY, 10, 12, 0, 0);
            calendar.set(Calendar.MILLISECOND, 0);
            long receivedAt = calendar.getTimeInMillis();
            calendar.add(Calendar.DATE, 1);
            long nextDay = calendar.getTimeInMillis();
            String source = "QQ · 自动测试 " + marker;
            String text = "明天下午3点前提交" + marker + "实验报告";

            Task task = one(store.importNotification(text, source, receivedAt), "首条通知导入");
            check(store.importNotification(text, source, receivedAt).isEmpty(), "存活任务重复去重");
            String originalKey = keyOf(store, task.id);
            store.delete(task.id);
            check(store.get(task.id) == null && ignored(store, originalKey), "删除自动任务记住原指纹");
            check(store.importNotification(text, source, receivedAt).isEmpty(), "删除后重复通知不再生成任务");
            store.close();
            store = new TaskStore(app, databaseName);
            check(store.importNotification(text, source, receivedAt).isEmpty(), "重新打开数据库仍抑制旧通知");

            Task next = one(store.importNotification(text, source, nextDay), "同文新截止日期允许导入");
            check(next.dueAt != task.dueAt, "消息日期确实产生新的截止时间");
            store.delete(next.id, false);
            next = one(store.importNotification(text, source, nextDay), "定向清理不会新增忽略记录");
            store.delete(next.id, false);

            Task manual = one(store.importText(text, source, receivedAt), "人工重导允许被删除的正文");
            store.delete(manual.id);
            check(ignored(store, originalKey), "人工重导与清理不清除先前的用户忽略决定");
            check(store.importNotification(text, source, receivedAt).isEmpty(), "人工重导后旧通知仍受抑制");

            String editedText = "明天下午3点前提交" + marker + "编辑前作业";
            Task edited = one(store.importNotification(editedText, source, receivedAt), "待编辑通知导入");
            String editedKey = keyOf(store, edited.id);
            edited.title = "已改标题 " + marker;
            edited.source = "用户改过来源 " + marker;
            edited.originalText = "用户改过原文 " + marker;
            edited.dueAt += 2 * 60 * 60 * 1000L;
            store.save(edited);
            check(editedKey.equals(keyOf(store, edited.id)), "编辑保留原始导入指纹");
            store.delete(edited.id);
            check(ignored(store, editedKey), "删除编辑后的任务记住原指纹");
            check(store.importNotification(editedText, source, receivedAt).isEmpty(), "编辑后删除仍抑制旧通知");

            String manualText = "明天下午3点前提交" + marker + "人工粘贴作业";
            Task explicit = one(store.importText(manualText, source, receivedAt), "明确人工导入");
            String manualKey = keyOf(store, explicit.id);
            store.delete(explicit.id);
            check(!ignored(store, manualKey), "人工来源即使显示QQ也不新增忽略记录");
            Task automatic = one(store.importNotification(manualText, source, receivedAt), "人工删除不阻止首次自动导入");
            store.delete(automatic.id, false);
            check(store.importNotification(manualText, "其他应用 · " + marker, receivedAt).isEmpty(), "自动入口拒绝非白名单来源");
            check(store.all().isEmpty(), "仅有测试数据且全部任务已清理");
            return "PASS: schema2→3 无损迁移、严格来源标记、删除后持久抑制、编辑保留原指纹、"
                    + "同文新截止可导入、人工重新导入、定向清理不留新忽略记录\n";
        } finally {
            if (store != null) {
                try {
                    for (Task task : store.all()) store.delete(task.id, false);
                    // Keep a failed calendar cleanup queue recoverable instead of silently dropping it.
                    check(store.pendingCalendarDeletionCount() == 0, "测试日历事件已清理；失败时保留隔离测试库");
                } finally { store.close(); }
            }
            check(app.deleteDatabase(databaseName), "删除本轮隔离数据库及其忽略记录");
        }
    }

    private static void seedVersionTwo(Context app, String name, String marker) {
        try (SQLiteDatabase db = app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)) {
            db.execSQL("CREATE TABLE tasks (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, "
                    + "source TEXT NOT NULL, original_text TEXT NOT NULL, notes TEXT NOT NULL, "
                    + "due_at INTEGER NOT NULL, created_at INTEGER NOT NULL, completed_at INTEGER NOT NULL, "
                    + "calendar_event_id INTEGER NOT NULL DEFAULT -1, completed INTEGER NOT NULL DEFAULT 0, "
                    + "priority INTEGER NOT NULL DEFAULT 2, import_key TEXT UNIQUE)");
            db.execSQL("CREATE INDEX tasks_due ON tasks(completed,due_at)");
            db.execSQL("CREATE TABLE pending_calendar_deletes (event_id INTEGER PRIMARY KEY NOT NULL)");
            db.execSQL("INSERT INTO pending_calendar_deletes(event_id) VALUES(-12345)");
            for (int i = 0; i < sources(marker).length; i++) {
                ContentValues values = new ContentValues();
                values.put("id", marker + "-legacy-" + i);
                values.put("title", "迁移测试 " + marker);
                values.put("source", sources(marker)[i]);
                values.put("original_text", "迁移原文 " + marker);
                values.put("notes", "迁移备注 " + marker);
                values.put("due_at", 0);
                values.put("created_at", 123456L);
                values.put("completed_at", 234567L);
                values.put("calendar_event_id", -1);
                values.put("completed", 1);
                values.put("priority", 3);
                if (i != sources(marker).length - 1) values.put("import_key", marker + "-key-" + i);
                db.insertOrThrow("tasks", null, values);
            }
            db.setVersion(2);
        }
    }

    private static String[] sources(String marker) {
        return new String[]{"QQ", "QQ · " + marker, "微信", "微信 · " + marker,
                "调试通知（模拟消息）", "调试通知（模拟消息） · " + marker,
                "手动输入", "分享导入", "QQ分享", "qq · " + marker, "QQ"};
    }

    private static void checkMigration(TaskStore store, String marker) {
        SQLiteDatabase db = store.getReadableDatabase();
        check(db.getVersion() == 7, "迁移到schema7");
        String[] sources = sources(marker);
        check(store.all().size() == sources.length, "升级不丢任务");
        check(store.pendingCalendarDeletionCount() == 1, "升级保留待删除日历队列");
        try (Cursor cursor = db.rawQuery("SELECT event_id FROM pending_calendar_deletes", null)) {
            check(cursor.moveToFirst() && cursor.getLong(0) == -12345, "删除队列内容不变");
        }
        // This sentinel never referred to a Calendar Provider event.
        db.delete("pending_calendar_deletes", "event_id=?", new String[]{"-12345"});
        try (Cursor cursor = db.rawQuery("SELECT name FROM sqlite_master WHERE type='index' AND name='tasks_due'", null)) {
            check(cursor.moveToFirst(), "升级保留任务索引");
        }
        for (int i = 0; i < sources.length; i++) {
            String id = marker + "-legacy-" + i;
            Task task = store.get(id);
            check(task != null && task.title.equals("迁移测试 " + marker)
                    && task.source.equals(sources[i]) && task.originalText.equals("迁移原文 " + marker)
                    && task.notes.equals("迁移备注 " + marker) && task.dueAt == 0 && task.createdAt == 123456L
                    && task.completedAt == 234567L && task.calendarEventId == -1 && task.completed
                    && task.priority == 3, "升级保留全部任务字段");
            try (Cursor cursor = db.query("tasks", new String[]{"import_key", "notification_import"},
                    "id=?", new String[]{id}, null, null, null)) {
                check(cursor.moveToFirst() && cursor.getInt(1) == (i < 6 ? 1 : 0), "仅严格匹配旧通知来源");
                check(i == sources.length - 1 ? cursor.isNull(0)
                        : (marker + "-key-" + i).equals(cursor.getString(0)), "升级保留原始指纹");
            }
            store.delete(id);
            check(ignored(store, marker + "-key-" + i) == (i < 6), "旧版自动任务删除后也记住原指纹");
        }
    }

    private static String keyOf(TaskStore store, String id) {
        try (Cursor cursor = store.getReadableDatabase().query("tasks", new String[]{"import_key"},
                "id=?", new String[]{id}, null, null, null)) {
            check(cursor.moveToFirst() && !cursor.isNull(0), "导入任务有原始指纹");
            return cursor.getString(0);
        }
    }

    private static boolean ignored(TaskStore store, String key) {
        try (Cursor cursor = store.getReadableDatabase().query("ignored_imports", new String[]{"import_key"},
                "import_key=?", new String[]{key}, null, null, null)) {
            return cursor.moveToFirst();
        }
    }

    private static Task one(List<Task> tasks, String name) {
        check(tasks.size() == 1, name);
        return tasks.get(0);
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
}
