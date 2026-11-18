package cn.edu.ustc.scheduler;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import cn.edu.ustc.scheduler.feature.task.TaskMatch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/** SQLite is the source of truth; external integrations never prevent a local save. */
public final class TaskStore extends SQLiteOpenHelper {
    public static final String ACTION_CHANGED = "cn.edu.ustc.scheduler.TASKS_CHANGED";
    private static final Object WRITE_LOCK = new Object();
    private final Context app;

    public TaskStore(Context context) {
        this(context, "scheduler.db");
    }

    // Package-private so debug checks can exercise upgrades without touching the user's database.
    TaskStore(Context context, String databaseName) {
        super(context.getApplicationContext(), databaseName, null, 4);
        app = context.getApplicationContext();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tasks (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, "
                + "source TEXT NOT NULL, original_text TEXT NOT NULL, notes TEXT NOT NULL, "
                + "due_at INTEGER NOT NULL, created_at INTEGER NOT NULL, completed_at INTEGER NOT NULL, "
                + "calendar_event_id INTEGER NOT NULL DEFAULT -1, completed INTEGER NOT NULL DEFAULT 0, "
                + "priority INTEGER NOT NULL DEFAULT 2, import_key TEXT UNIQUE, "
                + "notification_import INTEGER NOT NULL DEFAULT 0, event_duration INTEGER NOT NULL DEFAULT 0, "
                + "event_location TEXT NOT NULL DEFAULT '')");
        db.execSQL("CREATE INDEX tasks_due ON tasks(completed,due_at)");
        createDeletionQueue(db);
        createIgnoredImports(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) createDeletionQueue(db);
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE tasks ADD COLUMN notification_import INTEGER NOT NULL DEFAULT 0");
            createIgnoredImports(db);
            // Schema 2 did not record the import channel. These were the listener's source labels.
            db.execSQL("UPDATE tasks SET notification_import=1 WHERE import_key IS NOT NULL AND "
                    + "(source='QQ' OR source GLOB 'QQ · *' OR source='微信' OR source GLOB '微信 · *' "
                    + "OR source='调试通知（模拟消息）' OR source GLOB '调试通知（模拟消息） · *')");
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE tasks ADD COLUMN event_duration INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE tasks ADD COLUMN event_location TEXT NOT NULL DEFAULT ''");
        }
    }

    private static void createDeletionQueue(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS pending_calendar_deletes (event_id INTEGER PRIMARY KEY NOT NULL)");
    }

    private static void createIgnoredImports(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS ignored_imports "
                + "(import_key TEXT PRIMARY KEY NOT NULL, deleted_at INTEGER NOT NULL)");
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

    /** Looks up the locally editable task for an external source's stable import key. */
    public synchronized Task getExternal(String key) {
        if (key == null || key.isEmpty()) return null;
        try (Cursor cursor = getReadableDatabase().query("tasks", null, "import_key=?", new String[]{key},
                null, null, null)) {
            return cursor.moveToFirst() ? read(cursor) : null;
        }
    }

    /** Attach the old manually added activity to the feed without changing its task ID or path links. */
    public synchronized void adoptPathActivity(String key, String title, long start, String source, boolean honorDeletions) {
        synchronized (WRITE_LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            if (getExternal(key) != null) return;
            if (honorDeletions) {
                try (Cursor ignored = db.query("ignored_imports", new String[]{"import_key"}, "import_key=?",
                        new String[]{key}, null, null, null)) {
                    if (ignored.moveToFirst()) return;
                }
            }
            try (Cursor rows = db.query("tasks", new String[]{"id"},
                    "import_key IS NULL AND source=? AND title=? AND due_at=?",
                    new String[]{"去向规划", title, String.valueOf(start)}, null, null, "created_at ASC", "1")) {
                if (!rows.moveToFirst()) return;
                ContentValues values = new ContentValues();
                values.put("import_key", key);
                values.put("notification_import", 1);
                values.put("source", source);
                db.update("tasks", values, "id=?", new String[]{rows.getString(0)});
            }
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
        delete(id, true);
    }

    /**
     * Test/demo cleanup and {@link #removeExternal} skip remembering this deletion; existing user
     * decisions are retained.
     */
    public synchronized void delete(String id, boolean rememberImported) {
        synchronized (WRITE_LOCK) {
            Task task = get(id);
            if (task == null) return;
            SQLiteDatabase db = getWritableDatabase();
            long eventId = task.calendarEventId;
            db.beginTransaction();
            try {
                if (rememberImported) {
                    try (Cursor cursor = db.query("tasks", new String[]{"import_key", "notification_import"},
                            "id=?", new String[]{id}, null, null, null)) {
                        if (cursor.moveToFirst() && !cursor.isNull(0) && cursor.getInt(1) != 0) {
                            ContentValues ignored = new ContentValues();
                            // Read the stored key: a user may have edited every visible task field.
                            ignored.put("import_key", cursor.getString(0));
                            ignored.put("deleted_at", System.currentTimeMillis());
                            db.insertWithOnConflict("ignored_imports", null, ignored, SQLiteDatabase.CONFLICT_IGNORE);
                        }
                    }
                }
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
            try { ReminderScheduler.cancelCurrent(app, task); } catch (RuntimeException ignored) { }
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

    /** Explicit user import. Returns newly inserted tasks and permits previously deleted text. */
    public synchronized List<Task> importText(String text, String source) {
        return importText(text, source, System.currentTimeMillis());
    }

    public synchronized List<Task> importText(String text, String source, long receivedAt) {
        synchronized (WRITE_LOCK) { return importLocked(text, source, receivedAt, false); }
    }

    /**
     * Explicit user import of tasks a judge already extracted from pasted or shared text, so the
     * saved tasks are exactly the previewed ones. Like {@link #importText}, deleted text may return.
     */
    public synchronized List<Task> importParsedText(List<Task> parsed, String text, String source) {
        if (parsed == null || text == null || text.trim().isEmpty()) return new ArrayList<>();
        String boundedText = text.length() > 32000 ? text.substring(0, 32000) : text;
        synchronized (WRITE_LOCK) { return insertLocked(parsed, boundedText, source, false); }
    }

    /** Automatic listener import; relative dates use the original message's timestamp. */
    public synchronized List<Task> importNotification(String text, String source, long receivedAt) {
        if (!notificationSource(source)) return new ArrayList<>();
        synchronized (WRITE_LOCK) { return importLocked(text, source, receivedAt, true); }
    }

    private static boolean notificationSource(String source) {
        return hasSourceLabel(source, "QQ") || hasSourceLabel(source, "微信")
                || (BuildConfig.DEBUG && hasSourceLabel(source, "调试通知（模拟消息）"));
    }

    private static boolean hasSourceLabel(String source, String label) {
        return label.equals(source) || (source != null && source.startsWith(label + " · "));
    }

    /** What {@link #upsertExternal} did. */
    public static final class ExternalSync {
        public int added, updated, unchanged, skipped;
    }

    /**
     * Upserts tasks from an external source (BB assignments) keyed by a stable id ({@code keys})
     * instead of a content fingerprint, so a changed due date updates the task rather than adding
     * a second one. A task the user deleted is remembered in ignored_imports and not re-added (see
     * the overload with honorDeletions for sources that should win over a deletion). When
     * the source says an item is finished the task is marked completed; a task the user completed
     * by hand stays completed.
     */
    public synchronized ExternalSync upsertExternal(List<Task> tasks, List<String> keys) {
        return upsertExternal(tasks, keys, false);
    }

    /**
     * When the source has no deadline, optionally retain the user's current local deadline.
     * A positive source deadline remains authoritative. Read and merge under the shared write
     * lock so an earlier source snapshot cannot erase a date saved through another store.
     */
    public synchronized ExternalSync upsertExternal(List<Task> tasks, List<String> keys,
                                                    boolean preserveMissingDeadline) {
        return upsertExternal(tasks, keys, preserveMissingDeadline, true);
    }

    /**
     * With {@code honorDeletions} false the source is the authority: a task the user deleted comes
     * back while the source still lists it, and its ignored_imports entry is dropped. Marking the
     * task completed is then the way to stop reminders, since a sync never reopens it.
     */
    public synchronized ExternalSync upsertExternal(List<Task> tasks, List<String> keys,
                                                    boolean preserveMissingDeadline, boolean honorDeletions) {
        ExternalSync result = new ExternalSync();
        synchronized (WRITE_LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            for (int i = 0; i < tasks.size() && i < keys.size(); i++) {
                Task incoming = tasks.get(i);
                String key = keys.get(i);
                if (incoming == null || key == null || key.isEmpty()) continue;
                if (honorDeletions) {
                    try (Cursor ignored = db.query("ignored_imports", new String[]{"import_key"}, "import_key=?", new String[]{key}, null, null, null)) {
                        if (ignored.moveToFirst()) { result.skipped++; continue; }
                    }
                } else {
                    db.delete("ignored_imports", "import_key=?", new String[]{key});
                }
                String existingId = null;
                try (Cursor cursor = db.query("tasks", new String[]{"id"}, "import_key=?", new String[]{key}, null, null, null)) {
                    if (cursor.moveToFirst()) existingId = cursor.getString(0);
                }
                normalize(incoming);
                if (existingId == null) {
                    ContentValues values = values(incoming);
                    values.put("import_key", key);
                    values.put("notification_import", 1);
                    if (db.insertWithOnConflict("tasks", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1) continue;
                    integrate(incoming);
                    result.added++;
                    continue;
                }
                Task current = get(existingId);
                if (current == null) continue;
                long effectiveDue = preserveMissingDeadline && incoming.dueAt == 0
                        ? current.dueAt : incoming.dueAt;
                boolean finishNow = incoming.completed && !current.completed;
                boolean changed = !current.title.equals(incoming.title) || current.dueAt != effectiveDue
                        || !current.notes.equals(incoming.notes) || finishNow
                        || current.eventDurationMillis != incoming.eventDurationMillis
                        || !current.eventLocation.equals(incoming.eventLocation);
                if (!changed) { result.unchanged++; continue; }
                current.title = incoming.title;
                current.dueAt = effectiveDue;
                current.notes = incoming.notes;
                if (key.equals(incoming.importKey)) current.originalText = incoming.originalText;
                current.eventDurationMillis = incoming.eventDurationMillis;
                current.eventLocation = incoming.eventLocation;
                if (finishNow) { current.completed = true; current.completedAt = System.currentTimeMillis(); }
                saveLocked(current);
                result.updated++;
            }
        }
        if (result.added > 0) changed();
        return result;
    }

    /** Decides, from a task's import key, completion and due time, whether {@link #removeExternal} drops it. */
    public interface ExternalFilter {
        boolean remove(String key, boolean completed, long dueAt);
    }

    /**
     * Removes tasks imported under {@code keyPrefix} that {@code filter} picks, e.g. BB assignments
     * the source no longer lists. Unlike a user's delete the keys are not remembered in
     * ignored_imports, so an item that shows up again is imported again. Calendar events and
     * reminders go with the task. Returns how many tasks were removed.
     */
    public synchronized int removeExternal(String keyPrefix, ExternalFilter filter) {
        synchronized (WRITE_LOCK) {
            List<String> ids = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().query("tasks", new String[]{"id", "import_key", "completed", "due_at"},
                    "import_key IS NOT NULL", null, null, null, null)) {
                while (cursor.moveToNext()) {
                    String key = cursor.getString(1);
                    if (key.startsWith(keyPrefix) && filter.remove(key, cursor.getInt(2) != 0, cursor.getLong(3))) {
                        ids.add(cursor.getString(0));
                    }
                }
            }
            for (String id : ids) delete(id, false);
            return ids.size();
        }
    }

    /**
     * Automatic listener import of tasks another judge already extracted (keyword rules, AI or Jev).
     * Dedupe, deletion suppression, calendar and reminders work exactly as for rule imports.
     */
    public synchronized List<Task> importParsedNotification(List<Task> parsed, String text, String source) {
        // Any app the user chose to listen to may appear here, so the source label is not restricted to QQ/WeChat.
        if (parsed == null || text == null || text.trim().isEmpty() || source == null || source.trim().isEmpty()) return new ArrayList<>();
        String boundedText = text.length() > 32000 ? text.substring(0, 32000) : text;
        synchronized (WRITE_LOCK) { return insertLocked(parsed, boundedText, source, true); }
    }

    private List<Task> importLocked(String text, String source, long receivedAt, boolean notification) {
        List<Task> inserted = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return inserted;
        String boundedText = text.length() > 32000 ? text.substring(0, 32000) : text;
        List<Task> parsed;
        try { parsed = RuleParser.extract(boundedText, safe(source), receivedAt); }
        catch (RuntimeException invalidText) { return inserted; }
        if (parsed == null) return inserted;
        return insertLocked(parsed, boundedText, source, notification);
    }

    private List<Task> insertLocked(List<Task> parsed, String boundedText, String source, boolean notification) {
        List<Task> inserted = new ArrayList<>();
        SQLiteDatabase db = getWritableDatabase();
        for (Task task : parsed) {
            if (task == null || inserted.size() >= 100) continue;
            normalize(task);
            if (task.originalText.isEmpty()) task.originalText = boundedText;
            if (task.source.isEmpty()) task.source = safe(source);
            // The same task at the same time is already here (from another group, a paste or BB): keep one.
            if (duplicateLocked(task.title, task.dueAt) != null) continue;
            String key = fingerprint(task);
            if (notification) {
                try (Cursor ignored = db.query("ignored_imports", new String[]{"import_key"},
                        "import_key=?", new String[]{key}, null, null, null)) {
                    if (ignored.moveToFirst()) continue;
                }
            }
            ContentValues values = values(task);
            values.put("import_key", key);
            values.put("notification_import", notification ? 1 : 0);
            // SQLite's UNIQUE index also protects against two listener callbacks racing.
            long rowId = db.insertWithOnConflict("tasks", null, values, SQLiteDatabase.CONFLICT_IGNORE);
            if (rowId == -1) continue;
            integrate(task);
            inserted.add(task);
        }
        if (!inserted.isEmpty()) changed();
        return inserted;
    }

    /**
     * An existing task, done or not, that {@code candidate} would duplicate: the same deadline to the
     * minute and the same title by {@link TaskMatch}. Imports skip such tasks; the extraction preview
     * marks them.
     */
    public synchronized Task findDuplicate(Task candidate) {
        if (candidate == null) return null;
        synchronized (WRITE_LOCK) { return duplicateLocked(safe(candidate.title).trim(), Math.max(0, candidate.dueAt)); }
    }

    private Task duplicateLocked(String title, long dueAt) {
        long minute = TaskMatch.minute(dueAt);
        String from = String.valueOf(minute * 60_000L);
        String to = String.valueOf(minute == 0 ? 0 : minute * 60_000L + 59_999L);
        try (Cursor cursor = getReadableDatabase().query("tasks", null, "due_at BETWEEN ? AND ?",
                new String[]{from, to}, null, null, null)) {
            while (cursor.moveToNext()) {
                Task existing = read(cursor);
                if (TaskMatch.same(title, dueAt, existing.title, existing.dueAt)) return existing;
            }
        }
        return null;
    }

    /** Call after granting calendar or exact-alarm access and after changing reminder settings. */
    public synchronized void refreshIntegrations() {
        synchronized (WRITE_LOCK) {
            retryCalendarDeletes();
            for (Task task : all()) integrate(task);
            changed();
        }
    }

    /** Read and use a task atomically with save/complete/delete, including across store instances. */
    synchronized void withCurrentTask(String id, Consumer<Task> action) {
        synchronized (WRITE_LOCK) { action.accept(get(id)); }
    }

    /** Returns whether the task still exists; a missing/completed task cannot regain an alarm. */
    public synchronized boolean rescheduleReminder(String id) {
        if (id == null || id.isEmpty()) return false;
        synchronized (WRITE_LOCK) {
            Task current = get(id);
            if (current == null) {
                Task deleted = new Task();
                deleted.id = id;
                ReminderScheduler.cancelCurrent(app, deleted);
                return false;
            }
            ReminderScheduler.scheduleCurrent(app, current);
            return true;
        }
    }

    /** The initial list supplies IDs only; each task is re-read under the shared write lock. */
    public void rescheduleReminders() {
        for (Task task : all()) {
            try { rescheduleReminder(task.id); } catch (RuntimeException ignored) { }
        }
    }

    static void requireWriteLock() {
        if (!Thread.holdsLock(WRITE_LOCK)) throw new IllegalStateException("Task reminder requires current store state");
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
        try { ReminderScheduler.scheduleCurrent(app, task); } catch (RuntimeException ignored) { }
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
        task.eventLocation = safe(task.eventLocation);
        task.eventDurationMillis = Math.max(0, task.eventDurationMillis);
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
        values.put("event_duration", task.eventDurationMillis);
        values.put("event_location", task.eventLocation);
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
        task.importKey = cursor.getString(cursor.getColumnIndexOrThrow("import_key"));
        task.eventLocation = cursor.getString(cursor.getColumnIndexOrThrow("event_location"));
        task.eventDurationMillis = cursor.getLong(cursor.getColumnIndexOrThrow("event_duration"));
        task.dueAt = cursor.getLong(cursor.getColumnIndexOrThrow("due_at"));
        task.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        task.completedAt = cursor.getLong(cursor.getColumnIndexOrThrow("completed_at"));
        task.calendarEventId = cursor.getLong(cursor.getColumnIndexOrThrow("calendar_event_id"));
        task.completed = cursor.getInt(cursor.getColumnIndexOrThrow("completed")) != 0;
        task.priority = cursor.getInt(cursor.getColumnIndexOrThrow("priority"));
        return task;
    }
}
