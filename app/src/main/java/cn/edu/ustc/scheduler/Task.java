package cn.edu.ustc.scheduler;

import java.util.UUID;

/** A task stays useful locally even when calendar or notification access is unavailable. */
public class Task {
    public String id = UUID.randomUUID().toString();
    public String title = "";
    public String source = "";
    public String originalText = "";
    public String notes = "";
    public long dueAt;
    public long createdAt = System.currentTimeMillis();
    public long completedAt;
    public long calendarEventId = -1;
    public boolean completed;
    public int priority = 2;
}
