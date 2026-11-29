package cn.edu.ustc.scheduler;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.view.accessibility.AccessibilityNodeInfo;

import cn.edu.ustc.scheduler.feature.recurring.RecurringRule;
import cn.edu.ustc.scheduler.feature.recurring.RecurringTasks;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Debug-only black-box form checks. All tested writes originate from actual UI actions. The task
 * dialogs are Compose (feature/task/TaskDialogs): each opens its own window, which becomes the
 * active window searched here; buttons are found by their text, the title field by its test tag.
 */
@SuppressWarnings("deprecation")
public final class UiChecks {
    private static final long STEP_TIMEOUT_MS = 15000;
    private static final long POLL_MS = 120;
    private static final String PACKAGE = "cn.edu.ustc.scheduler";
    private static final String MANUAL_SOURCE = "手动记录";
    private static final String TEXT_SOURCE = "文字识别";
    private static final String SHARE_SOURCE = "分享文字";
    private static final String REPEAT_SOURCE = RecurringTasks.SOURCE;
    // The task form shows a set deadline as two fields, described "截止日期：10月20日 周二" and "截止时间：18:00".
    private static final DateTimeFormatter FORM_DATE = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA);
    // Compose test tags, reported as view ids by TaskDialogs' forms.
    private static final String TITLE_FIELD = "task_title";
    private static final String TEXT_FIELD = "analysis_text";

    private UiChecks() { }

    public static String run(Instrumentation instrumentation) throws Exception {
        return new CheckRun(instrumentation).execute();
    }

    private interface NodeMatch { boolean matches(AccessibilityNodeInfo node); }
    private interface Condition { boolean ready() throws Exception; }
    private static final class UiFailure extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        UiFailure(String message) { super(message); }
    }

    private static final class CheckRun {
        final Instrumentation instrumentation;
        final Context context;
        final String manualMarker = "UI测试" + UUID.randomUUID();
        final String textMarker = "UI测试" + UUID.randomUUID();
        final String shareMarker = "UI测试" + UUID.randomUUID();
        final String processMarker = "UI测试" + UUID.randomUUID();
        final String repeatMarker = "UI测试" + UUID.randomUUID();
        final Set<String> ownedIds = new LinkedHashSet<>();
        final StringBuilder report = new StringBuilder();
        UiAutomation automation;
        TaskStore store;
        int oldAccessibilityFlags;
        boolean flagsChanged;
        boolean triageSwitched;
        String step = "初始化";

        CheckRun(Instrumentation instrumentation) {
            this.instrumentation = instrumentation;
            context = instrumentation.getTargetContext();
        }

        String execute() throws Exception {
            Exception failure = null;
            try {
                if (!CalendarBridge.hasPermission(context)) {
                    throw new UiFailure("需要预先授予主应用日历权限；测试不会自动授权");
                }
                store = new TaskStore(context);
                automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
                AccessibilityServiceInfo info = automation.getServiceInfo();
                if (info == null) throw new UiFailure("UiAutomation 无障碍连接不可用");
                oldAccessibilityFlags = info.flags;
                info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                automation.setServiceInfo(info);
                flagsChanged = true;
                restoredScheduleOffsets();
                manualFormFlow();
                monthReturnFlow();
                step = "临时改用关键词规则";
                triageSwitched = true;
                TriageDebugChecks.useKeywordRules(context);
                textFormFlow();
                shareFlow();
                selectedTextFlow();
                repeatingFlow();
            } catch (Exception error) {
                failure = new Exception("UI 回归失败 [" + step + "]：" + safeReason(error), error);
            } finally {
                if (triageSwitched) {
                    try {
                        TriageDebugChecks.restore(context);
                    } catch (RuntimeException restoreError) {
                        if (failure == null) failure = new Exception("UI 回归未能恢复任务识别方式；可再跑 triage_restore 阶段", restoreError);
                        else failure.addSuppressed(restoreError);
                    }
                }
                try {
                    cleanup();
                } catch (Exception cleanupError) {
                    if (failure == null) failure = new Exception("UI 回归清理失败：仅处理本轮 UUID 与指定来源任务", cleanupError);
                    else failure.addSuppressed(cleanupError);
                }
                if (automation != null && flagsChanged) {
                    try {
                        AccessibilityServiceInfo info = automation.getServiceInfo();
                        if (info != null) {
                            info.flags = oldAccessibilityFlags;
                            automation.setServiceInfo(info);
                        }
                    } catch (RuntimeException ignored) { /* The instrumentation session may already be disconnecting. */ }
                }
                if (store != null) store.close();
            }
            if (failure != null) throw failure;
            report.append("PASS: UI 回归完成；仅清理本轮手动/文字/分享/重复测试任务，不读真实聊天\n");
            return report.toString();
        }

        void manualFormFlow() throws Exception {
            step = "启动主界面";
            Intent launch = new Intent(context, MainActivity.class)
                    .setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(launch);
            tap(description("日程"), "日程页签", false);
            select(text("清单"), "清单视图", false);
            select(text("待完成"), "待完成筛选", true);
            tap(description("添加任务"), "添加按钮", false);
            awaitNode(text("记录任务"), "新建任务表单", false);

            step = "填写手动任务";
            String title = manualMarker + "手动报告";
            setText(resource(TITLE_FIELD), title, "任务名称输入框");

            select(text("AI 处理日程"), "切换到 AI 处理日程", false);
            awaitNode(text("粘贴通知"), "默认打开文字处理", false);
            select(text("图片处理"), "切换到图片处理", false);
            awaitNode(node -> text("选择图片并识别").matches(node) || text("设置图片模型").matches(node), "选图或设置模型", false);
            AccessibilityNodeInfo field = find(AccessibilityNodeInfo::isEditable);
            if (field != null) { field.recycle(); throw new UiFailure("图片日程页仍有输入框"); }
            tap(text("查看识别记录"), "查看识别记录", true);
            awaitNode(text("最近的识别记录"), "分析表单内的识别历史", true);
            select(text("手动日程"), "切回手动日程", true);
            tap(text("重复任务"), "开启重复任务", false);
            awaitNode(node -> resource("repeat_title").matches(node) && title.equals(chars(node.getText())), "重复任务沿用名称", true);
            tap(text("重复任务"), "切回单次任务", false);
            awaitNode(resource(TITLE_FIELD), "单次任务表单", true);

            step = "确认默认明天18:00";
            LocalDate expectedDate = LocalDate.now().plusDays(1);
            long expectedDue = expectedDate.atTime(18, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            tap(text("选择截止日期与时间"), "日期时间入口", true);
            awaitNode(text("选择截止日期"), "日期选择器", false);
            tap(text("确定"), "确认默认日期", false);
            awaitNode(text("选择截止时间"), "时间选择器", false);
            tap(text("确定"), "确认默认18:00", false);
            awaitNode(description("截止日期：" + expectedDate.format(FORM_DATE)), "表单里的明天", false);
            awaitNode(description("截止时间：18:00"), "表单里的18:00", false);
            tap(text("保存"), "保存手动任务", false);

            step = "验证手动保存与真实日历";
            Task created = awaitTask(manualMarker, MANUAL_SOURCE, title, false, true);
            if (created.dueAt != expectedDue) throw new UiFailure("保存的默认截止时间不是本地明天18:00");
            assertCalendar(created, title);
            String taskId = created.id;
            report.append("PASS: UI 新建、填写标题、确认默认明天18:00、保存及真实日历事件\n");

            step = "通过详情编辑标题";
            tap(description("日程详情：" + title), "本轮手动任务详情", true);
            tap(text("编辑"), "详情编辑按钮", false);
            awaitNode(text("编辑日程"), "编辑任务表单", false);
            String editedTitle = manualMarker + "已编辑报告";
            setText(resource(TITLE_FIELD), editedTitle, "编辑任务名称");
            tap(text("保存"), "保存编辑", false);
            Task edited = awaitTask(manualMarker, MANUAL_SOURCE, editedTitle, false, true);
            if (!taskId.equals(edited.id)) throw new UiFailure("编辑操作错误地生成了另一项任务");
            assertCalendar(edited, editedTitle);
            report.append("PASS: UI 编辑标题，原任务 ID 与系统日历保持同步\n");

            step = "通过列表完成任务";
            tap(description("完成任务：" + editedTitle), "本轮任务完成控件", true);
            await("任务完成状态", () -> {
                Task task = store.get(taskId);
                return task != null && task.completed && task.completedAt > 0;
            });
            select(text("已完成"), "已完成筛选", true);

            step = "通过列表恢复任务";
            tap(description("恢复任务：" + editedTitle), "本轮任务恢复控件", true);
            await("恢复待办状态", () -> {
                Task task = store.get(taskId);
                return task != null && !task.completed && task.completedAt == 0;
            });
            select(text("待完成"), "待完成筛选", true);
            report.append("PASS: UI 完成与恢复，完成时间状态正确\n");

            step = "通过详情删除任务";
            Task beforeDelete = store.get(taskId);
            if (beforeDelete == null) throw new UiFailure("待删除的本轮任务不存在");
            long eventId = beforeDelete.calendarEventId;
            tap(description("日程详情：" + editedTitle), "待删除的本轮任务详情", true);
            tap(text("删除"), "详情删除按钮", false);
            // The sheet closes first; the title is only in the confirmation, so "删除" below is its button.
            awaitNode(text("删除这项日程？"), "删除确认对话框", false);
            tap(text("删除"), "确认删除本轮任务", false);
            await("删除后的本地任务", () -> store.get(taskId) == null);
            await("删除后的系统日历事件", () -> calendarDeleted(eventId));
            report.append("PASS: UI 二次确认删除，同时移除任务与对应日历事件\n");
        }

        void restoredScheduleOffsets() throws UiFailure {
            android.os.Bundle saved = new android.os.Bundle();
            saved.putInt("schedule_scroll_0", 600);
            saved.putInt("schedule_scroll_1", 95);
            saved.putInt("schedule_scroll_3", 240);
            cn.edu.ustc.scheduler.feature.schedule.SchedulePosition position =
                    new cn.edu.ustc.scheduler.feature.schedule.SchedulePosition(saved);
            if (position.getScroll().getValue() != 600) throw new UiFailure("待完成清单位置未恢复");
            position.setFilter(1);
            if (position.getScroll().getValue() != 95) throw new UiFailure("筛选切换未恢复独立位置");
            position.setView(1);
            android.os.Bundle recreated = new android.os.Bundle();
            position.save(recreated);
            position = new cn.edu.ustc.scheduler.feature.schedule.SchedulePosition(recreated);
            if (position.getScroll().getValue() != 240 || position.getView() != 1 || position.getFilter() != 1)
                throw new UiFailure("页面重建后月历或列表状态丢失");
        }

        void monthReturnFlow() throws Exception {
            step = "从跨月的日视图返回";
            select(text("月历"), "月历视图", true);
            tap(description("下个月"), "翻到下个月", true);
            java.time.YearMonth shown = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Shanghai")).plusMonths(1);
            String month = shown.getYear() + "年" + shown.getMonthValue() + "月";
            awaitNode(text(month), "目标月份", true);
            String label = shown.getMonthValue() + "月15日";
            tap(node -> chars(node.getContentDescription()).startsWith(label + "，"), "目标月份的十五日", true);
            awaitNode(node -> chars(node.getText()).startsWith(label + " "), "日视图日期", false);
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            awaitNode(text(month), "返回后仍在刚才浏览的月份", true);
            select(text("清单"), "恢复清单视图", true);
            report.append("PASS: 月历翻月 → 日视图 → 返回保留月份\n");
        }

        void textFormFlow() throws Exception {
            step = "从加号识别通知文字";
            tap(description("添加任务"), "添加按钮", false);
            select(text("AI 处理日程"), "AI 处理日程", false);
            String raw = "明天18:00前提交" + textMarker + "实验报告";
            setText(resource(TEXT_FIELD), raw, "通知原文");
            select(text("图片处理"), "暂时切换到图片处理", true);
            select(text("文字处理"), "回到文字处理", true);
            awaitNode(node -> resource(TEXT_FIELD).matches(node) && raw.equals(chars(node.getText())), "通知草稿仍在", false);
            tap(text("提取并预览"), "预览通知日程", true);
            awaitNode(text("识别到 1 项日程"), "通知日程预览", false);
            tap(text("保存日程"), "保存通知日程", true);
            Task saved = awaitTask(textMarker, TEXT_SOURCE, null, false, true);
            assertCalendar(saved, saved.title);
            report.append("PASS: 加号 → 文字处理 → 切换图片后保留通知 → 预览并保存到日历\n");
        }

        void shareFlow() throws Exception {
            step = "ACTION_SEND 分享入口";
            String sharedText = "明天18:00前提交" + shareMarker + "分享报告";
            Intent share = new Intent(context, MainActivity.class)
                    .setAction(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, sharedText)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(share);
            awaitNode(text("记录任务"), "分享文本提取表单", false);
            awaitNode(node -> resource(TEXT_FIELD).matches(node) && sharedText.equals(chars(node.getText())), "本轮分享的原文", false);
            tap(text("提取并预览"), "提取并预览", true);

            step = "分享文本预览与保存";
            awaitNode(text("识别到 1 项日程"), "单任务提取预览", false);
            awaitNode(node -> chars(node.getText()).contains(shareMarker) && !node.isEditable(), "预览中的本轮分享任务", false);
            tap(text("保存日程"), "保存预览日程", false);
            Task shared = awaitTask(shareMarker, SHARE_SOURCE, null, false, true);
            long expected = LocalDate.now().plusDays(1).atTime(18, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (shared.dueAt != expected) throw new UiFailure("分享文本的截止时间解析不一致");
            assertCalendar(shared, shared.title);
            report.append("PASS: ACTION_SEND → 提取对话框 → 真实预览 → 保存任务与系统日历\n");
        }

        void selectedTextFlow() throws Exception {
            step = "ACTION_PROCESS_TEXT 无日期任务";
            String selected="请提交"+processMarker+"实验报告";
            context.startActivity(new Intent(context,MainActivity.class).setAction(Intent.ACTION_PROCESS_TEXT)
                    .setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT,selected)
                    .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));
            awaitNode(text("记录任务"),"选中文字后的提取表单",false);
            awaitNode(node->resource(TEXT_FIELD).matches(node)&&selected.equals(chars(node.getText())),"选中文字已传入",false);
            tap(text("提取并预览"),"无日期文本预览",true);
            awaitNode(text("识别到 1 项日程"),"选中文字的单任务预览",false);
            awaitNode(node->chars(node.getText()).contains(processMarker)&&!node.isEditable(),"预览中的选中文字任务",false);
            awaitNode(text("待确认截止时间"),"预览明确披露日期待确认",false);
            tap(text("保存日程"),"保存待确认任务",false);
            Task saved=awaitTask(processMarker,SHARE_SOURCE,null,false,false);
            if(saved.dueAt!=0||saved.calendarEventId>=0)throw new UiFailure("无日期任务被错误分配截止时间或日历事件");
            report.append("PASS: ACTION_PROCESS_TEXT → 日期待确认预览 → 本地保存且不创建日历事件\n");
        }

        void repeatingFlow() throws Exception {
            step = "记录重复任务";
            context.startActivity(new Intent(context, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            tap(description("添加任务"), "添加按钮", false);
            tap(text("重复任务"), "重复任务开关", false);
            // Tomorrow's weekday, until 20 days from now: tomorrow, +8 and +15 days, so 3 times.
            LocalDate tomorrow = LocalDate.now().plusDays(1);
            LocalDate end = LocalDate.now().plusDays(20);
            String sentence = "每周" + "一二三四五六日".charAt(tomorrow.getDayOfWeek().getValue() - 1) + "上午9:45提交"
                    + repeatMarker + "周报，到" + end.getMonthValue() + "月" + end.getDayOfMonth() + "日";
            setText(resource("repeat_text"), sentence, "一句话描述");
            awaitNode(node -> chars(node.getText()).startsWith("共 3 次"), "识别出的次数", false);
            select(text("AI 处理日程"), "暂时切换到 AI 处理日程", true);
            select(text("手动日程"), "返回重复安排", true);
            awaitNode(node -> chars(node.getText()).startsWith("共 3 次"), "保留重复规则草稿", true);
            tap(text("保存"), "保存重复任务", false);

            step = "验证重复任务只生成最近一次";
            Task first = awaitTask(repeatMarker, REPEAT_SOURCE, null, false, true);
            long expected = tomorrow.atTime(9, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (first.dueAt != expected) throw new UiFailure("重复任务的第一次不是明天 09:45");
            if (!first.title.equals("提交" + repeatMarker + "周报")) throw new UiFailure("重复任务的名称没有从一句话里取对");
            assertCalendar(first, first.title);
            RecurringRule rule = ownedRule();
            if (rule == null || rule.getDays().size() != 1) throw new UiFailure("没有保存本轮的重复规则");
            report.append("PASS: 一句话记录重复任务 → 只生成最近一次（明天 09:45）并写入系统日历\n");

            step = "停止重复任务";
            long eventId = first.calendarEventId;
            RecurringTasks.remove(context, store, rule.getId());
            await("停止后删除未到期的那一次", () -> store.get(first.id) == null);
            await("停止后删除对应日历事件", () -> calendarDeleted(eventId));
            if (ownedRule() != null) throw new UiFailure("停止后规则仍在");
            report.append("PASS: 停止重复任务，删除还没到时间的那一次和日历事件\n");
        }

        RecurringRule ownedRule() {
            for (RecurringRule rule : RecurringTasks.rules(context)) if (rule.getTitle().contains(repeatMarker)) return rule;
            return null;
        }

        Task awaitTask(String marker, String source, String expectedTitle, boolean completed, boolean needCalendar) throws Exception {
            final Task[] found = new Task[1];
            await("本轮测试任务持久化", () -> {
                List<Task> tasks = store.all();
                Task candidate = null;
                for (Task task : tasks) {
                    if (!source.equals(task.source) || !hasMarker(task, marker)) continue;
                    ownedIds.add(task.id);
                    if (candidate != null) throw new UiFailure("同一测试 marker 产生重复任务");
                    candidate = task;
                }
                if (candidate == null || candidate.completed != completed
                        || expectedTitle != null && !expectedTitle.equals(candidate.title)
                        || needCalendar && candidate.calendarEventId <= 0) return false;
                found[0] = candidate;
                return true;
            });
            return found[0];
        }

        void assertCalendar(Task task, String expectedTitle) throws Exception {
            await("本轮任务对应的真实日历内容", () -> {
                try (Cursor cursor = context.getContentResolver().query(
                        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, task.calendarEventId),
                        new String[]{CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART, CalendarContract.Events.DELETED},
                        null, null, null)) {
                    return cursor != null && cursor.moveToFirst() && expectedTitle.equals(cursor.getString(0))
                            && cursor.getLong(1) == task.dueAt && cursor.getInt(2) == 0;
                }
            });
        }

        boolean calendarDeleted(long eventId) {
            if (eventId <= 0) return false;
            try (Cursor cursor = context.getContentResolver().query(
                    ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
                    new String[]{CalendarContract.Events.DELETED}, null, null, null)) {
                return cursor != null && (!cursor.moveToFirst() || cursor.getInt(0) != 0);
            }
        }

        void cleanup() throws Exception {
            if (store == null) return;
            // A rule left by a failed run: only this invocation's marker.
            for (RecurringRule rule : RecurringTasks.rules(context)) {
                if (rule.getTitle().contains(repeatMarker)) RecurringTasks.remove(context, store, rule.getId());
            }
            // Discover only this invocation's UUIDs and their exact expected sources, including partial UI saves.
            for (Task task : store.all()) if (isOwned(task)) ownedIds.add(task.id);
            for (String id : ownedIds) {
                Task current = store.get(id);
                if (current == null) continue; // Already deleted by the tested UI flow.
                if (!isOwned(current)) throw new UiFailure("本轮任务的 marker 或来源改变，拒绝误删");
                long eventId = current.calendarEventId;
                store.delete(id,false);
                if (store.get(id) != null) throw new UiFailure("本轮测试任务未清理成功");
                if (eventId > 0) await("本轮清理对应的系统日历事件", () -> calendarDeleted(eventId));
            }
        }

        boolean isOwned(Task task) {
            return MANUAL_SOURCE.equals(task.source) && hasMarker(task, manualMarker)
                    || TEXT_SOURCE.equals(task.source) && hasMarker(task, textMarker)
                    || SHARE_SOURCE.equals(task.source) && (hasMarker(task, shareMarker)||hasMarker(task,processMarker))
                    || REPEAT_SOURCE.equals(task.source) && hasMarker(task, repeatMarker);
        }

        void setText(NodeMatch match, String value, String label) throws Exception {
            await(label + "可编辑", () -> {
                AccessibilityNodeInfo node = find(match);
                if (node == null) return false;
                try {
                    Bundle arguments = new Bundle();
                    arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
                    return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments);
                } finally { node.recycle(); }
            });
            awaitNode(node -> match.matches(node) && value.equals(chars(node.getText())), label + "内容已更新", false);
        }

        void tap(NodeMatch match, String label, boolean scroll) throws Exception {
            final long[] lastScroll = {0};
            final boolean[] forward = {true};
            await(label + "可点击", () -> {
                AccessibilityNodeInfo node = find(match);
                if (node != null && clickClosest(node)) return true;
                if (scroll) scrollToward(lastScroll, forward);
                return false;
            });
        }

        /**
         * For segments and filter chips: done once the option is selected, clicking it if needed. A
         * selected Compose tab is reported as not clickable, so tap() alone would wait forever on it.
         */
        void select(NodeMatch match, String label, boolean scroll) throws Exception {
            final long[] lastScroll = {0};
            final boolean[] forward = {true};
            await(label + "已选中", () -> {
                AccessibilityNodeInfo node = find(match);
                if (node != null) {
                    if (selectedHere(node)) { node.recycle(); return true; }
                    clickClosest(node);
                    return false;
                }
                if (scroll) scrollToward(lastScroll, forward);
                return false;
            });
        }

        /** The text node of a Compose tab sits inside the node that carries the selected state. */
        boolean selectedHere(AccessibilityNodeInfo node) {
            if (node.isSelected()) return true;
            AccessibilityNodeInfo parent = node.getParent();
            if (parent == null) return false;
            try { return parent.isSelected(); } finally { parent.recycle(); }
        }

        void awaitNode(NodeMatch match, String label, boolean scroll) throws Exception {
            final long[] lastScroll = {0};
            final boolean[] forward = {true};
            await(label + "可见", () -> {
                AccessibilityNodeInfo node = find(match);
                if (node != null) { node.recycle(); return true; }
                if (scroll) scrollToward(lastScroll, forward);
                return false;
            });
        }

        void scrollToward(long[] lastScroll, boolean[] forward) {
            long now = SystemClock.uptimeMillis();
            if (now - lastScroll[0] < 350) return;
            lastScroll[0] = now;
            AccessibilityNodeInfo scroll = find(node -> node.isScrollable()
                    && "android.widget.ScrollView".equals(chars(node.getClassName())));
            if (scroll == null) return;
            try {
                int action = forward[0] ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
                if (!scroll.performAction(action)) forward[0] = !forward[0];
            } finally { scroll.recycle(); }
        }

        AccessibilityNodeInfo find(NodeMatch match) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root == null) return null;
            try {
                if (!PACKAGE.equals(chars(root.getPackageName()))) return null;
                return findChild(root, match, 0, new int[]{0});
            } finally { root.recycle(); }
        }

        AccessibilityNodeInfo findChild(AccessibilityNodeInfo node, NodeMatch match, int depth, int[] visited) {
            if (depth > 60 || ++visited[0] > 2500) return null;
            if (node.isVisibleToUser() && node.isEnabled() && match.matches(node)) return AccessibilityNodeInfo.obtain(node);
            int children = Math.min(node.getChildCount(), 150);
            for (int index = 0; index < children; index++) {
                AccessibilityNodeInfo child = node.getChild(index);
                if (child == null) continue;
                try {
                    AccessibilityNodeInfo found = findChild(child, match, depth + 1, visited);
                    if (found != null) return found;
                } finally { child.recycle(); }
            }
            return null;
        }

        /** Consumes/recycles the located node and tries only its own ancestors. */
        boolean clickClosest(AccessibilityNodeInfo node) {
            for (int depth = 0; node != null && depth < 12; depth++) {
                if (node.isClickable() && node.isEnabled() && node.isVisibleToUser()
                        && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    node.recycle();
                    return true;
                }
                AccessibilityNodeInfo parent = node.getParent();
                node.recycle();
                node = parent;
            }
            if (node != null) node.recycle();
            return false;
        }

        void await(String label, Condition condition) throws Exception {
            long deadline = SystemClock.uptimeMillis() + STEP_TIMEOUT_MS;
            while (true) {
                if (condition.ready()) return;
                long remaining = deadline - SystemClock.uptimeMillis();
                if (remaining <= 0) throw new UiFailure("等待超时：" + label + "（未采集或打印其他界面内容）");
                Thread.sleep(Math.min(POLL_MS, remaining));
            }
        }
    }

    private static String chars(CharSequence value) { return value == null ? "" : value.toString(); }
    private static boolean hasMarker(Task task, String marker) {
        return task.title != null && task.title.contains(marker) || task.originalText != null && task.originalText.contains(marker);
    }
    private static NodeMatch text(String value) { return node -> value.equals(chars(node.getText())); }
    private static NodeMatch description(String value) { return node -> value.equals(chars(node.getContentDescription())); }
    private static NodeMatch resource(String value) { return node -> value.equals(node.getViewIdResourceName()); }
    private static String safeReason(Exception error) {
        // Only this class's fixed diagnostic strings are shown; arbitrary framework errors may contain UI text.
        if (error instanceof UiFailure && error.getMessage() != null) return error.getMessage();
        return error.getClass().getSimpleName() + "（未输出界面或数据库正文）";
    }
}
