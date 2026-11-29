package cn.edu.ustc.scheduler;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import cn.edu.ustc.scheduler.feature.task.TaskMatch;
import cn.edu.ustc.scheduler.feature.task.HomeworkMatch;
import cn.edu.ustc.scheduler.feature.task.HomeworkReview;
import cn.edu.ustc.scheduler.feature.campus.CampusTaskMatch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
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
        super(context.getApplicationContext(), databaseName, null, 6);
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
        createImportTracking(db);
        HomeworkImports.create(db);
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
        if (oldVersion < 5) createImportTracking(db);
        if (oldVersion < 6) HomeworkImports.create(db);
    }

    private static void createImportTracking(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE import_aliases (import_key TEXT PRIMARY KEY NOT NULL, task_id TEXT NOT NULL,"
                + " source_title TEXT NOT NULL, source_due INTEGER NOT NULL, source_label TEXT NOT NULL)");
        db.execSQL("CREATE INDEX import_alias_task ON import_aliases(task_id)");
        db.execSQL("CREATE INDEX task_import_due ON tasks(due_at)");
        db.execSQL("CREATE TABLE imported_deliveries (digest TEXT PRIMARY KEY NOT NULL, saved_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX imported_delivery_age ON imported_deliveries(saved_at)");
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
        try (Cursor cursor = getReadableDatabase().query("tasks", null, "homework_waiting=0", null,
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
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT tasks.* FROM tasks WHERE import_key=? "
                + "UNION ALL SELECT t.* FROM tasks t JOIN import_aliases a ON a.task_id=t.id WHERE a.import_key=? LIMIT 1",
                new String[]{key, key})) {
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

    public synchronized void withSyncTransaction(Runnable work) {
        synchronized (WRITE_LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try { work.run(); db.setTransactionSuccessful(); } finally { db.endTransaction(); }
        }
    }

    /** A fresh recorder form may match an existing task. Editing a saved task keeps its identity. */
    public synchronized Task saveFromRecorder(Task task) {
        synchronized (WRITE_LOCK) {
            normalize(task);
            if (get(task.id) == null) {
                Task existing = duplicateLocked(task.title, task.dueAt);
                if (existing != null) return existing;
            }
            return saveLocked(task);
        }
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
                    db.execSQL("INSERT OR IGNORE INTO ignored_imports(import_key,deleted_at) "
                            + "SELECT import_key,? FROM import_aliases WHERE task_id=?", new Object[]{System.currentTimeMillis(), id});
                }
                db.delete("import_aliases", "task_id=?", new String[]{id});
                db.delete("homework_separate", "notice_id=?", new String[]{id});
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
                if (existingId == null && key.startsWith("bb:")) {
                    Task legacy = getExternal(key);
                    if (legacy != null && legacy.importKey != null && !legacy.importKey.contains(":")
                            && HomeworkMatch.isNotice(legacy)) {
                        HomeworkImports.promoteLegacy(db, legacy, key, incoming);
                        existingId = legacy.id;
                    }
                }
                if (existingId == null) {
                    // An independent source can describe a manually entered or previously imported task.
                    // Store the link so withdrawing that source never deletes the original record.
                    try (Cursor alias = db.query("import_aliases", new String[]{"task_id", "source_title", "source_due"},
                            "import_key=?", new String[]{key}, null, null, null)) {
                        if (alias.moveToFirst()) {
                            Task linked = get(alias.getString(0));
                            if (linked != null) {
                                boolean updated = mergeLinked(linked, incoming, alias.getString(1), alias.getLong(2), preserveMissingDeadline);
                                if (!incoming.title.equals(alias.getString(1)) || incoming.dueAt != alias.getLong(2))
                                    linkExternal(db, key, linked.id, incoming);
                                if (updated) result.updated++; else result.unchanged++;
                                continue;
                            }
                        }
                    }
                    Task duplicate = duplicateLocked(incoming.title, incoming.dueAt, key);
                    if (duplicate != null) {
                        linkExternal(db, key, duplicate.id, incoming);
                        if (mergeLinked(duplicate, incoming, incoming.title, incoming.dueAt, preserveMissingDeadline))
                            result.updated++;
                        else result.unchanged++;
                        continue;
                    }
                    if (key.startsWith("repeat:") && CampusTaskMatch.existing(app, incoming.title, incoming.dueAt) != null) {
                        result.unchanged++;
                        continue;
                    }
                    db.delete("import_aliases", "import_key=?", new String[]{key});
                    ContentValues values = values(incoming);
                    values.put("import_key", key);
                    if (key.startsWith("bb:")) values.put("bb_feed_notes", incoming.notes);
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
                String sourceNotes = incoming.notes;
                if (key.startsWith("bb:")) {
                    effectiveDue = HomeworkImports.feedDeadline(db, current, incoming.dueAt, effectiveDue);
                    sourceNotes = HomeworkImports.feedNotes(db, current, incoming.notes);
                }
                boolean finishNow = incoming.completed && !current.completed;
                boolean changed = !current.title.equals(incoming.title) || current.dueAt != effectiveDue
                        || !current.notes.equals(sourceNotes) || finishNow
                        || current.eventDurationMillis != incoming.eventDurationMillis
                        || !current.eventLocation.equals(incoming.eventLocation);
                if (!changed) { result.unchanged++; continue; }
                current.title = incoming.title;
                current.dueAt = effectiveDue;
                current.notes = sourceNotes;
                if (key.equals(incoming.importKey)) current.originalText = incoming.originalText;
                current.eventDurationMillis = incoming.eventDurationMillis;
                current.eventLocation = incoming.eventLocation;
                if (finishNow) { current.completed = true; current.completedAt = System.currentTimeMillis(); }
                saveLocked(current);
                result.updated++;
            }
            if (keys.stream().anyMatch(k -> k != null && k.startsWith("bb:"))) reconcileHomework();
        }
        if (result.added > 0) changed();
        return result;
    }

    /** Decides, from a task's import key, completion and due time, whether {@link #removeExternal} drops it. */
    public interface ExternalFilter {
        boolean remove(String key, boolean completed, long dueAt);
    }

    private static void linkExternal(SQLiteDatabase db, String key, String id, Task incoming) {
        ContentValues alias = new ContentValues();
        alias.put("import_key", key);
        alias.put("task_id", id);
        alias.put("source_title", incoming.title);
        alias.put("source_due", incoming.dueAt);
        alias.put("source_label", incoming.source);
        db.replaceOrThrow("import_aliases", null, alias);
    }

    /** Keep a user's edits and another feed's authority, while following revisions to a matched local deadline. */
    private boolean mergeLinked(Task task, Task incoming, String lastTitle, long lastDue, boolean preserveMissingDeadline) {
        if (!TaskMatch.same(task.title, task.dueAt, lastTitle, lastDue)) return false;
        boolean local = task.importKey == null || !task.importKey.contains(":");
        long due = local && !(preserveMissingDeadline && incoming.dueAt == 0) ? incoming.dueAt : task.dueAt;
        String title = local && task.title.equals(lastTitle) ? incoming.title : task.title;
        long duration = task.eventDurationMillis > 0 ? task.eventDurationMillis : incoming.eventDurationMillis;
        String location = task.eventLocation.isEmpty() ? incoming.eventLocation : task.eventLocation;
        boolean finish = incoming.completed && !task.completed;
        if (!finish && due == task.dueAt && title.equals(task.title) && duration == task.eventDurationMillis
                && location.equals(task.eventLocation)) return false;
        task.title = title;
        task.dueAt = due;
        task.eventDurationMillis = duration;
        task.eventLocation = location;
        if (finish) { task.completed = true; task.completedAt = System.currentTimeMillis(); }
        saveLocked(task);
        return true;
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
            List<String> detached = new ArrayList<>();
            try (Cursor aliases = getReadableDatabase().rawQuery("SELECT a.import_key,t.completed,a.source_due "
                    + "FROM import_aliases a JOIN tasks t ON t.id=a.task_id", null)) {
                while (aliases.moveToNext()) {
                    String key = aliases.getString(0);
                    if (key.startsWith(keyPrefix) && filter.remove(key, aliases.getInt(1) != 0, aliases.getLong(2)))
                        detached.add(key);
                }
            }
            SQLiteDatabase db = getWritableDatabase();
            List<String> unreferenced = new ArrayList<>();
            List<String> promoted = new ArrayList<>();
            db.beginTransaction();
            try {
                for (String key : detached) db.delete("import_aliases", "import_key=?", new String[]{key});
                for (String id : ids) {
                    // The same event may still belong to another feed. Keep its calendar ID and reminders.
                    try (Cursor other = db.query("import_aliases", new String[]{"import_key", "source_label"},
                            "task_id=?", new String[]{id}, null, null, "import_key", "1")) {
                        if (!other.moveToFirst()) { unreferenced.add(id); continue; }
                        String key = other.getString(0);
                        ContentValues owner = new ContentValues();
                        owner.put("import_key", key);
                        owner.put("source", other.getString(1));
                        db.update("tasks", owner, "id=?", new String[]{id});
                        db.delete("import_aliases", "import_key=?", new String[]{key});
                        promoted.add(id);
                    }
                }
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            for (String id : unreferenced) delete(id, false);
            for (String id : promoted) integrate(get(id));
            if (!promoted.isEmpty()) changed();
            return unreferenced.size();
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

    /** Reposted MessagingStyle messages retain their timestamp, even when the judge's wording changes. */
    public static String deliveryKey(String source, String text, long receivedAt) {
        return digest(safe(source) + "\u0000" + receivedAt + "\u0000" + compact(text));
    }

    public synchronized boolean importedDelivery(String key) {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT 1 FROM imported_deliveries WHERE digest=?", new String[]{key})) {
            return cursor.moveToFirst();
        }
    }

    public synchronized int finishDelivery(String key, List<Task> tasks, String text, String source) {
        return finishDelivery(key, tasks, text, source, false);
    }

    public synchronized int finishDelivery(String key, List<Task> tasks, String text, String source, boolean waitingForBb) {
        synchronized (WRITE_LOCK) {
            if (importedDelivery(key)) return 0;
            return insertLocked(tasks, text, source, true, key, waitingForBb).size();
        }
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
        return insertLocked(parsed, boundedText, source, notification, null, false);
    }

    private List<Task> insertLocked(List<Task> parsed, String boundedText, String source, boolean notification, String delivery, boolean waitingForBb) {
        List<Task> inserted = new ArrayList<>();
        HomeworkImports.Changes merges = new HomeworkImports.Changes();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            insertRows(db, parsed, boundedText, source, notification, inserted, waitingForBb);
            if (notification) {
                for (Task task : inserted) {
                    if (HomeworkMatch.isNotice(task)) HomeworkImports.reconcile(db, merges, task.id);
                }
            }
            if (delivery != null) {
                long now = System.currentTimeMillis();
                db.execSQL("INSERT OR IGNORE INTO imported_deliveries(digest,saved_at) VALUES (?,?)", new Object[]{delivery, now});
                db.delete("imported_deliveries", "saved_at<?", new String[]{Long.toString(now - 90L * 86400000L)});
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        if (waitingForBb) inserted.clear();
        inserted.removeIf(task -> merges.getRemoved().stream().anyMatch(old -> old.id.equals(task.id)));
        finishHomeworkChanges(merges);
        for (Task task : inserted) {
            if (!merges.getUpdated().contains(task.id)) integrate(task);
        }
        if (!inserted.isEmpty()) changed();
        return inserted;
    }

    private void insertRows(SQLiteDatabase db, List<Task> parsed, String boundedText, String source, boolean notification,
                            List<Task> inserted, boolean waitingForBb) {
        for (Task task : parsed) {
            if (task == null || inserted.size() >= 100) continue;
            normalize(task);
            if (task.originalText.isEmpty()) task.originalText = boundedText;
            if (task.source.isEmpty()) task.source = safe(source);
            String legacyKey = fingerprint(task);
            String key = legacyKey;
            if (notification && HomeworkMatch.isNotice(task)) {
                // The parser may only return the action sentence. Keep the rest of a single-task message.
                if (parsed.size() == 1 && boundedText.contains(task.originalText)) {
                    task.originalText = boundedText;
                    key = fingerprint(task);
                }
                if (task.dueAt == 0) {
                    // A teacher can send exactly the same undated reminder for next week's assignment.
                    Task legacy = getExternal(key);
                    if (legacy != null && HomeworkMatch.receivedDay(legacy) == HomeworkMatch.receivedDay(task)) continue;
                    key = digest(key + "/" + HomeworkMatch.receivedDay(task));
                }
                if (getExternal(key) != null) continue;
                // BB and chat evidence are matched after insertion against every candidate.
                if (duplicateLocked(task.title, task.dueAt, null, true) != null
                        || CampusTaskMatch.existing(app, task.title, task.dueAt) != null) continue;
            } else if (duplicateLocked(task.title, task.dueAt) != null) continue;
            if (notification) {
                try (Cursor ignored = db.query("ignored_imports", new String[]{"import_key"},
                        "import_key IN (?,?)", new String[]{key, legacyKey}, null, null, null)) {
                    if (ignored.moveToFirst()) continue;
                }
            }
            ContentValues values = values(task);
            values.put("import_key", key);
            values.put("notification_import", notification ? 1 : 0);
            values.put("homework_waiting", waitingForBb ? 1 : 0);
            // SQLite's UNIQUE index also protects against two listener callbacks racing.
            long rowId = db.insertWithOnConflict("tasks", null, values, SQLiteDatabase.CONFLICT_IGNORE);
            if (rowId == -1) continue;
            inserted.add(task);
        }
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
        Task stored = duplicateLocked(title, dueAt, null);
        return stored != null ? stored : CampusTaskMatch.existing(app, title, dueAt);
    }

    private Task duplicateLocked(String title, long dueAt, String externalKey) {
        return duplicateLocked(title, dueAt, externalKey, false);
    }

    private Task duplicateLocked(String title, long dueAt, String externalKey, boolean chatHomework) {
        // Separate IDs within an authoritative feed can be two different classes' same-named assignments.
        String family = externalKey != null && externalKey.contains(":") && !externalKey.startsWith("repeat:")
                ? externalKey.substring(0, externalKey.indexOf(':') + 1) : null;
        long minute = TaskMatch.minute(dueAt);
        String from = String.valueOf(minute * 60_000L);
        String to = String.valueOf(minute == 0 ? 0 : minute * 60_000L + 59_999L);
        try (Cursor cursor = getReadableDatabase().query("tasks", null, "homework_waiting=0 AND due_at BETWEEN ? AND ?",
                new String[]{from, to}, null, null, null)) {
            while (cursor.moveToNext()) {
                Task existing = read(cursor);
                if (chatHomework && ((existing.importKey != null && existing.importKey.startsWith("bb:"))
                        || (cursor.getInt(cursor.getColumnIndexOrThrow("notification_import")) != 0 && HomeworkMatch.isNotice(existing)))) continue;
                if (externalKey != null && externalKey.startsWith("bb:") && HomeworkMatch.isNotice(existing)
                        && cursor.getInt(cursor.getColumnIndexOrThrow("notification_import")) != 0) continue;
                if (!TaskMatch.same(title, dueAt, existing.title, existing.dueAt)) continue;
                if (family != null) {
                    if (existing.importKey != null && existing.importKey.startsWith(family)) continue;
                    try (Cursor other = getReadableDatabase().rawQuery("SELECT 1 FROM import_aliases "
                            + "WHERE task_id=? AND substr(import_key,1,length(?))=? AND import_key<>? LIMIT 1",
                            new String[]{existing.id, family, family, externalKey})) {
                        if (other.moveToFirst()) continue;
                    }
                }
                return existing;
            }
        }
        return null;
    }

    /** Reconcile stored notifications after an upgrade and after the complete BB batch is visible. */
    public synchronized void reconcileHomework() {
        synchronized (WRITE_LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            HomeworkImports.Changes changes = new HomeworkImports.Changes();
            db.beginTransaction();
            try {
                HomeworkImports.reconcile(db, changes, null);
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            if (changes.getRemoved().isEmpty() && changes.getUpdated().isEmpty()) retryCalendarDeletes();
            finishHomeworkChanges(changes);
        }
    }

    public synchronized List<HomeworkReview> homeworkReviews() {
        synchronized (WRITE_LOCK) { return HomeworkImports.reviews(getReadableDatabase(), null); }
    }

    public synchronized boolean resolveHomework(HomeworkReview review, Task selected, boolean noticeTime, boolean rememberGroup) {
        synchronized (WRITE_LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            HomeworkImports.Changes changes = new HomeworkImports.Changes();
            boolean resolved;
            db.beginTransaction();
            try {
                resolved = HomeworkImports.decide(db, review, selected, noticeTime, rememberGroup, changes);
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            finishHomeworkChanges(changes);
            if (resolved && selected == null) changed();
            return resolved;
        }
    }

    private void finishHomeworkChanges(HomeworkImports.Changes changes) {
        if (changes.getRemoved().isEmpty() && changes.getUpdated().isEmpty()) return;
        for (Task notice : changes.getRemoved()) {
            try { ReminderScheduler.cancelCurrent(app, notice); } catch (RuntimeException ignored) { }
        }
        retryCalendarDeletes();
        for (String id : changes.getUpdated()) integrate(get(id));
        changed();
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
        cn.edu.ustc.scheduler.feature.sync.DriveSync.localChange(app);
    }

    private static String fingerprint(Task task) {
        String canonical = compact(task.source) + "\u0000" + compact(task.title) + "\u0000"
                + compact(task.originalText) + "\u0000" + task.dueAt;
        return digest(canonical);
    }

    private static String digest(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte item : digest) result.append(Character.forDigit((item & 0xff) >>> 4, 16))
                    .append(Character.forDigit(item & 0x0f, 16));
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

    static Task read(Cursor cursor) {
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
