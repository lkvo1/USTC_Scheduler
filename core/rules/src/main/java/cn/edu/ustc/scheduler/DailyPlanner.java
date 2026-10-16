package cn.edu.ustc.scheduler;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Deterministic on-device plans. Completion is taken only from explicit task state. */
public final class DailyPlanner {
    private DailyPlanner() { }
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA);
    private static final DateTimeFormatter DUE = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA);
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

    public static String summary(List<Task> tasks, long now, boolean evening) {
        return summary(tasks, now, evening, false);
    }

    /**
     * With {@code gentleOverdue}, overdue tasks are counted rather than listed one by one, and the
     * wording asks what to do with them instead of blaming (docs/modules/wellbeing.md).
     */
    public static String summary(List<Task> tasks, long now, boolean evening, boolean gentleOverdue) {
        LocalDate today = date(now);
        List<Task> pending = sorted(tasks, now);
        List<Task> overdue = new ArrayList<>();
        List<Task> dueToday = new ArrayList<>();
        List<Task> dueTomorrow = new ArrayList<>();
        List<Task> later = new ArrayList<>();
        List<Task> unknown = new ArrayList<>();
        for (Task task : pending) {
            if (task.dueAt <= 0) unknown.add(task);
            else if (task.dueAt < now) overdue.add(task);
            else if (date(task.dueAt).equals(today)) dueToday.add(task);
            else if (date(task.dueAt).equals(today.plusDays(1))) dueTomorrow.add(task);
            else later.add(task);
        }
        StringBuilder out = new StringBuilder(evening ? "晚间复盘与明日计划 · " : "今日任务清单 · ");
        out.append(today.format(DATE)).append("\n本地规则整理，以已记录的任务和完成状态为准。\n");
        if (evening) {
            List<Task> completedToday = new ArrayList<>();
            if (tasks != null) for (Task task : tasks) {
                if (task != null && task.completed && task.completedAt > 0 && date(task.completedAt).equals(today)) {
                    completedToday.add(task);
                }
            }
            completedToday.sort(Comparator.comparingLong(t -> t.completedAt));
            append(out, "今日已完成（" + completedToday.size() + "项）", completedToday, now, false);
            if (completedToday.isEmpty()) out.append("今天尚无标记完成的任务；如已做完，可回到清单勾选。\n");
            appendOverdue(out, overdue, now, gentleOverdue);
            append(out, "今晚仍需关注", dueToday, now, true);
            append(out, "明日计划", dueTomorrow, now, true);
            if (dueTomorrow.isEmpty()) out.append("明天暂无已记录的截止任务，可从后续安排中选择一项推进。\n");
            append(out, "后续安排", later, now, true);
        } else {
            appendOverdue(out, overdue, now, gentleOverdue);
            append(out, "今日截止", dueToday, now, true);
            append(out, "明日截止，可提前准备", dueTomorrow, now, true);
            append(out, "后续安排", later, now, true);
            if (pending.isEmpty()) out.append("当前没有未完成任务。\n");
            else if (dueToday.isEmpty() && overdue.isEmpty()) out.append("今天暂无已记录的到期任务。\n");
        }
        append(out, "待确认日期", unknown, now, false);
        if (!unknown.isEmpty()) out.append("以上任务尚未设定可靠的截止时间，建议先补充日期。\n");
        if (!pending.isEmpty()) out.append("\n剩余 ").append(pending.size()).append(" 项；完成后请勾选，晚间复盘会据此更新。");
        return out.toString().trim();
    }

    private static void appendOverdue(StringBuilder out, List<Task> overdue, long now, boolean gentle) {
        if (!gentle) {
            append(out, "已逾期，优先处理", overdue, now, true);
            return;
        }
        if (overdue.isEmpty()) return;
        out.append('\n').append("有 ").append(overdue.size()).append(" 项过了截止。打开蜗壳改个时间，或者标成已交。\n");
    }

    private static void append(StringBuilder out, String heading, List<Task> items, long now, boolean includeDue) {
        if (items.isEmpty()) return;
        out.append('\n').append(heading).append('\n');
        int n = 1;
        for (Task task : items) {
            out.append(n++).append(". ").append(task.title == null || task.title.trim().isEmpty() ? "未命名任务" : task.title);
            out.append(" [").append(task.priority == 1 ? "高" : task.priority == 3 ? "低" : "中").append("优先级]");
            if (includeDue && task.dueAt > 0) {
                out.append(" · ").append(Instant.ofEpochMilli(task.dueAt).atZone(ZoneId.systemDefault()).format(DUE));
                if (task.dueAt < now) out.append("，已逾期");
                else if (task.dueAt - now <= 60 * 60 * 1000L) out.append("，1小时内到期");
            }
            out.append('\n');
        }
    }

    private static LocalDate date(long when) {
        return Instant.ofEpochMilli(when).atZone(ZoneId.systemDefault()).toLocalDate();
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
