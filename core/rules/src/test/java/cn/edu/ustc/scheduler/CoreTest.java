package cn.edu.ustc.scheduler;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/** Self-contained regression suite: run scripts/test-core.sh; no Android runtime is needed. */
public final class CoreTest {
    private static int assertions;
    private static long now;

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        now = at(2026, 10, 2, 10, 0); // Friday, fixed to avoid depending on the machine clock.
        parserDates();
        parserUncertainty();
        parserNoiseAndLists();
        parserCompletedBackground();
        plannerOrder();
        plannerSummary();
        timeZoneBehavior();
        System.out.println("PASS: " + assertions + " assertions (RuleParser + DailyPlanner)");
    }

    private static void parserDates() {
        due("请于明天下午3点半前提交实验报告", 2026, 10, 3, 15, 30);
        due("后天晚上八点交作业", 2026, 10, 4, 20, 0);
        due("大后天上午九点一刻参加实验", 2026, 10, 5, 9, 15);
        due("明早八点考试", 2026, 10, 3, 8, 0);
        due("今晚八点开会", 2026, 10, 2, 20, 0);
        due("明晚九点三刻完成报告", 2026, 10, 3, 21, 45);
        due("今日23:10提交论文", 2026, 10, 2, 23, 10);
        due("下周一上午9点提交作业", 2026, 10, 5, 9, 0);
        due("本周日中午12点报名截止", 2026, 10, 4, 12, 0);
        due("下下星期二下午两点交作业", 2026, 10, 13, 14, 0);
        due("周五18:00提交材料", 2026, 10, 2, 18, 0);
        due("周一09:00参加考试", 2026, 10, 5, 9, 0);
        due("十月三日晚上八点交作业", 2026, 10, 3, 20, 0);
        due("2027年1月1日上午9点交报告", 2027, 1, 1, 9, 0);
        due("二〇二七年一月一日上午九点交报告", 2027, 1, 1, 9, 0);
        due("2027-01-01 09:00提交报告", 2027, 1, 1, 9, 0);
        due("2027/01/01 09:00提交报告", 2027, 1, 1, 9, 0);
        due("10/03 18:30完成实验", 2026, 10, 3, 18, 30);
        due("10月3号18点20分提交报告", 2026, 10, 3, 18, 20);
        due("10月3号下午18:20提交报告", 2026, 10, 3, 18, 20);
        due("明天凌晨12点交作业", 2026, 10, 3, 0, 0);
        due("3天后下午3点交作业", 2026, 10, 5, 15, 0);
        due("三天内提交报告", 2026, 10, 5, 23, 59);
        due("明天提交作业", 2026, 10, 3, 23, 59);
        due("下周一提交作业", 2026, 10, 5, 23, 59);
        due("明天下午完成实验", 2026, 10, 3, 23, 59);
        due("请于１０月３日１８：３０前提交实验报告", 2026, 10, 3, 18, 30);
        due("原定10月3日下午3点，改为10月4日下午4点提交实验报告", 2026, 10, 4, 16, 0);
        Task defaultTime = one("明天提交作业");
        contains(defaultTime.notes, "原文未给具体时刻，暂按当日23:59提醒，可修改", "date-only default is disclosed");
        contains(one("10月3日提交作业").notes, "未写年份", "assumed year is disclosed");
        Task past = one("10月1日08:00提交报告");
        eq(at(2026, 10, 1, 8, 0), past.dueAt, "past dates do not roll into next year");
        contains(past.notes, "已过去", "past date warning");
        Task result = one("请同学们于10月3日18:30前提交实验报告");
        eq("提交实验报告", result.title, "clean title");
        eq("测试群", result.source, "source retained");
        eq(now, result.createdAt, "injected now is used");
        contains(result.originalText, "10月3日", "original date retained");
    }

    private static void parserUncertainty() {
        undated("尽快提交报告", "未给出明确日期");
        undated("18:00提交报告", "未给出明确日期");
        undated("明天8点交作业", "时刻有歧义");
        undated("明天晚上12点截止提交报告", "时刻有歧义");
        undated("明天上午15点提交报告", "时刻有歧义");
        undated("明天19:90提交报告", "时刻有歧义");
        undated("明天9:3提交报告", "时刻有歧义");
        undated("明天123:00提交报告", "时刻有歧义");
        undated("明天09:30:100提交报告", "时刻有歧义");
        undated("2月30日下午3点提交报告", "无效日期");
        undated("13月1日上午8点提交报告", "无效日期");
        undated("2027年2月29日09:00提交报告", "无效日期");
        undated("今天或者明天交作业", "多个不同日期");
        undated("今天16:00至18:00开会", "时刻有歧义");
        undated("预计明天下午三点交作业", "尚不确定");
        undated("每周五18:00提交报告", "重复安排");
        undated("周末提交报告", "未给出明确日期");
        undated("下个月3日提交报告", "未给出明确日期");
        eq(1, one("紧急提交报告").priority, "explicit urgency");
        eq(3, one("有空阅读论文").priority, "optional priority");
        eq(2, one("明天交作业").priority, "default priority");
    }

    private static void parserNoiseAndLists() {
        for (String noise : Arrays.asList(null, "", "   ", "天气不错", "明天风很大", "这个报告今天写得很好",
                "验证码123456，请于10月3日18:00前填写", "明天报名领取优惠券", "作业已提交，10月3日不用交作业",
                "明天下午3点会议取消", "明天不用参加考试", "你明天交作业吗？", "你明天交作业吗！", "请问什么时候提交报告？", "明天18:00前：", "paddle")) {
            eq(0, RuleParser.extract(noise, "", now).size(), "reject noise: " + noise);
        }
        List<Task> multi = RuleParser.extract("1. 明天提交报告\n2. 后天晚上8点开会；3. 下周一09:00考试", "群通知", now);
        eq(3, multi.size(), "newline and semicolon tasks");
        eq(at(2026, 10, 4, 20, 0), multi.get(1).dueAt, "second task independently dated");
        List<Task> commas = RuleParser.extract("明天下午3点提交报告，后天晚上8点开会", "群通知", now);
        eq(2, commas.size(), "independent dated clauses");
        List<Task> shared = RuleParser.extract("明天18:00前：\n1. 提交报告\n2. 填写问卷", "群通知", now);
        eq(2, shared.size(), "shared temporal heading");
        for (Task task : shared) eq(at(2026, 10, 3, 18, 0), task.dueAt, "shared heading inherited");
        eq(1, RuleParser.extract("明天提交报告\n明天提交报告", "群通知", now).size(), "same extraction deduplicated");
        eq("文本导入", RuleParser.extract("明天提交报告", null, now).get(0).source, "default source");
    }

    private static void parserCompletedBackground() {
        due("已完成初稿，请于明天18:00提交终稿", 2026, 10, 3, 18, 0);
        due("作业已提交，明天18:00参加答辩", 2026, 10, 3, 18, 0);
        due("已完成初稿，明天18:00截止前提交终稿", 2026, 10, 3, 18, 0);
        due("已经报名的同学请于明天18:00提交材料", 2026, 10, 3, 18, 0);
        Task conditional = one("已经报名的同学，请于明天18:00提交材料");
        eq(at(2026, 10, 3, 18, 0), conditional.dueAt, "conditional audience date");
        contains(conditional.originalText, "已经报名的同学", "audience condition retained in original");
        contains(conditional.notes, "适用对象条件", "audience condition requires confirmation");
        eq("提交材料", conditional.title, "completed audience is not part of the new action title");
        for (String closed : Arrays.asList("已完成初稿", "作业已提交，截止时间明天18:00",
                "作业已提交，提交截止时间明天18:00", "已经报名的同学很多",
                "明天18:00提交作业，已提交", "已完成初稿，请明天18:00提交终稿，终稿也已提交",
                "已经报名的同学明天不用再提交材料", "作业已提交，明天18:00不用交作业")) {
            eq(0, RuleParser.extract(closed, "群通知", now).size(), "completed background is not a request: " + closed);
        }
    }

    private static void plannerOrder() {
        Task late = task("逾期", now - 1, 3);
        Task soon = task("快截止", now + 1000, 3);
        Task important = task("同刻高优先级", now + 1000, 1);
        Task next = task("三天内", now + 2 * 86400000L, 1);
        Task distant = task("以后", now + 10 * 86400000L, 1);
        Task unknown = task("待确认", 0, 1);
        Task complete = task("已完成", now - 10000, 1);
        complete.completed = true;
        List<Task> input = new ArrayList<>(Arrays.asList(unknown, complete, distant, soon, next, late, important, null));
        List<Task> actual = DailyPlanner.sorted(input, now);
        eq(Arrays.asList(late, important, soon, next, distant, unknown), actual, "urgency order excludes completed/null");
        eq(unknown, input.get(0), "input is not mutated");
        eq(8, input.size(), "input size preserved");
        eq(0, DailyPlanner.sorted(null, now).size(), "null list safe");
        eq(0, DailyPlanner.sorted(Collections.emptyList(), now).size(), "empty list safe");
    }

    private static void plannerSummary() {
        Task late = task("逾期实验", now - 1, 1);
        Task today = task("今日报告", at(2026, 10, 2, 18, 0), 2);
        Task tomorrow = task("明日会议", at(2026, 10, 3, 18, 0), 2);
        Task unknown = task("没有日期", 0, 3);
        Task done = task("做完的作业", 0, 2);
        done.completed = true;
        done.completedAt = now - 1000;
        Task doneYesterday = task("昨天完成的任务", 0, 2);
        doneYesterday.completed = true;
        doneYesterday.completedAt = at(2026, 10, 1, 23, 59);
        List<Task> tasks = Arrays.asList(late, today, tomorrow, unknown, done, doneYesterday);
        String morning = DailyPlanner.summary(tasks, now, false);
        contains(morning, "今日任务清单", "morning title");
        contains(morning, "已逾期", "overdue highlighted");
        contains(morning, "今日截止", "today section");
        contains(morning, "待确认日期", "unknown deadlines are visible");
        contains(morning, "剩余 4 项", "pending count");
        check(!morning.contains("做完的作业"), "completed is absent in morning plan");
        String gentle = DailyPlanner.summary(tasks, now, false, true);
        contains(gentle, "有 1 项过了截止", "gentle overdue is counted");
        check(!gentle.contains("逾期实验"), "gentle overdue is not listed one by one");
        check(!gentle.contains("已逾期"), "gentle overdue avoids the blaming word");
        contains(gentle, "今日截止", "gentle keeps the other sections");
        eq(morning, DailyPlanner.summary(tasks, now, false, false), "default wording unchanged");
        String evening = DailyPlanner.summary(tasks, now, true);
        contains(evening, "今日已完成（1项）", "daily completion count");
        contains(evening, "做完的作业", "completed today is shown");
        check(!evening.contains("昨天完成的任务"), "yesterday completion not claimed for today");
        contains(evening, "明日计划", "tomorrow plan");
        contains(evening, "明日会议", "tomorrow task");
        contains(evening, "今晚仍需关注", "remaining today not lost in evening");
        contains(DailyPlanner.summary(null, now, false), "没有未完成任务", "empty morning state");
        contains(DailyPlanner.summary(null, now, true), "尚无标记完成", "empty evening doesn't invent completion");
    }

    private static void timeZoneBehavior() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
        long localNow = at(2026, 10, 2, 23, 0);
        Task task = RuleParser.extract("明天09:00提交报告", "timezone test", localNow).get(0);
        eq(at(2026, 10, 3, 9, 0), task.dueAt, "device timezone is respected");
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
    }

    private static Task task(String title, long due, int priority) {
        Task task = new Task();
        task.title = title;
        task.dueAt = due;
        task.priority = priority;
        task.createdAt = now;
        return task;
    }

    private static Task one(String text) {
        List<Task> tasks = RuleParser.extract(text, "测试群", now);
        eq(1, tasks.size(), "single task: " + text);
        return tasks.get(0);
    }

    private static void due(String text, int year, int month, int day, int hour, int minute) {
        Task task = one(text);
        eq(at(year, month, day, hour, minute), task.dueAt, "deadline: " + text + " notes=" + task.notes);
    }

    private static void undated(String text, String note) {
        Task task = one(text);
        eq(0L, task.dueAt, "no invented deadline: " + text);
        contains(task.notes, note, "uncertainty disclosed: " + text);
    }

    private static long at(int year, int month, int day, int hour, int minute) {
        return LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static void eq(Object expected, Object actual, String message) {
        assertions++;
        if (!expected.equals(actual)) throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }

    private static void contains(String actual, String part, String message) { check(actual.contains(part), message + ": " + actual); }
}
