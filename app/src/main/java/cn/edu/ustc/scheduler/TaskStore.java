package cn.edu.ustc.scheduler;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** SQLite is the source of truth; external integrations never prevent a local save. */
public final class TaskStore extends SQLiteOpenHelper {
    public static final String ACTION_CHANGED = "cn.edu.ustc.scheduler.TASKS_CHANGED";
    private static final Object WRITE_LOCK = new Object();
    private final Context app;

    public TaskStore(Context context) {
        super(context.getApplicationContext(), "scheduler.db", null, 2);
        app = context.getApplicationContext();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tasks (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, "
                + "source TEXT NOT NULL, original_text TEXT NOT NULL, notes TEXT NOT NULL, "
                + "due_at INTEGER NOT NULL, created_at INTEGER NOT NULL, completed_at INTEGER NOT NULL, "
                + "calendar_event_id INTEGER NOT NULL DEFAULT -1, completed INTEGER NOT NULL DEFAULT 0, "
                + "priority INTEGER NOT NULL DEFAULT 2, import_key TEXT UNIQUE)");
        db.execSQL("CREATE INDEX tasks_due ON tasks(completed,due_at)");
        createDeletionQueue(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) createDeletionQueue(db);
    }

    private static void createDeletionQueue(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS pending_calendar_deletes (event_id INTEGER PRIMARY KEY NOT NULL)");
    }

    public synchronized List<Task> all() {
        List<Task> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("tasks", null, null, null,
                null, null, "completed ASC, CASE WHEN due_at=0 THEN 1 ELSE 0 END, due_at ASC, created_at DESC")) {
            while (cursor.moveToNext()) result.add(read(cursor));
        }
        return result;
    }

    public synchronized Task get(String id) {
        if (id == null) return null;
        try (Cursor cursor = getReadableDatabase().query("tasks", null, "id=?", new String[]{id},
                null, null, null)) {
            return cursor.moveToFirst() ? read(cursor) : null;
        }
    }

    public synchronized Task save(Task task) {
        synchronized (WRITE_LOCK) { return saveLocked(task); }
    }

    private Task saveLocked(Task task) {
        normalize(task);
        SQLiteDatabase db = getWritableDatabase();
        Task previous = get(task.id);
        // A caller may have loaded an older Task before calendar permission was granted.
        if (previous != null) task.calendarEventId = previous.calendarEventId;
        ContentValues values = values(task);
        if (db.update("tasks", values, "id=?", new String[]{task.id}) == 0) {
            db.insertOrThrow("tasks", null, values);
        }
        integrate(task);
        changed();
        return task;
    }

    public synchronized void delete(String id) {
        synchronized (WRITE_LOCK) {
            Task task = get(id);
            if (task == null) return;
            SQLiteDatabase db = getWritableDatabase();
            long eventId = task.calendarEventId;
            db.beginTransaction();
            try {
                if (eventId >= 0) {
                    ContentValues values = new ContentValues();
                    values.put("event_id", eventId);
                    db.insertWithOnConflict("pending_calendar_deletes", null, values, SQLiteDatabase.CONFLICT_IGNORE);
                }
                db.delete("tasks", "id=?", new String[]{id});
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            try { CalendarBridge.delete(app, task); } catch (RuntimeException ignored) { }
            if (eventId >= 0 && task.calendarEventId < 0) {
                db.delete("pending_calendar_deletes", "event_id=?", new String[]{String.valueOf(eventId)});
            }
            try { ReminderScheduler.cancel(app, task); } catch (RuntimeException ignored) { }
            changed();
        }
    }

    public synchronized void setCompleted(String id, boolean completed) {
        synchronized (WRITE_LOCK) {
            Task task = get(id);
            if (task == null || task.completed == completed) return;
            task.completed = completed;
            task.completedAt = completed ? System.currentTimeMillis() : 0;
            saveLocked(task);
        }
    }

    /** Returns only newly inserted tasks. Repeated notification updates are idempotent. */
    public synchronized List<Task> importText(String text, String source) {
        return importText(text, source, System.currentTimeMillis());
    }

    /** Relative dates in a bundled notification are based on the message's own timestamp. */
    public synchronized List<Task> importText(String text, String source, long receivedAt) {
        synchronized (WRITE_LOCK) { return importLocked(text, source, receivedAt); }
    }

    private List<Task> importLocked(String text, String source, long receivedAt) {
        List<Task> inserted = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return inserted;
        String boundedText = text.length() > 32000 ? text.substring(0, 32000) : text;
        List<Task> parsed;
        try { parsed = RuleParser.extract(boundedText, safe(source), receivedAt); }
        catch (RuntimeException invalidText) { return inserted; }
        if (parsed == null) return inserted;
        SQLiteDatabase db = getWritableDatabase();
        for (Task task : parsed) {
            if (task == null || inserted.size() >= 100) continue;
            normalize(task);
            if (task.originalText.isEmpty()) task.originalText = boundedText;
            if (task.source.isEmpty()) task.source = safe(source);
            ContentValues values = values(task);
            values.put("import_key", fingerprint(task));
            // SQLite's UNIQUE index also protects against two listener callbacks racing.
            long rowId = db.insertWithOnConflict("tasks", null, values, SQLiteDatabase.CONFLICT_IGNORE);
            if (rowId == -1) continue;
            integrate(task);
            inserted.add(task);
        }
        if (!inserted.isEmpty()) changed();
        return inserted;
    }

    /** Call after granting calendar or exact-alarm access and after changing reminder settings. */
    public synchronized void refreshIntegrations() {
        synchronized (WRITE_LOCK) {
            retryCalendarDeletes();
            for (Task task : all()) integrate(task);
            try { ReminderScheduler.scheduleDaily(app); } catch (RuntimeException ignored) { }
            changed();
        }
    }

    public synchronized int pendingCalendarDeletionCount() {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM pending_calendar_deletes", null)) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }

    private void retryCalendarDeletes() {
        if (!CalendarBridge.hasPermission(app)) return;
        List<Long> pending = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("pending_calendar_deletes", new String[]{"event_id"},
                null, null, null, null, null)) {
            while (cursor.moveToNext()) pending.add(cursor.getLong(0));
        }
        for (long eventId : pending) {
            Task deleted = new Task();
            deleted.calendarEventId = eventId;
            try { CalendarBridge.delete(app, deleted); } catch (RuntimeException ignored) { }
            if (deleted.calendarEventId < 0) getWritableDatabase().delete("pending_calendar_deletes",
                    "event_id=?", new String[]{String.valueOf(eventId)});
        }
    }

    private void integrate(Task task) {
        long previousCalendarId = task.calendarEventId;
        try { CalendarBridge.sync(app, task); } catch (RuntimeException ignored) { }
        if (task.calendarEventId != previousCalendarId) {
            ContentValues values = new ContentValues();
            values.put("calendar_event_id", task.calendarEventId);
            getWritableDatabase().update("tasks", values, "id=?", new String[]{task.id});
        }
        try { ReminderScheduler.schedule(app, task); } catch (RuntimeException ignored) { }
    }

    private void changed() {
        app.sendBroadcast(new Intent(ACTION_CHANGED).setPackage(app.getPackageName()));
    }

    private static String fingerprint(Task task) {
        String canonical = compact(task.source) + "\u0000" + compact(task.title) + "\u0000"
                + compact(task.originalText) + "\u0000" + task.dueAt;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte item : digest) result.append(String.format(Locale.ROOT, "%02x", item & 0xff));
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static String compact(String value) { return safe(value).trim().replaceAll("\\s+", " "); }
    private static String safe(String value) { return value == null ? "" : value; }

    private static void normalize(Task task) {
        if (task == null) throw new IllegalArgumentException("任务不能为空");
        if (task.id == null || task.id.isEmpty()) task.id = UUID.randomUUID().toString();
        task.title = safe(task.title).trim();
        if (task.title.isEmpty()) task.title = "待确认任务";
        task.source = safe(task.source);
        task.originalText = safe(task.originalText);
        task.notes = safe(task.notes);
        task.priority = Math.max(1, Math.min(3, task.priority));
        task.dueAt = Math.max(0, task.dueAt);
        if (task.createdAt <= 0) task.createdAt = System.currentTimeMillis();
        if (!task.completed) task.completedAt = 0;
        else if (task.completedAt <= 0) task.completedAt = System.currentTimeMillis();
    }

    private static ContentValues values(Task task) {
        ContentValues values = new ContentValues();
        values.put("id", task.id);
        values.put("title", task.title);
        values.put("source", task.source);
        values.put("original_text", task.originalText);
        values.put("notes", task.notes);
        values.put("due_at", task.dueAt);
        values.put("created_at", task.createdAt);
        values.put("completed_at", task.completedAt);
        values.put("calendar_event_id", task.calendarEventId);
        values.put("completed", task.completed ? 1 : 0);
        values.put("priority", task.priority);
        return values;
    }

    private static Task read(Cursor cursor) {
        Task task = new Task();
        task.id = cursor.getString(cursor.getColumnIndexOrThrow("id"));
        task.title = cursor.getString(cursor.getColumnIndexOrThrow("title"));
        task.source = cursor.getString(cursor.getColumnIndexOrThrow("source"));
        task.originalText = cursor.getString(cursor.getColumnIndexOrThrow("original_text"));
        task.notes = cursor.getString(cursor.getColumnIndexOrThrow("notes"));
        task.dueAt = cursor.getLong(cursor.getColumnIndexOrThrow("due_at"));
        task.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        task.completedAt = cursor.getLong(cursor.getColumnIndexOrThrow("completed_at"));
        task.calendarEventId = cursor.getLong(cursor.getColumnIndexOrThrow("calendar_event_id"));
        task.completed = cursor.getInt(cursor.getColumnIndexOrThrow("completed")) != 0;
        task.priority = cursor.getInt(cursor.getColumnIndexOrThrow("priority"));
        return task;
    }
}
