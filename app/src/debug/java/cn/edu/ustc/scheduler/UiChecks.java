package cn.edu.ustc.scheduler;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ContentUris;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.view.accessibility.AccessibilityNodeInfo;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Debug-only black-box form checks. All tested writes originate from actual UI actions. */
@SuppressWarnings("deprecation")
public final class UiChecks {
    private static final long STEP_TIMEOUT_MS = 15000;
    private static final long POLL_MS = 120;
    private static final String PACKAGE = "cn.edu.ustc.scheduler";
    private static final String MANUAL_SOURCE = "手动记录";
    private static final String SHARE_SOURCE = "分享文字";
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA);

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
        final String shareMarker = "UI测试" + UUID.randomUUID();
        final String processMarker = "UI测试" + UUID.randomUUID();
        final Set<String> ownedIds = new LinkedHashSet<>();
        final StringBuilder report = new StringBuilder();
        UiAutomation automation;
        TaskStore store;
        int oldAccessibilityFlags;
        boolean flagsChanged;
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
                manualFormFlow();
                shareFlow();
                selectedTextFlow();
                chatFlow();
            } catch (Exception error) {
                failure = new Exception("UI 回归失败 [" + step + "]：" + safeReason(error), error);
            } finally {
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
            report.append("PASS: UI 回归完成；仅清理本轮手动/分享测试任务，无真实聊天或云模型调用\n");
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
            tap(text("记录任务"), "记录任务选项", false);
            awaitNode(text("记录一件重要的事"), "新建任务对话框", false);

            step = "填写手动任务";
            String title = manualMarker + "手动报告";
            setText(editableWithHint("要完成什么？"), title, "任务名称输入框");

            step = "确认默认明天18:00";
            LocalDate expectedDate = LocalDate.now().plusDays(1);
            long expectedDue = expectedDate.atTime(18, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            tap(text("选择截止日期与时间"), "日期时间入口", false);
            awaitNode(className("android.widget.DatePicker"), "日期选择器", false);
            tap(resource("android:id/button1"), "确认默认日期", false);
            awaitNode(className("android.widget.TimePicker"), "时间选择器", false);
            tap(resource("android:id/button1"), "确认默认18:00", false);
            awaitNode(text(expectedDate.atTime(18, 0).format(DISPLAY_TIME)), "已选择的明天18:00", false);
            tap(resource("android:id/button1"), "保存手动任务", false);

            step = "验证手动保存与真实日历";
            Task created = awaitTask(manualMarker, MANUAL_SOURCE, title, false, true);
            if (created.dueAt != expectedDue) throw new UiFailure("保存的默认截止时间不是本地明天18:00");
            assertCalendar(created, title);
            String taskId = created.id;
            report.append("PASS: UI 新建、填写标题、确认默认明天18:00、保存及真实日历事件\n");

            step = "通过详情编辑标题";
            tap(description("日程详情：" + title), "本轮手动任务详情", true);
            tap(resource("android:id/button1"), "详情编辑按钮", false);
            awaitNode(text("编辑日程"), "编辑任务对话框", false);
            String editedTitle = manualMarker + "已编辑报告";
            setText(editableWithHint("要完成什么？"), editedTitle, "编辑任务名称");
            tap(resource("android:id/button1"), "保存编辑", false);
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
            tap(resource("android:id/button3"), "详情删除按钮", false);
            awaitNode(text("删除这项日程？"), "删除确认对话框", false);
            tap(resource("android:id/button1"), "确认删除本轮任务", false);
            await("删除后的本地任务", () -> store.get(taskId) == null);
            await("删除后的系统日历事件", () -> calendarDeleted(eventId));
            report.append("PASS: UI 二次确认删除，同时移除任务与对应日历事件\n");
        }

        void shareFlow() throws Exception {
            step = "ACTION_SEND 分享入口";
            String sharedText = "明天18:00前提交" + shareMarker + "分享报告";
            Intent share = new Intent(context, MainActivity.class)
                    .setAction(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, sharedText)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(share);
            awaitNode(text("接收分享的文字"), "分享选择对话框", false);
            tap(text("提取日程与截止日期"), "分享后的提取选项", false);
            awaitNode(text("从文字提取日程"), "分享文本导入对话框", false);
            awaitNode(node -> node.isEditable() && sharedText.equals(chars(node.getText())), "已填入的本轮分享文本", false);
            tap(resource("android:id/button1"), "提取并预览", false);

            step = "分享文本预览与保存";
            awaitNode(text("识别到 1 项日程"), "单任务提取预览", false);
            awaitNode(node -> chars(node.getText()).contains(shareMarker) && !node.isEditable(), "预览中的本轮分享任务", false);
            tap(resource("android:id/button1"), "保存预览日程", false);
            Task shared = awaitTask(shareMarker, SHARE_SOURCE, null, false, true);
            long expected = LocalDate.now().plusDays(1).atTime(18, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (shared.dueAt != expected) throw new UiFailure("分享文本的截止时间解析不一致");
            assertCalendar(shared, shared.title);
            report.append("PASS: ACTION_SEND → 提取入口 → 真实预览 → 保存任务与系统日历\n");
        }

        void selectedTextFlow() throws Exception {
            step = "ACTION_PROCESS_TEXT 无日期任务";
            String selected="请提交"+processMarker+"实验报告";
            context.startActivity(new Intent(context,MainActivity.class).setAction(Intent.ACTION_PROCESS_TEXT)
                    .setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT,selected)
                    .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));
            tap(text("提取日程与截止日期"),"选中文字后的提取入口",false);
            awaitNode(node->node.isEditable()&&selected.equals(chars(node.getText())),"选中文字已传入",false);
            tap(resource("android:id/button1"),"无日期文本预览",false);
            awaitNode(node->chars(node.getText()).contains(processMarker)&&chars(node.getText()).contains("待确认截止时间"),"预览明确披露日期待确认",false);
            tap(resource("android:id/button1"),"保存待确认任务",false);
            Task saved=awaitTask(processMarker,SHARE_SOURCE,null,false,false);
            if(saved.dueAt!=0||saved.calendarEventId>=0)throw new UiFailure("无日期任务被错误分配截止时间或日历事件");
            report.append("PASS: ACTION_PROCESS_TEXT → 日期待确认预览 → 本地保存且不创建日历事件\n");
        }

        void chatFlow() throws Exception {
            step="分享文字进行本地沟通分析";
            String message="组长：明天18点前必须提交实验报告初稿，请确认进度。";
            context.startActivity(new Intent(context,MainActivity.class).setAction(Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(Intent.EXTRA_TEXT,message)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));
            tap(text("分析这段沟通"),"分享后的沟通入口",false);
            awaitNode(node->node.isEditable()&&message.equals(chars(node.getText())),"合成沟通文字已填入",false);
            tap(text("展开分析工具"),"展开沟通辅助",true);
            tap(text("本地分析"),"本地分析按钮",true);
            String expected=ChatAnalyzer.analyze(message);
            awaitNode(text(expected),"完整本地分析结果",true);
            ClipboardManager clipboard=context.getSystemService(ClipboardManager.class);
            ClipData previous=clipboard.getPrimaryClip();
            try {
                tap(text("复制分析内容"),"复制本地分析",true);
                await("复制内容与已显示结果一致",()->{
                    ClipData current=clipboard.getPrimaryClip();
                    return current!=null&&current.getItemCount()==1&&expected.equals(chars(current.getItemAt(0).getText()));
                });
            } finally {
                // Keep any prior clipboard only in memory, never in logs or reports.
                if(previous!=null)clipboard.setPrimaryClip(previous);
                else if(android.os.Build.VERSION.SDK_INT>=28)clipboard.clearPrimaryClip();
            }
            report.append("PASS: ACTION_SEND → 沟通入口 → 本地分析 → 复制一致；未调用云模型\n");
            tap(description("今天"),"返回首页",false);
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
                    || SHARE_SOURCE.equals(task.source) && (hasMarker(task, shareMarker)||hasMarker(task,processMarker));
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
            if (node.isSelected() || node.isChecked()) return true;
            AccessibilityNodeInfo parent = node.getParent();
            if (parent == null) return false;
            try { return parent.isSelected() || parent.isChecked(); } finally { parent.recycle(); }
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
    private static NodeMatch className(String value) { return node -> value.equals(chars(node.getClassName())); }
    private static NodeMatch editableWithHint(String hint) { return node -> node.isEditable() && hint.equals(chars(node.getHintText())); }
    private static String safeReason(Exception error) {
        // Only this class's fixed diagnostic strings are shown; arbitrary framework errors may contain UI text.
        if (error instanceof UiFailure && error.getMessage() != null) return error.getMessage();
        return error.getClass().getSimpleName() + "（未输出界面或数据库正文）";
    }
}
