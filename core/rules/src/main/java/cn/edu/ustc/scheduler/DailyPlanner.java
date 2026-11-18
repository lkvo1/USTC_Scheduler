package cn.edu.ustc.scheduler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Ordering for pending tasks on the home and schedule screens. */
public final class DailyPlanner {
    private DailyPlanner() { }
    private static final long DAY = 24L * 60 * 60 * 1000;

    /** Returns a new list; never changes the input list or the tasks. */
    public static List<Task> sorted(List<Task> tasks, long now) {
        List<Task> result = new ArrayList<>();
        if (tasks != null) for (Task task : tasks) if (task != null && !task.completed) result.add(task);
        result.sort(Comparator.comparingInt((Task t) -> urgency(t, now))
                .thenComparingLong(t -> t.dueAt > 0 ? t.dueAt : Long.MAX_VALUE)
                .thenComparingInt(t -> Math.max(1, Math.min(3, t.priority)))
                .thenComparingLong(t -> t.createdAt)
                .thenComparing(t -> t.id == null ? "" : t.id));
        return result;
    }

    private static int urgency(Task task, long now) {
        if (task.dueAt <= 0) return 4;
        if (task.dueAt < now) return 0;
        long remaining = task.dueAt - now;
        if (remaining <= DAY) return 1;
        if (remaining <= 3 * DAY) return 2;
        return 3;
    }
}
