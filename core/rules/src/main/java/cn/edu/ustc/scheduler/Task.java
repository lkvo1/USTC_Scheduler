package cn.edu.ustc.scheduler;

import java.util.UUID;

/** A task stays useful locally even when calendar or notification access is unavailable. */
public class Task {
    public String id = UUID.randomUUID().toString();
    public String title = "";
    public String source = "";
    public String originalText = "";
    public String notes = "";
    /** External identity read from SQLite; used to match a campus block to its task. */
    public String importKey;
    public String eventLocation = "";
    public long eventDurationMillis;
    public long dueAt;
    public long createdAt = System.currentTimeMillis();
    public long completedAt;
    public long calendarEventId = -1;
    public boolean completed;
    public int priority = 2;
}
